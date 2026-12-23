package app.hexamon.cobblemon.core.catalog

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.Base64
import java.util.BitSet
import java.util.zip.GZIPInputStream

/** The details we need to check one participant against the local VGC rules. */
data class RosterSlot(
    val species: String,
    val level: Int,
    val ability: String,
    val item: String?,
    val moves: List<String>
)

enum class RosterProblem {
    UNKNOWN_REGULATION,
    TEAM_SIZE,
    SPECIES,
    DUPLICATE_SPECIES,
    LEVEL,
    ABILITY,
    ITEM,
    DUPLICATE_ITEM,
    RESTRICTED_LIMIT,
    MOVES,
    BANNED_COMBINATION
}

/** Before opening a VGC session, check the four Pokémon Cobblemon has brought to battle. */
object VgcRoster {
    private data class Species(
        val base: String,
        val abilities: Set<String>,
        val moveMask: String
    ) {
        fun canLearn(
            moves: List<String>,
            selected: List<String>
        ): Boolean {
            // Each bit refers to a position in this regulation's sorted move list.
            val permitted = BitSet.valueOf(Base64.getDecoder().decode(moveMask))
            return selected.all { move ->
                val index = moves.binarySearch(move)
                index >= 0 && permitted[index]
            }
        }
    }

    private data class Rules(
        val levelCap: Boolean,
        val restrictedLimit: Int,
        val restricted: Set<String>,
        val species: Map<String, Species>,
        val items: Set<String>,
        val moves: List<String>,
        val bannedSets: List<Set<String>>
    )

    private val rules: Map<String, Rules> by lazy {
        val type = object : TypeToken<Map<String, Rules>>() {}.type
        val resource = checkNotNull(javaClass.getResourceAsStream("/hexamon/vgc.json.gz"))
        GZIPInputStream(resource).bufferedReader().use { Gson().fromJson(it, type) }
    }

    fun supported(id: String): Boolean = !id.contains("vgc") || id in rules

    fun problem(
        id: String,
        team: List<RosterSlot>
    ): RosterProblem? {
        if (!id.contains("vgc")) return null
        val rule = rules[id] ?: return RosterProblem.UNKNOWN_REGULATION
        if (team.size != 4) return RosterProblem.TEAM_SIZE
        if (team.count { it.species in rule.restricted } > rule.restrictedLimit) return RosterProblem.RESTRICTED_LIMIT
        return validateMembers(rule, team)
    }

    private fun validateMembers(
        rule: Rules,
        team: List<RosterSlot>
    ): RosterProblem? {
        val bases = mutableSetOf<String>()
        val items = mutableSetOf<String>()
        for (slot in team) {
            val mon = rule.species[slot.species] ?: return RosterProblem.SPECIES
            if (!bases.add(mon.base)) return RosterProblem.DUPLICATE_SPECIES
            if (!slot.item.isNullOrEmpty() && !items.add(slot.item)) return RosterProblem.DUPLICATE_ITEM
            invalidSet(rule, slot, mon)?.let { return it }
        }
        return null
    }

    private fun invalidSet(
        rule: Rules,
        slot: RosterSlot,
        mon: Species
    ): RosterProblem? {
        val traits =
            setOf(
                "pokemon:${slot.species}",
                "basepokemon:${mon.base}",
                "ability:${slot.ability}",
                "item:${slot.item.orEmpty()}"
            ) + slot.moves.map { "move:$it" }
        return when {
            slot.level !in 1..50 || (!rule.levelCap && slot.level != 50) -> RosterProblem.LEVEL
            slot.ability !in mon.abilities -> RosterProblem.ABILITY
            !slot.item.isNullOrEmpty() && slot.item !in rule.items -> RosterProblem.ITEM
            slot.moves.size !in 1..4 || slot.moves.toSet().size != slot.moves.size -> RosterProblem.MOVES
            !mon.canLearn(rule.moves, slot.moves) -> RosterProblem.MOVES
            rule.bannedSets.any { traits.containsAll(it) } -> RosterProblem.BANNED_COMBINATION
            else -> null
        }
    }
}
