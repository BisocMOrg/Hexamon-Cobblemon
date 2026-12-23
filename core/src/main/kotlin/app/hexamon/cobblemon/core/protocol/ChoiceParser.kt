package app.hexamon.cobblemon.core.protocol

import app.hexamon.cobblemon.core.domain.BattleGimmick
import java.util.Locale

sealed interface ParsedSlotChoice {
    data class Move(
        val moveSlot1Based: Int,
        val targetDigit: Int? = null,
        val gimmick: BattleGimmick? = null
    ) : ParsedSlotChoice

    data class Switch(
        val partySlot1Based: Int
    ) : ParsedSlotChoice

    data object Pass : ParsedSlotChoice

    data object Default : ParsedSlotChoice
}

sealed interface ChoiceParseResult {
    data class Success(
        val choices: List<ParsedSlotChoice>
    ) : ChoiceParseResult

    data class Failure(
        val reason: String
    ) : ChoiceParseResult
}

/**
 * A doubles choice such as `move 1 2, switch 4` gives one action per slot. We check the syntax
 * and slot numbers here. Cobblemon checks whether each action is legal in the current battle.
 */
object ChoiceParser {
    private const val MIN_MOVE_SLOT: Int = 1
    private const val MAX_MOVE_SLOT: Int = 4
    private const val MIN_PARTY_SLOT: Int = 1
    private const val MAX_PARTY_SLOT: Int = 6
    private val VALID_TARGET_DIGITS: Set<Int> = setOf(-2, -1, 1, 2)

    fun parse(rawChoice: String): ChoiceParseResult {
        val cleaned =
            rawChoice
                .trim()
                .removePrefix("/choose")
                .trim()
                .substringBefore('|')
                .trim()

        if (cleaned.isEmpty()) {
            return ChoiceParseResult.Failure("Empty choice string")
        }

        val atoms = cleaned.split(',').map { it.trim() }
        if (atoms.any { it.isEmpty() }) {
            return ChoiceParseResult.Failure("Malformed comma-separated choice '$rawChoice'")
        }

        val parsed = mutableListOf<ParsedSlotChoice>()
        for (atom in atoms) {
            when (val slot = parseAtom(atom)) {
                is AtomResult.Ok -> parsed += slot.choice
                is AtomResult.Err -> return ChoiceParseResult.Failure(slot.reason)
            }
        }
        return ChoiceParseResult.Success(parsed)
    }

    private sealed interface AtomResult {
        data class Ok(
            val choice: ParsedSlotChoice
        ) : AtomResult

        data class Err(
            val reason: String
        ) : AtomResult
    }

    private fun parseAtom(atom: String): AtomResult {
        val tokens = atom.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return AtomResult.Err("Empty choice atom")
        return when (tokens[0].lowercase(Locale.ROOT)) {
            "pass" -> {
                if (tokens.size != 1) {
                    AtomResult.Err("Unexpected arguments to pass: '$atom'")
                } else {
                    AtomResult.Ok(ParsedSlotChoice.Pass)
                }
            }
            "default" -> {
                if (tokens.size != 1) {
                    AtomResult.Err("Unexpected arguments to default: '$atom'")
                } else {
                    AtomResult.Ok(ParsedSlotChoice.Default)
                }
            }
            "switch" -> parseSwitchAtom(tokens, atom)
            "move" -> parseMoveAtom(tokens, atom)
            else -> AtomResult.Err("Unsupported choice verb '${tokens[0]}' in '$atom'")
        }
    }

    private fun parseSwitchAtom(
        tokens: List<String>,
        atom: String
    ): AtomResult {
        if (tokens.size != 2) {
            return AtomResult.Err("Expected 'switch <slot>' in '$atom'")
        }
        val slot =
            tokens[1].toIntOrNull()
                ?: return AtomResult.Err("Non-integer switch slot '${tokens[1]}' in '$atom'")
        if (slot !in MIN_PARTY_SLOT..MAX_PARTY_SLOT) {
            return AtomResult.Err("Switch slot $slot out of bounds ($MIN_PARTY_SLOT..$MAX_PARTY_SLOT)")
        }
        return AtomResult.Ok(ParsedSlotChoice.Switch(slot))
    }

    private fun parseMoveAtom(
        tokens: List<String>,
        atom: String
    ): AtomResult {
        if (tokens.size < 2 || tokens.size > 4) {
            return AtomResult.Err("Invalid move syntax '$atom'")
        }
        val moveSlot =
            tokens[1].toIntOrNull()
                ?: return AtomResult.Err("Non-integer move slot '${tokens[1]}' in '$atom'")
        if (moveSlot !in MIN_MOVE_SLOT..MAX_MOVE_SLOT) {
            return AtomResult.Err("Move slot $moveSlot out of bounds ($MIN_MOVE_SLOT..$MAX_MOVE_SLOT)")
        }

        var targetDigit: Int? = null
        var gimmick: BattleGimmick? = null

        for (i in 2 until tokens.size) {
            val token = tokens[i]
            val parsedTarget = token.removePrefix("+").toIntOrNull()
            if (parsedTarget != null) {
                if (targetDigit != null) {
                    return AtomResult.Err("Duplicate target in '$atom'")
                }
                if (parsedTarget !in VALID_TARGET_DIGITS) {
                    return AtomResult.Err("Target digit $parsedTarget out of bounds in '$atom'")
                }
                targetDigit = parsedTarget
                continue
            }
            val parsedGimmick =
                BattleGimmick.fromShowdownToken(token)
                    ?: return AtomResult.Err("Unknown move modifier '$token' in '$atom'")
            if (gimmick != null) {
                return AtomResult.Err("Duplicate gimmick modifier in '$atom'")
            }
            gimmick = parsedGimmick
        }

        return AtomResult.Ok(ParsedSlotChoice.Move(moveSlot, targetDigit, gimmick))
    }
}
