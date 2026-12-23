package app.hexamon.cobblemon.core.protocol

import app.hexamon.cobblemon.core.domain.BattleDescriptor
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.util.Locale

/**
 * Cobblemon records both sides in `PokemonBattle.showdownMessages`. Use one normalizer per trainer
 * and pass it only the new chunks, in order, so private requests stay with the right side.
 */
class ShowdownProtocolNormalizer(
    private val battle: BattleDescriptor,
    private val pseudonymizer: BattlePseudonymizer = BattlePseudonymizer()
) {
    private val ourSeat: String = battle.ourSide.showdownId
    private var syntheticRulesInjected: Boolean = false

    // After |split|, Showdown sends the private event first and the public version second.
    // They can arrive in separate calls, so we keep the first until we can choose the right one.
    private var splitSeat: String? = null
    private var splitPrivate: String? = null

    /** Keep events visible to this seat and place its latest actionable request at the end of the batch. */
    fun normalizeChunks(rawChunks: List<String>): List<String> {
        val output = mutableListOf<String>()
        var actionable: String? = null
        for (chunk in rawChunks) {
            val lines = chunk.replace("\r\n", "\n").trimStart().split('\n')
            val header = lines.first().trim()
            val start =
                when {
                    header == "update" -> 1
                    header == "sideupdate" && lines.getOrNull(1)?.trim() == ourSeat -> 2
                    header.startsWith('|') -> 0
                    else -> continue
                }
            for (index in start until lines.size) {
                val raw = lines[index].trim()
                if (raw.isEmpty() && (index == lines.lastIndex || splitPrivate == null)) continue
                actionable = appendVisible(raw, output) ?: actionable
            }
        }
        actionable?.let { output += it }
        return output
    }

    private fun appendVisible(
        raw: String,
        output: MutableList<String>
    ): String? {
        val line = visibleLine(raw) ?: return null
        if (!line.startsWith("|request|")) {
            appendUpdate(line, output)
            return null
        }
        val request = parseRequest(line) ?: return null
        val normalized = encodeRequest(request)
        if (request.get("wait")?.asBoolean != true) return normalized
        output += normalized
        return null
    }

    private fun appendUpdate(
        line: String,
        output: MutableList<String>
    ) {
        if (line == "|start" && !syntheticRulesInjected) {
            injectSyntheticRules(output)
            syntheticRulesInjected = true
        }
        normalizeUpdateLine(line)?.let { output += it }
    }

    private fun visibleLine(line: String): String? {
        if (line == "|split" || line.startsWith("|split|", ignoreCase = true)) {
            splitSeat = line.substringAfter("|split|", "").trim().lowercase(Locale.ROOT)
            splitPrivate = null
            return null
        }
        val seat = splitSeat ?: return line
        val privateLine = splitPrivate
        if (privateLine == null) {
            splitPrivate = line
            return null
        }
        splitSeat = null
        splitPrivate = null
        return when {
            seat == ourSeat -> privateLine
            seat == "p1" || seat == "p2" -> line
            else -> null
        }
    }

    private fun injectSyntheticRules(output: MutableList<String>) {
        val normalizedRules = battle.ruleSet.map { it.lowercase(Locale.ROOT) }.toSet()
        if (battle.adjustLevel > 0) {
            output += "|rule|Adjust Level = ${battle.adjustLevel}"
        } else if (normalizedRules.none { it.contains("adjust level") }) {
            output += "|rule|!Adjust Level"
        }
        if (normalizedRules.none { it.contains("species clause") }) {
            output += "|rule|!Species Clause"
        }
        if (normalizedRules.none { it.contains("item clause") }) {
            output += "|rule|!Item Clause"
        }
        if (normalizedRules.none { it.contains("team preview") }) {
            output += "|rule|!Team Preview"
        }
    }

    /** Use this on an event already visible to the trainer. For raw battle traffic, use [normalizeChunks]. */
    fun normalizeUpdateLine(rawLine: String): String? {
        val line = rawLine.trimEnd()
        if (!line.startsWith('|') || '\r' in line || '\n' in line) return null

        val parts = line.split('|').toMutableList()
        val verb = parts[1]

        if (verb !in BATTLE_VERBS) return null

        val normalized =
            when (verb) {
                "tier" -> if (parts.getOrNull(2)?.trim().isNullOrEmpty()) null else line
                "rule" -> {
                    val ruleText = parts.getOrNull(2)?.trim().orEmpty()
                    if (ruleText.isEmpty() || isDroppedRule(ruleText)) null else line
                }
                "player" -> normalizePlayerLine(parts)
                "win" -> normalizeWinLine(parts)
                "-sidestart", "-sideend" -> normalizeSideConditionLine(parts)
                "poke" -> normalizePokeLine(parts)
                "switch", "drag", "replace", "detailschange" -> normalizeDetailsCarryingLine(parts)
                else -> normalizeGenericLine(parts)
            }
        return normalized?.let { UUID_REGEX.replace(it, "redacted") }
    }

    private fun normalizePlayerLine(parts: MutableList<String>): String? {
        val side = parts.getOrNull(2)?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (side != "p1" && side != "p2") return null
        val rawName = parts.getOrNull(3).orEmpty()
        val alias = pseudonymizer.registerPlayer(side, rawName)
        return "|player|$side|$alias||"
    }

    private fun normalizeWinLine(parts: List<String>): String? =
        pseudonymizer.playerAliasByName(parts.getOrNull(2).orEmpty())?.let { "|win|$it" }

    private fun normalizeSideConditionLine(parts: MutableList<String>): String {
        if (parts.size > 2) {
            parts[2] = rewriteSideReference(parts[2])
        }
        for (i in 3 until parts.size) {
            parts[i] = rewriteOptionalTag(parts[i])
        }
        return parts.joinToString("|")
    }

    private fun normalizePokeLine(parts: MutableList<String>): String {
        if (parts.size > 3) {
            parts[3] = stripUuidFromDetails(parts[3])
        }
        return parts.joinToString("|")
    }

    private fun normalizeDetailsCarryingLine(parts: MutableList<String>): String {
        if (parts.size > 2) {
            parts[2] = rewritePokemonIdent(parts[2])
        }
        if (parts.size > 3) {
            parts[3] = stripUuidFromDetails(parts[3])
        }
        for (i in 4 until parts.size) {
            parts[i] = rewriteOptionalTag(parts[i])
        }
        return parts.joinToString("|")
    }

    private fun normalizeGenericLine(parts: MutableList<String>): String {
        for (i in 2 until parts.size) {
            val segment = parts[i]
            parts[i] =
                when {
                    segment.startsWith("[of] ") -> rewriteOptionalTag(segment)
                    looksLikePokemonIdent(segment) -> rewritePokemonIdent(segment)
                    else -> segment
                }
        }
        return parts.joinToString("|")
    }

    /** Return null for malformed requests and requests intended for the other side. */
    fun normalizeRequestLine(rawLine: String): String? = parseRequest(rawLine)?.let(::encodeRequest)

    private fun encodeRequest(request: JsonObject): String =
        "|request|" + UUID_REGEX.replace(GSON.toJson(request), "redacted")

    private fun parseRequest(rawLine: String): JsonObject? {
        if (!rawLine.startsWith("|request|")) return null
        val root = readObject(rawLine.removePrefix("|request|")) ?: return null
        if (!validRequest(root)) return null
        root.keySet().retainAll(REQUEST_KEYS)
        val side = root.get("side")
        if (side == null) {
            // Showdown can send a wait marker without identifying the side. Only the marker is safe to keep.
            return if (root.get("wait")?.asBoolean == true) JsonObject().apply { addProperty("wait", true) } else null
        }
        return root.takeIf { side.isJsonObject && normalizeRequestSide(side.asJsonObject) }
    }

    private fun normalizeRequestSide(side: JsonObject): Boolean {
        val id = side.get("id") ?: return false
        if (!id.isJsonPrimitive || id.asString != ourSeat) return false
        side.keySet().retainAll(SIDE_KEYS)
        val roster = side.get("pokemon")
        if (roster != null && (!roster.isJsonArray || !roster.asJsonArray.all(::validMember))) return false
        val rawName =
            side
                .get("name")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                .orEmpty()
        side.addProperty("name", pseudonymizer.registerPlayer(ourSeat, rawName))
        roster?.asJsonArray?.forEach { member ->
            val mon = member.asJsonObject
            mon.keySet().retainAll(MEMBER_KEYS)
            mon.addProperty("ident", rewritePokemonIdent(mon.get("ident").asString))
            mon.get("details")?.let { mon.addProperty("details", stripUuidFromDetails(it.asString)) }
        }
        return true
    }

    private fun validMember(element: JsonElement): Boolean {
        if (!element.isJsonObject) return false
        val mon = element.asJsonObject
        val ident = mon.get("ident")?.takeIf { it.isJsonPrimitive }?.asString ?: return false
        val details = mon.get("details")
        return (details == null || details.isJsonPrimitive) &&
            ident.startsWith(ourSeat) &&
            looksLikePokemonIdent(ident) &&
            ident.substringAfter(':').isNotBlank()
    }

    private fun rewritePokemonIdent(token: String): String {
        val colon = token.indexOf(':')
        if (colon < 2) return token
        val pos = token.substring(0, colon).trim()
        if (!POSITION_REGEX.matches(pos)) return token
        val rawName = token.substring(colon + 1).trim()
        if (rawName.isEmpty()) return token
        val alias = pseudonymizer.pokemonAlias(pos.substring(0, 2), rawName)
        return "$pos: $alias"
    }

    private fun rewriteSideReference(token: String): String {
        val colon = token.indexOf(':')
        if (colon < 2) return token
        val side = token.substring(0, colon).trim().lowercase(Locale.ROOT)
        if (side != "p1" && side != "p2") return token
        val rawName = token.substring(colon + 1).trim()
        val alias =
            if (rawName.isNotEmpty()) {
                pseudonymizer.registerPlayer(side, rawName)
            } else {
                pseudonymizer.playerAliasForSide(side)
            }
        return "$side: $alias"
    }

    private fun rewriteOptionalTag(segment: String): String {
        if (!segment.startsWith("[of] ")) return segment
        val inner = segment.removePrefix("[of] ").trim()
        return "[of] ${rewritePokemonIdent(inner)}"
    }

    private fun looksLikePokemonIdent(segment: String): Boolean {
        val colon = segment.indexOf(':')
        if (colon < 2) return false
        val prefix = segment.substring(0, colon).trim()
        return POSITION_REGEX.matches(prefix)
    }

    private fun isDroppedRule(ruleText: String): Boolean {
        val lower = ruleText.lowercase(Locale.ROOT)
        return DROPPED_RULE_PREFIXES.any { lower.startsWith(it) }
    }

    companion object {
        private val GSON: Gson = Gson()
        private val TRUE = JsonPrimitive(true)
        private val FALSE = JsonPrimitive(false)
        private val UUID_REGEX = Regex("[0-9a-fA-F]{8}(?:-?[0-9a-fA-F]{4}){3}-?[0-9a-fA-F]{12}")
        private val POSITION_REGEX: Regex = Regex("^p[12][a-c]?$")
        private val REQUEST_KEYS = setOf("active", "forceSwitch", "side", "wait", "noCancel", "rqid", "update")
        private val SIDE_KEYS = setOf("name", "id", "pokemon")
        private val MOVE_KEYS = setOf("move", "id", "pp", "maxpp", "target", "disabled", "disabledSource")
        private val ACTIVE_KEYS =
            setOf(
                "moves",
                "trapped",
                "maybeTrapped",
                "maybeDisabled",
                "canMegaEvo",
                "canUltraBurst",
                "canZMove",
                "canDynamax",
                "maxMoves",
                "canTerastallize",
                "canMegaEvoX",
                "canMegaEvoY"
            )
        private val MEMBER_KEYS =
            setOf(
                "ident",
                "details",
                "condition",
                "active",
                "stats",
                "moves",
                "baseAbility",
                "ability",
                "item",
                "pokeball",
                "commanding",
                "reviving",
                "teraType",
                "terastallized",
                "hpType",
                "gigantamax"
            )

        // New event types stay local until we've checked which fields can identify a player or reveal a team.
        private val BATTLE_VERBS =
            """
            player teamsize gametype gen tier rated clearpoke poke teampreview start rule turn upkeep win tie
            switch drag replace detailschange cant faint move swap
            -ability -activate -anim -block -boost -center -clearallboost -clearnegativeboost -clearpositiveboost
            -clearboost -combine -copyboost -crit -curestatus -cureteam -damage -endability -end -enditem -fail
            -fieldactivate -fieldend -fieldstart -formechange -heal -hitcount -immune -invertboost -item -mega
            -miss -nothing -prepare -mustrecharge -resisted -setboost -sethp -sideend -sidestart -singlemove
            -singleturn -start -status -supereffective -swapboost -swapsideconditions -terastallize -transform
            -unboost -waiting -weather -zbroken -zpower -primal -burst -dynamax -candynamax -ohko -notarget
            """.trimIndent().split(Regex("\\s+")).toSet()
        private val DROPPED_RULE_PREFIXES: Set<String> = setOf("wild alpha", "bag clause")

        private fun readObject(payload: String): JsonObject? =
            try {
                JsonReader(StringReader(payload)).use { reader ->
                    val parsed = GSON.getAdapter(JsonElement::class.java).read(reader)
                    parsed.takeIf { it.isJsonObject && reader.peek() == JsonToken.END_DOCUMENT }?.asJsonObject
                }
            } catch (_: Exception) {
                null
            }

        private fun validRequest(root: JsonObject): Boolean {
            if (root.has("teamPreview") && root.get("teamPreview") != FALSE) return false
            if (root.has("rqid") && root.get("rqid").toString().toIntOrNull() == null) return false
            for (flag in listOf("wait", "noCancel", "update")) {
                val value = root.get(flag) ?: continue
                if (value != TRUE && value != FALSE) return false
            }
            val forced = root.get("forceSwitch")
            if (forced != null && !booleanArray(forced)) return false
            val active = root.get("active")
            return active == null || active.isJsonArray && active.asJsonArray.all(::validSlot)
        }

        private fun booleanArray(value: JsonElement): Boolean =
            value.isJsonArray && value.asJsonArray.all { it == TRUE || it == FALSE }

        private fun validSlot(slot: JsonElement): Boolean {
            if (slot.isJsonNull) return true
            if (!slot.isJsonObject) return false
            val obj = slot.asJsonObject
            obj.keySet().retainAll(ACTIVE_KEYS)
            val moves = obj.get("moves") ?: return false
            return moves.isJsonArray &&
                moves.asJsonArray.all { move ->
                    if (move.isJsonObject) move.asJsonObject.keySet().retainAll(MOVE_KEYS)
                    move.isJsonObject
                }
        }

        /** Cobblemon inserts a UUID after the species. Keep the remaining details, such as level and gender. */
        fun stripUuidFromDetails(details: String): String {
            if (!details.contains(',')) return details.trim()
            return details
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !UUID_REGEX.matches(it) }
                .joinToString(", ")
        }
    }
}
