package app.hexamon.cobblemon.core.protocol

import app.hexamon.cobblemon.core.domain.BattleGimmick
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChoiceParserTest {
    @Test
    fun `parses doubles joint move with target and terastallize gimmick`() {
        val result = ChoiceParser.parse("move 1 2, move 3 -1 terastallize")
        assertTrue(result is ChoiceParseResult.Success)
        val choices = (result as ChoiceParseResult.Success).choices
        assertEquals(
            listOf(
                ParsedSlotChoice.Move(moveSlot1Based = 1, targetDigit = 2, gimmick = null),
                ParsedSlotChoice.Move(moveSlot1Based = 3, targetDigit = -1, gimmick = BattleGimmick.TERASTALLIZE)
            ),
            choices
        )
        assertEquals("terastal", BattleGimmick.TERASTALLIZE.cobblemonId)
        assertEquals("max", BattleGimmick.DYNAMAX.cobblemonId)
    }

    @Test
    fun `strips choose prefix and rqid suffix and supports all gimmicks`() {
        val result = ChoiceParser.parse("/choose move 2 +1 dynamax, switch 4|17")
        assertTrue(result is ChoiceParseResult.Success)
        val choices = (result as ChoiceParseResult.Success).choices
        assertEquals(
            listOf(
                ParsedSlotChoice.Move(moveSlot1Based = 2, targetDigit = 1, gimmick = BattleGimmick.DYNAMAX),
                ParsedSlotChoice.Switch(partySlot1Based = 4)
            ),
            choices
        )
    }

    @Test
    fun `parses singles move pass and default`() {
        assertEquals(
            ChoiceParseResult.Success(listOf(ParsedSlotChoice.Move(4, null, BattleGimmick.MEGA))),
            ChoiceParser.parse("move 4 mega")
        )
        assertEquals(
            ChoiceParseResult.Success(listOf(ParsedSlotChoice.Switch(3), ParsedSlotChoice.Pass)),
            ChoiceParser.parse("switch 3, pass")
        )
        assertEquals(
            ChoiceParseResult.Success(listOf(ParsedSlotChoice.Default)),
            ChoiceParser.parse("default")
        )
    }

    @Test
    fun `rejects out of range slots and invalid verbs`() {
        assertTrue(ChoiceParser.parse("") is ChoiceParseResult.Failure)
        assertTrue(ChoiceParser.parse("move 5") is ChoiceParseResult.Failure)
        assertTrue(ChoiceParser.parse("move 1 3") is ChoiceParseResult.Failure)
        assertTrue(ChoiceParser.parse("switch 7") is ChoiceParseResult.Failure)
        assertTrue(ChoiceParser.parse("team 1234") is ChoiceParseResult.Failure)
        assertTrue(ChoiceParser.parse("move 1 bogus") is ChoiceParseResult.Failure)
    }
}
