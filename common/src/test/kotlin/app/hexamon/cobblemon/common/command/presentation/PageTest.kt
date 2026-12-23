package app.hexamon.cobblemon.common.command.presentation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PageTest {
    @Test
    fun `empty results and stale page numbers always show a valid page`() {
        val empty = Page.of(emptyList<String>(), requested = 9, size = 4)
        assertEquals(1, empty.number)
        assertEquals(1, empty.pages)
        assertEquals(emptyList<String>(), empty.items)

        val rows = (1..9).toList()
        val last = Page.of(rows, requested = Int.MAX_VALUE, size = 4)
        assertEquals(3, last.pages)
        assertEquals(listOf(9), last.items)
        val afterDeletion = Page.of(rows.dropLast(1), last.number, 4)
        assertEquals(2, afterDeletion.number)
        assertEquals(listOf(5, 6, 7, 8), afterDeletion.items)
        assertEquals(rows.take(4), Page.of(rows, requested = -1, size = 4).items)
        assertThrows(IllegalArgumentException::class.java) { Page.of(rows, 1, 0) }
    }
}
