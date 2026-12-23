package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.FormatInfo

/**
 * Each Hexamon session covers one closed-sheet doubles game. In a best-of-three, the server
 * keeps score and opens a separate session for each rematch.
 */
internal class FormatCompatibility(
    private val battle: BattleDescriptor
) {
    // Showdown can list rules separately or append them as format@@@rule,rule. A leading ! repeals a rule.
    private val rules =
        (battle.ruleSet + battle.formatMod)
            .flatMap { it.split("@@@", ",") }
            .map { it.trim() }
            .filterNot { it.startsWith("!") }
            .map(::compact)
    private val picked =
        rules
            .filter { it.startsWith("pickedteamsize") && it != "pickedteamsizeauto" }
            .map { it.removePrefix("pickedteamsize").toIntOrNull() ?: 0 }
            .distinct()
    private val teams = listOfNotNull(battle.teamSize, battle.opponentTeamSize)
    private val identities =
        rules
            .map { it.removePrefix("format") }
            .filter { it.startsWith("gen") || it.startsWith("vgc") || it.startsWith("championsvgc") || REG.matches(it) }

    fun battleProblem(): FormatRejection? =
        when {
            battle.actorsPerSide != 1 || battle.slotsPerActor != 2 -> FormatRejection.UNSUPPORTED_GEOMETRY
            rules.any(::series) -> FormatRejection.UNSUPPORTED_SERIES
            rules.any(::openSheets) -> FormatRejection.OPEN_TEAM_SHEETS
            teams.any { it !in DOUBLES_TEAM } -> FormatRejection.TEAM_SIZE_MISMATCH
            picked.size > 1 || picked.any { it !in DOUBLES_TEAM || it > teams.min() } ->
                FormatRejection.TEAM_SIZE_MISMATCH
            else -> null
        }

    fun problem(format: FormatInfo): FormatRejection? {
        unsupported(format)?.let { return it }
        return when {
            format.generation != battle.generation -> FormatRejection.GENERATION_MISMATCH
            !teamsFit(format.bring) -> FormatRejection.TEAM_SIZE_MISMATCH
            !identities.all { agrees(it, format) } -> FormatRejection.RULE_CONFLICT
            else -> null
        }
    }

    // A six-member party can fit a bring-four format if the battle explicitly picks four.
    // Without that rule, we need room for every member of both parties.
    private fun teamsFit(bring: Int): Boolean {
        val selected = picked.singleOrNull()
        return if (selected == null) teams.all { it <= bring } else selected == bring
    }

    private fun agrees(
        identity: String,
        format: FormatInfo
    ): Boolean {
        val id = compact(format.id)
        val gen = "gen${format.generation}"
        return when {
            identity == gen -> !id.startsWith("${gen}champions")
            identity == "${gen}champions" -> id.startsWith(identity)
            REG.matches(identity) -> id.endsWith(identity)
            else -> identity == id || identity == id.removePrefix(gen) || identity == compact(format.displayName)
        }
    }

    companion object {
        private val DOUBLES_TEAM = 2..6
        private val REG = Regex("reg[a-z]{1,2}")
        private val DOUBLES = Regex("gen([0-9]+)(?:champions)?(?:vgc|doubles)[a-z0-9]*")
        private val SERIES = Regex("(?:bo[2-9][0-9]*|bestof(?:[2-9][0-9]*|three|five))(?:ots|cts)?$")

        private fun compact(value: String): String =
            value.lowercase().filter { it.isLetterOrDigit() }.replace("regulation", "reg")

        private fun series(value: String): Boolean = SERIES.containsMatchIn(value)

        private fun openSheets(value: String): Boolean =
            value == "ots" || value.endsWith("openteamsheets") || value.endsWith("openteamsheetstrue")

        fun invalidId(id: String): FormatRejection? {
            val key = compact(id)
            return when {
                series(key) -> FormatRejection.UNSUPPORTED_SERIES
                openSheets(key) -> FormatRejection.OPEN_TEAM_SHEETS
                else -> null
            }
        }

        fun unsupported(format: FormatInfo): FormatRejection? {
            invalidId(format.id)?.let { return it }
            val match = DOUBLES.matchEntire(format.id) ?: return FormatRejection.UNSUPPORTED_GEOMETRY
            return when {
                format.openTeamSheets -> FormatRejection.OPEN_TEAM_SHEETS
                format.generation <= 0 || match.groupValues[1].toIntOrNull() != format.generation ->
                    FormatRejection.INCOMPLETE_FORMAT
                format.bring !in DOUBLES_TEAM -> FormatRejection.INCOMPLETE_FORMAT
                !VgcRoster.supported(format.id) -> FormatRejection.INCOMPLETE_FORMAT
                else -> null
            }
        }
    }
}
