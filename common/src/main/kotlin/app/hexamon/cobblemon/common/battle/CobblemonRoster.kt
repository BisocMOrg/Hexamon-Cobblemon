package app.hexamon.cobblemon.common.battle

import app.hexamon.cobblemon.core.catalog.RosterSlot
import app.hexamon.cobblemon.core.catalog.VgcRoster
import com.cobblemon.mod.common.api.battles.model.PokemonBattle
import java.util.Locale

/** Both teams must meet the VGC rules. Report the broken rule without revealing the opponent's moves or items. */
internal object CobblemonRoster {
    fun problem(
        battle: PokemonBattle,
        format: String
    ): String? {
        if (!format.contains("vgc")) return null
        for (actor in battle.actors) {
            val team =
                actor.pokemonList.map { member ->
                    val pokemon = member.effectedPokemon
                    RosterSlot(
                        species = id(pokemon.showdownId()),
                        level = pokemon.level,
                        ability = id(pokemon.ability.name),
                        item = member.heldItemManager.showdownId(member)?.let(::id),
                        moves = member.moveSet.map { id(it.name) }
                    )
                }
            val problem = VgcRoster.problem(format, team)
            if (problem != null) {
                val issue = problem.name.lowercase(Locale.ROOT).replace('_', ' ')
                return "$format roster check failed ($issue)."
            }
        }
        return null
    }

    private fun id(value: String) = value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}
