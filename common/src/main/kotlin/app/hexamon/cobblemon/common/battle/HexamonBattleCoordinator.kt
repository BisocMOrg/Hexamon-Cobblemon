package app.hexamon.cobblemon.common.battle

import app.hexamon.cobblemon.common.binding.BindingService
import app.hexamon.cobblemon.common.binding.ResolvedNpcBinding
import app.hexamon.cobblemon.core.capture.TranscriptCaptureQueue
import app.hexamon.cobblemon.core.catalog.BindingRules
import app.hexamon.cobblemon.core.catalog.CatalogCache
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.config.HexamonConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.ResolvedSessionSpec
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.session.BattleSessionController
import app.hexamon.cobblemon.core.session.CircuitBreaker
import app.hexamon.cobblemon.core.session.FallbackReason
import app.hexamon.cobblemon.core.session.SessionFutures
import app.hexamon.cobblemon.core.session.SessionMetrics
import app.hexamon.cobblemon.core.session.TurnOutcome
import com.cobblemon.mod.common.api.battles.model.PokemonBattle
import com.cobblemon.mod.common.api.battles.model.actor.AIBattleActor
import com.cobblemon.mod.common.battles.ShowdownActionRequest
import com.cobblemon.mod.common.entity.npc.NPCBattleActor
import com.cobblemon.mod.common.util.runOnServer
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

data class BattleSeatKey(
    val battleId: UUID,
    val showdownId: String
)

/**
 * Cobblemon asks for a choice on the server thread. We copy the battle log before requesting
 * a decision and return to that thread to check the move or let Cobblemon's AI take the turn.
 */
