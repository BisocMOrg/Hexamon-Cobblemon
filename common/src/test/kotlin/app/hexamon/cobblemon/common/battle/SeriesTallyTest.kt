package app.hexamon.cobblemon.common.battle

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class SeriesTallyTest {
    @Test
    fun `first to two stops at a sweep or a third decisive game`() {
        for (side in listOf(SeriesResult.PLAYER, SeriesResult.TRAINER)) {
            for (split in listOf(false, true)) {
                val tally = SeriesTally()
                val other = if (side == SeriesResult.PLAYER) SeriesResult.TRAINER else SeriesResult.PLAYER

                fun game(result: SeriesResult) {
                    val id = UUID.randomUUID()
                    tally.begin(id)
                    assertFalse(tally.record(UUID.randomUUID(), side))
                    assertTrue(tally.record(id, result))
                    tally.begin(id)
                    assertFalse(tally.record(id, other))
                }
                game(SeriesResult.NO_CONTEST)
                assertEquals("0-0", tally.score)
                game(side)
                if (split) game(other)
                assertFalse(tally.complete)
                game(side)
                assertTrue(tally.complete)
                val extra = UUID.randomUUID()
                tally.begin(extra)
                assertFalse(tally.record(extra, other))
                val losses = if (split) 1 else 0
                assertEquals(if (side == SeriesResult.PLAYER) "2-$losses" else "$losses-2", tally.score)
            }
        }
    }
}
