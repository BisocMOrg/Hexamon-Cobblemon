package app.hexamon.cobblemon.common.command.editor

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.common.binding.BindingSource
import app.hexamon.cobblemon.common.binding.NpcTargetResolver
import app.hexamon.cobblemon.common.binding.ResolvedNpcBinding
import app.hexamon.cobblemon.common.command.cqrs.RequestContext
import app.hexamon.cobblemon.common.command.cqrs.commands.BindCommand
import app.hexamon.cobblemon.common.command.cqrs.commands.TeleportCommand
import app.hexamon.cobblemon.common.command.cqrs.commands.UnbindCommand
import app.hexamon.cobblemon.common.command.cqrs.queries.BindingsQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.CatalogQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.ClassInfoQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.ExplicitBindingQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.NpcInfoQuery
import app.hexamon.cobblemon.common.command.cqrs.queries.StatusQuery
import app.hexamon.cobblemon.common.command.presentation.DisplayText
import app.hexamon.cobblemon.common.network.TrainerModel
import app.hexamon.cobblemon.common.network.TrainerRow
import app.hexamon.cobblemon.common.network.TrainerSelection
import app.hexamon.cobblemon.common.network.TrainerTarget
import app.hexamon.cobblemon.common.network.TrainerView
import app.hexamon.cobblemon.core.catalog.BindingRules
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.SearchMode
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * The player can lose access while the editor is open. [TrainerUi] checks which tabs and actions are
 * available again each time it receives a reply.
 */