class HexamonBattleCoordinator(
    private val bindingService: BindingService,
    private val runtimeProvider: () -> RuntimeServices,
    private val captureQueue: () -> TranscriptCaptureQueue?,
    private val captureFlag: AtomicBoolean
) {
    data class RuntimeServices(
        val config: HexamonConfig,
        val client: HexamonApiClient,
        val catalog: CatalogCache,
        val circuitBreaker: CircuitBreaker,
        val metrics: SessionMetrics,
        val scheduler: ScheduledExecutorService
    )

    private data class PendingOutcome(
        val battle: PokemonBattle,
        val actor: NPCBattleActor,
        val originalRequest: ShowdownActionRequest,
        val controller: BattleSessionController,
        val expectedGeneration: Long,
        val outcome: TurnOutcome?,
        val throwable: Throwable?,
        val runtime: RuntimeServices
    )

    private val sessions: ConcurrentHashMap<BattleSeatKey, BattleSessionController> = ConcurrentHashMap()
    private val localBattles = ConcurrentHashMap.newKeySet<BattleSeatKey>()
    private val bypassMixinGuard: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }

    /** Reload checks this count. A finished battle still needs its HTTP client until cleanup completes. */
    fun activeSessionCount(): Int = sessions.size

    fun onBattleStarted(battle: PokemonBattle) {
        val runtime = runtimeProvider()
        val npcActors = battle.actors.filterIsInstance<NPCBattleActor>()
        for (actor in npcActors) {
            val controller = getOrCreateController(battle, actor, runtime)
            if (runtime.config.resilience.eagerSessionOpen) controller?.eagerOpen()
        }
    }

    fun onBattleEnded(battle: PokemonBattle) {
        TrainerSeries.finish(battle)
        localBattles.removeIf { it.battleId == battle.battleId }
        val keys = sessions.keys.filter { it.battleId == battle.battleId }
        for (key in keys) {
            val controller = sessions[key] ?: continue
            controller.closeAndDrain().whenComplete { _, _ -> sessions.remove(key, controller) }
        }
    }

    /** Returning true tells the mixin to skip Cobblemon's usual AI choice for this request. */
    fun interceptChoiceRequest(actor: AIBattleActor): Boolean {
        if (bypassMixinGuard.get()) return false
        if (actor !is NPCBattleActor) return false

        val request = actor.request ?: return false
        if (request.wait) return false
        if (request.active.isNullOrEmpty() && request.forceSwitch.none { it }) return false

        val battle = actor.battle
        if (battle.ended) return false

        val runtime = runtimeProvider()
        val controller = getOrCreateController(battle, actor, runtime) ?: return false

        val rawSnapshot = battle.showdownMessages.toList()
        val dispatch = controller.requestDecision(rawSnapshot, captureFlag.get())
        val expectedGeneration = dispatch.generation

        dispatch.future.whenComplete { outcome, throwable ->
            runOnServer {
                applyOutcomeOnServerThread(
                    PendingOutcome(
                        battle = battle,
                        actor = actor,
                        originalRequest = request,
                        controller = controller,
                        expectedGeneration = expectedGeneration,
                        outcome = outcome,
                        throwable = throwable,
                        runtime = runtime
                    )
                )
            }
        }
        return true
    }

    /** Wait up to [maxWaitMs] for all battles combined, even if several sessions are slow to close. */
    fun shutdownAll(maxWaitMs: Long) {
        TrainerSeries.clear()
        localBattles.clear()
        val active = sessions.values.toList()
        sessions.clear()
        val cleanup = SessionFutures.allOf(active.map { it.closeAndDrain() })
        try {
            cleanup.get(maxWaitMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: TimeoutException) {
            LOGGER.warn("Timed out waiting for Hexamon session cleanup")
        } catch (failure: ExecutionException) {
            LOGGER.warn("Session cleanup failed ({})", failure.cause?.javaClass?.simpleName)
        }
    }

    private fun getOrCreateController(
        battle: PokemonBattle,
        actor: NPCBattleActor,
        runtime: RuntimeServices
    ): BattleSessionController? {
        val key = BattleSeatKey(battle.battleId, actor.showdownId)
        sessions[key]?.let { return it }
        if (key in localBattles) return null
        val resolvedBinding = bindingService.resolveForNpc(actor.npc) ?: return null
        val created = createController(battle, actor, resolvedBinding, runtime)
        if (created == null) {
            // Keep this battle local even if a catalog refresh makes the format available next turn.
            if (localBattles.add(key)) battle.onEndHandlers += { ended -> onBattleEnded(ended) }
            return null
        }
        val existing = sessions.putIfAbsent(key, created)
        return if (existing == null) {
            battle.onEndHandlers += { ended -> onBattleEnded(ended) }
            created
        } else {
            existing
        }
    }

    private fun applyOutcomeOnServerThread(pending: PendingOutcome) {
        if (isOutcomeStale(pending)) return

        val outcome = pending.outcome
        if (pending.throwable != null || outcome == null) {
            pending.runtime.metrics.recordFallback(FallbackReason.UNEXPECTED_ERROR)
            LOGGER.warn(
                "Falling back to vanilla AI for NPC '{}' (battle={}): {}",
                pending.actor.npc.name.string,
                pending.battle.battleId,
                pending.throwable?.javaClass?.simpleName ?: "null outcome"
            )
            invokeVanillaFallback(pending.actor)
            return
        }

        when (outcome) {
            is TurnOutcome.Fallback -> handleFallbackOutcome(pending, outcome)
            is TurnOutcome.Decided -> applyDecidedOutcome(pending, outcome)
        }
    }

    /** Cobblemon may have replaced the request while the reply was waiting on the server thread. */
    private fun isOutcomeStale(pending: PendingOutcome): Boolean {
        val wrongGeneration = pending.controller.currentGeneration() != pending.expectedGeneration
        val actorNotWaiting = !pending.actor.mustChoose || pending.actor.request !== pending.originalRequest
        return pending.battle.ended || wrongGeneration || actorNotWaiting
    }

    private fun handleFallbackOutcome(
        pending: PendingOutcome,
        outcome: TurnOutcome.Fallback
    ) {
        if (pending.runtime.config.diagnostics.logTurnDecisions) {
            LOGGER.info(
                "Hexamon fallback (reason={}, npc='{}', battle={}): {}",
                outcome.reason.label,
                pending.actor.npc.name.string,
                pending.battle.battleId,
                outcome.detail
            )
        }
        invokeVanillaFallback(pending.actor)
    }

    private fun applyDecidedOutcome(
        pending: PendingOutcome,
        outcome: TurnOutcome.Decided
    ) {
        val actor = pending.actor
        val mapped = CobblemonActionMapper.mapAndValidate(actor, pending.originalRequest, outcome.choices)
        if (mapped is ActionMappingResult.Invalid) {
            pending.runtime.metrics.recordFallback(FallbackReason.INVALID_CHOICE)
            LOGGER.warn(
                "Hexamon choice '{}' invalid for Cobblemon state ({}); falling back (npc='{}')",
                outcome.rawChoice,
                mapped.reason,
                actor.npc.name.string
            )
            invokeVanillaFallback(actor)
            return
        }

        val valid = mapped as ActionMappingResult.Valid
        try {
            actor.setActionResponses(valid.responses)
            actor.pokemonList.forEach { it.willBeSwitchedIn = false }
            if (pending.runtime.config.diagnostics.logTurnDecisions) {
                val formattedValue = String.format(Locale.ROOT, "%.3f", outcome.valueEstimate)
                LOGGER.info(
                    "Hexamon decision applied (npc='{}', choice='{}', value={}, serverMs={}, wallMs={})",
                    actor.npc.name.string,
                    outcome.rawChoice,
                    formattedValue,
                    outcome.serverLatencyMs,
                    outcome.wallLatencyMs
                )
            }
        } catch (ex: Exception) {
            pending.runtime.metrics.recordFallback(FallbackReason.INVALID_CHOICE)
            LOGGER.warn(
                "Cobblemon threw on mapped Hexamon action '{}' for NPC '{}': {}",
                outcome.rawChoice,
                actor.npc.name.string,
                ex.javaClass.simpleName
            )
            invokeVanillaFallback(actor)
        }
    }

    /** Calling the normal AI goes through the same mixin. Bypass it here to avoid requesting another move. */
    private fun invokeVanillaFallback(actor: AIBattleActor) {
        bypassMixinGuard.set(true)
        try {
            actor.onChoiceRequested()
        } finally {
            bypassMixinGuard.set(false)
        }
    }

    private fun describe(
        battle: PokemonBattle,
        actor: NPCBattleActor,
        side: Side?
    ): BattleDescriptor =
        BattleDescriptor(
            battleId = battle.battleId.toString(),
            generation = battle.format.gen,
            slotsPerActor = battle.format.battleType.slotsPerActor,
            actorsPerSide = battle.format.battleType.actorsPerSide,
            adjustLevel = battle.format.adjustLevel,
            teamSize = actor.pokemonList.size,
            ruleSet = battle.format.ruleSet,
            ourSide = side ?: Side.P2,
            formatMod = battle.format.mod,
            opponentTeamSize =
                battle.actors
                    .singleOrNull { it !== actor }
                    ?.pokemonList
                    ?.size
        )

    private fun createController(
        battle: PokemonBattle,
        actor: NPCBattleActor,
        resolved: ResolvedNpcBinding,
        runtime: RuntimeServices
    ): BattleSessionController? {
        if (runtime.config.api.apiKey
                .isEmpty()
        ) {
            runtime.metrics.recordFallback(FallbackReason.NO_API_KEY)
            LOGGER.warn("NPC '{}' is bound to Hexamon, but no API key is configured.", actor.npc.name.string)
            return null
        }

        val side = Side.fromShowdownId(actor.showdownId)
        val descriptor = describe(battle, actor, side)

        if (side == null || !descriptor.isSupportedSeatGeometry) {
            runtime.metrics.recordFallback(FallbackReason.UNSUPPORTED_BATTLE_TYPE)
            LOGGER.info(
                "Skipping Hexamon for unsupported battle geometry (type={}, actorsPerSide={}, slotsPerActor={})",
                battle.format.battleType.name,
                descriptor.actorsPerSide,
                descriptor.slotsPerActor
            )
            return null
        }

        val catalog = runtime.catalog.current()
        val binding = resolved.binding
        val modelId = FormatResolver.resolveModelId(binding.modelId, runtime.config.defaults.model, catalog)
        val resolution =
            FormatResolver.resolveFormat(
                requestedFormatId = binding.formatId,
                defaultFormatId = runtime.config.defaults.format,
                modelId = modelId,
                battle = descriptor,
                catalog = catalog
            )
        val formatId = resolution.formatId
        val issue = resolution.reason?.message ?: formatId?.let { CobblemonRoster.problem(battle, it) }
        if (issue != null || formatId == null) {
            runtime.metrics.recordFallback(FallbackReason.NO_COMPATIBLE_FORMAT)
            LOGGER.warn("Using local AI for '{}' (model={}, reason={})", actor.npc.name.string, modelId, issue)
            battle.players.filter { it.hasPermissions(2) }.forEach { player ->
                player.sendSystemMessage(Component.literal("Hexamon · Local AI · $issue").withColor(0xF5904C))
            }
            return null
        }

        val spec =
            ResolvedSessionSpec(
                modelId = modelId,
                formatId = formatId,
                side = side,
                policy = binding.policyMode ?: runtime.config.defaults.policy,
                search =
                    BindingRules.safeSearch(
                        binding.searchMode ?: runtime.config.defaults.search,
                        catalog.findModel(modelId)
                    ),
                // Zero tells the encoder to omit the uncalibrated Elo hint saved by older versions.
                targetElo = 0
            )

        TrainerSeries.begin(battle, actor.npc, spec)
        return BattleSessionController(
            battle = descriptor,
            spec = spec,
            resilience = runtime.config.resilience,
            client = runtime.client,
            circuitBreaker = runtime.circuitBreaker,
            metrics = runtime.metrics,
            scheduler = runtime.scheduler,
            captureWriter = captureQueue()
        )
    }

    companion object {
        private val LOGGER = LoggerFactory.getLogger(HexamonBattleCoordinator::class.java)
    }
}
