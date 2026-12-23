package app.hexamon.cobblemon.common.battle

import app.hexamon.cobblemon.common.HexamonCobblemon
import app.hexamon.cobblemon.core.domain.ResolvedSessionSpec
import com.cobblemon.mod.common.api.battles.model.PokemonBattle
import com.cobblemon.mod.common.battles.BattleRegistry
import com.cobblemon.mod.common.battles.actor.PlayerBattleActor
import com.cobblemon.mod.common.entity.npc.NPCEntity
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import java.util.UUID
import java.util.WeakHashMap

/**
 * A player can challenge the same NPC again to continue a best-of-three. The score carries
 * over, but each game starts with a fresh battle log and model session.
 */
object TrainerSeries {
    private val matches = WeakHashMap<ServerPlayer, Match>()

    private class Match(
        val npc: UUID,
        val name: String
    ) {
        val tally = SeriesTally()
        var settings: ResolvedSessionSpec? = null

        fun standing(): SeriesStanding = SeriesStanding(name, tally.score, tally.complete)
    }

    /** Returns a rejection reason without changing the current match, or null on success. */
    fun start(
        player: ServerPlayer,
        npc: NPCEntity
    ): String? {
        val error =
            when {
                BattleRegistry.getBattleByParticipatingPlayer(player) != null -> "Finish your battle first."
                matches[player]?.tally?.complete == false -> "Finish this series or use /hexamon series cancel."
                HexamonCobblemon.bindingService().resolveForNpc(npc) == null -> "Choose a bound trainer."
                HexamonCobblemon
                    .currentConfig()
                    .api.apiKey
                    .isEmpty() -> "Configure the server's Hexamon API key first."
                else -> null
            }
        if (error == null) matches[player] = Match(npc.uuid, npc.name.string)
        return error
    }

    internal fun status(player: ServerPlayer): SeriesStanding? = matches[player]?.standing()

    /** Stop tracking the score without ending a battle that is already running. */
    fun cancel(player: ServerPlayer): Boolean = matches.remove(player) != null

    fun score(
        player: ServerPlayer,
        npc: NPCEntity
    ): String? = matches[player]?.takeIf { it.npc == npc.uuid }?.tally?.score

    /** The first game sets the rules for the series. If the settings change, the rematch won't count. */
    fun begin(
        battle: PokemonBattle,
        npc: NPCEntity,
        spec: ResolvedSessionSpec
    ) {
        val player = challenger(battle) ?: return
        val match = matches[player] ?: return
        if (match.npc != npc.uuid || match.tally.complete) return
        if (match.settings != null && match.settings != spec) {
            matches.remove(player)
            player.announceSeries("Series cancelled because the battle settings changed.")
            return
        }
        match.settings = spec
        match.tally.begin(battle.battleId)
    }

    fun finish(battle: PokemonBattle) {
        val player = challenger(battle) ?: return
        val match = matches[player] ?: return
        val result =
            when (battle.winners.singleOrNull()?.uuid) {
                player.uuid -> SeriesResult.PLAYER
                match.npc -> SeriesResult.TRAINER
                else -> SeriesResult.NO_CONTEST
            }
        if (match.tally.record(battle.battleId, result)) player.announceSeries(match.standing().summary())
    }

    fun clear() = matches.clear()

    private fun challenger(battle: PokemonBattle): ServerPlayer? =
        battle.actors
            .filterIsInstance<PlayerBattleActor>()
            .singleOrNull()
            ?.entity
}

internal data class SeriesStanding(
    val name: String,
    val score: String,
    val complete: Boolean
) {
    fun summary(): String {
        val prefix = if (complete) "Final" else "Best of three"
        return "$prefix · You $score $name"
    }
}

internal fun ServerPlayer.announceSeries(message: String) {
    val prefix = Component.literal("HEXAMON  /  ").withColor(0xF2645E)
    sendSystemMessage(prefix.append(Component.literal(message).withColor(0xF2F2EF)))
}

internal enum class SeriesResult { PLAYER, TRAINER, NO_CONTEST }

/**
 * Cobblemon can report the same battle ending more than once. Count each battle ID once,
 * including a no-contest, which leaves the score unchanged and lets the players try again.
 */
internal class SeriesTally {
    private val played = mutableSetOf<UUID>()
    private var active: UUID? = null
    private var playerWins = 0
    private var trainerWins = 0
    val score: String get() = "$playerWins-$trainerWins"
    val complete: Boolean get() = playerWins == 2 || trainerWins == 2

    fun begin(id: UUID) {
        if (!complete && active == null && played.add(id)) active = id
    }

    /** True when this result belongs to the active game and the caller should refresh the score. */
    fun record(
        id: UUID,
        result: SeriesResult
    ): Boolean {
        if (active != id || complete) return false
        active = null
        when (result) {
            SeriesResult.PLAYER -> playerWins++
            SeriesResult.TRAINER -> trainerWins++
            SeriesResult.NO_CONTEST -> Unit
        }
        return true
    }
}