internal class EditorAccess(
    val context: RequestContext
) {
    val player = context.player()
    private val defaults = HexamonCobblemon.currentConfig().defaults

    val canInspect =
        context.canSend(NpcInfoQuery::class.java) &&
            context.canSend(ClassInfoQuery::class.java) &&
            context.canSend(CatalogQuery::class.java)
    val canList = context.canSend(BindingsQuery::class.java)
    private val canReadStatus = context.canSend(StatusQuery::class.java)

    private val canSelectRow = canList && context.canSend(ExplicitBindingQuery::class.java)
    val canManage = canSelectRow && canInspect
    val canTeleport = canSelectRow && context.canSend(TeleportCommand::class.java)
    val canBrowse = canList || canReadStatus

    /** If there's no trainer in reach, the player may still have access to Bindings or Status. */
    fun lookedAt(): EditorTarget? {
        if (!canInspect) return null
        return NpcTargetResolver.findLookedAtNpc(player, defaults.raycastReachBlocks)?.let(::nearby)
    }

    /**
     * Looking away after opening the editor is fine. Walking out of reach, changing dimensions or losing
     * sight of the trainer will invalidate a nearby edit.
     */
    fun resolve(
        uuid: UUID?,
        isRemote: Boolean,
        npcClass: ResourceLocation?
    ): EditorTarget? {
        if (uuid == null || !player.isAlive || !canInspect) return null
        if (isRemote) return remote(uuid)
        val npc = NpcTargetResolver.findLoaded(player, uuid) ?: return null
        val reach = defaults.raycastReachBlocks
        return when {
            npc.level() != player.level() || npc.npc.id != npcClass -> null
            npc.boundingBox.distanceToSqr(player.eyePosition) > reach * reach -> null
            !player.hasLineOfSight(npc) -> null
            else -> nearby(npc)
        }
    }

    private fun nearby(npc: NPCEntity): EditorTarget {
        val resolved = context.send(NpcInfoQuery(npc))
        return EditorTarget(npc.uuid, npc, remote = false, bindings = bindings(npc, resolved))
    }

    /** A remote edit needs a saved UUID binding. The NPC can be unloaded. */
    fun remote(uuid: UUID): EditorTarget? {
        if (!canManage) return null
        val binding = context.send(ExplicitBindingQuery(uuid)) ?: return null
        val resolved = ResolvedNpcBinding(binding, BindingSource.EXPLICIT_NPC, null)
        val entity = NpcTargetResolver.findLoaded(player, uuid)
        return EditorTarget(uuid, entity, remote = true, bindings = bindings(entity, resolved))
    }

    /** We won't know an unloaded trainer's class until the server loads it again. */
    private fun bindings(
        npc: NPCEntity?,
        resolved: ResolvedNpcBinding?
    ): EditorBindings {
        val id = npc?.npc?.id
        val fallback = id?.let { context.send(ClassInfoQuery(it)) }
        return EditorBindings(resolved, id, fallback)
    }

    /** Opening the bindings list alone doesn't send the player the model catalog. */
    fun snapshot(
        token: String,
        npc: EditorTarget?,
        page: Int,
        query: String,
        message: String,
        error: Boolean
    ): TrainerView {
        val visible = npc?.takeIf { canInspect }
        val catalog = if (visible != null) context.send(CatalogQuery) else CatalogSnapshot.EMPTY
        return TrainerView(
            token = token,
            target = visible?.let { targetView(it, catalog) },
            models = modelChoices(catalog),
            formats = catalog.formats.associate { it.id to it.displayName.take(64) },
            defaults = if (visible == null) TrainerSelection() else serverDefaults(catalog),
            bindings = if (canList) BindingBrowser.page(this, query, page) else null,
            status = if (canReadStatus) statusRows() else null,
            notice = message.take(160),
            error = error
        )
    }

    private fun modelChoices(catalog: CatalogSnapshot): List<TrainerModel> =
        catalog.models.map { model ->
            TrainerModel(
                id = model.id,
                name = model.displayName.take(64),
                descriptor = model.descriptor.take(96),
                portrait = model.portrait,
                available = model.isAvailable,
                formats = FormatResolver.supportedFormats(model, catalog).map { it.id },
                modes = model.searchModes.map { it.key }
            )
        }

    private fun serverDefaults(catalog: CatalogSnapshot): TrainerSelection =
        TrainerSelection(
            model = FormatResolver.resolveModelId(null, defaults.model, catalog),
            format = defaults.format,
            search = defaults.search.key
        )

    /**
     * A null choice follows the server default. If a model has lost support for the saved search mode, the
     * player sees Off.
     */
    private fun targetView(
        npc: EditorTarget,
        catalog: CatalogSnapshot
    ): TrainerTarget {
        val resolved = npc.resolved
        val binding = resolved?.binding
        val model = catalog.findModel(FormatResolver.resolveModelId(binding?.modelId, defaults.model, catalog))
        val search = binding?.searchMode ?: defaults.search
        val safeSearch = BindingRules.safeSearch(search, model)
        val selection =
            TrainerSelection(
                binding?.modelId,
                binding?.formatId,
                if (search == safeSearch) binding?.searchMode?.key else SearchMode.OFF.key
            )
        val origin =
            when {
                npc.remote && npc.entity == null -> "Not located"
                npc.remote -> "Remote override"
                resolved?.source == BindingSource.EXPLICIT_NPC -> "NPC override"
                resolved?.source == BindingSource.NPC_CLASS -> "Inherits ${resolved.classId?.path}"
                else -> "Cobblemon AI"
            }
        return TrainerTarget(
            id = npc.entity?.id ?: -1,
            uuid = npc.uuid.toString(),
            name = DisplayText.label(npc.label, 64),
            source = origin,
            selection = selection,
            explicit = resolved?.source == BindingSource.EXPLICIT_NPC,
            canBind = context.canSend(BindCommand::class.java),
            canUnbind = context.canSend(UnbindCommand::class.java),
            hasClassBinding = npc.bindings.fallback != null
        )
    }

    private fun statusRows(): List<TrainerRow> {
        val status = context.send(StatusQuery)
        val metrics = status.metrics
        val latency =
            if (metrics.totalDecisions == 0L) {
                "No decisions yet"
            } else {
                "${metrics.latencyP50Ms} ms p50 · ${metrics.latencyP95Ms} ms p95"
            }
        val key = if (status.apiKeyConfigured) "Configured" else "Missing"
        return listOf(
            TrainerRow("API key", key),
            TrainerRow("Circuit breaker", status.breakerState.name),
            TrainerRow("Sessions", "${metrics.activeSessions} active · ${metrics.peakSessions} peak"),
            TrainerRow("Decisions", "${metrics.totalDecisions} total · ${metrics.totalFallbacks} fallbacks"),
            TrainerRow("Latency", latency),
            TrainerRow("Catalog", "${status.catalogModelCount} models · ${status.catalogFormatCount} formats")
        )
    }
}
