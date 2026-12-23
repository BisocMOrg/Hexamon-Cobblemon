package app.hexamon.cobblemon.common.command.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class BindingBrowserTest {
    private val live =
        BindingEntry(
            label = "Zoe",
            modelId = "almanac-3-glance",
            modelName = "Glance",
            uuid = UUID.fromString("ac901397-6272-4230-af4f-7d8936453de6"),
            savedName = "Prior name",
            classId = "demo:trainer/elite_four",
            location = "Nether · 15 82 -9"
        )
    private val group = BindingEntry("gym_leader", "hexamon-base", "Hexamon Base", classId = "demo:gym_leader")
    private val offline =
        (1L..5L).map { BindingEntry("Ace", "hexamon-base", "Hexamon Base", uuid = UUID(0, it)) }

    @Test
    fun `search combines terms across all pages and matches identifiers before truncation`() {
        val entries = offline + live + group

        fun search(query: String) = bindingPage(entries.asSequence(), query, 3, true, false)

        for (query in listOf("  GLANCE   zoe ", "prior name", "almanac-3", "elite_four", "ac901397", "ac9013976272")) {
            val result = search(query)
            assertEquals(1, result.total, query)
            assertEquals(1, result.page)
            assertEquals(query, result.query)
            assertEquals(live.uuid.toString(), result.rows.single().uuid)
        }
        assertEquals("gym_leader", search("class demo:gym").rows.single().label)
        assertEquals(6, search("Hexamon Base").total)
        assertEquals(7, search(" ").total)
        val longName = live.copy(label = "A".repeat(50) + " Champion")
        val row = bindingPage(sequenceOf(longName), "champion", 1, true, false).rows.single()
        assertEquals(48, row.label.length)
    }

    @Test
    fun `paging is stable across input order and handles empty or out of range pages`() {
        val all = offline + live + group
        val first = bindingPage(all.asSequence(), "", 0, false, false)
        val second = bindingPage(all.reversed().asSequence(), "", Int.MAX_VALUE, false, false)
        assertEquals(1, first.page)
        assertEquals(2, second.page)
        assertEquals(2, first.pages)
        assertEquals(4, first.rows.size)
        assertEquals(3, second.rows.size)
        assertEquals(all.map { it.uuid?.toString() }, (first.rows + second.rows).map { it.uuid })

        val empty = bindingPage(all.asSequence(), "Missing", 2, false, false)
        assertEquals(0, empty.total)
        assertEquals(1, empty.page)
        assertEquals(1, empty.pages)
        assertTrue(empty.rows.isEmpty())
    }

    @Test
    fun `only loaded visible destinations permit teleport and classes cannot be managed as trainers`() {
        val hidden = live.row(canManage = false, canTeleport = false)
        assertNull(hidden.location)
        assertFalse(hidden.unloaded)
        assertFalse(offline.first().row(canManage = true, canTeleport = false).unloaded)
        assertFalse(hidden.manage)
        assertFalse(hidden.teleport)
        val visible = live.row(canManage = false, canTeleport = true)
        assertEquals(live.location, visible.location)
        assertEquals("ac901397", visible.detail)
        assertTrue(visible.teleport)
        assertFalse(visible.unloaded)
        assertFalse(visible.manage)
        val unloaded = offline.first().row(canManage = true, canTeleport = true)
        assertTrue(unloaded.manage)
        assertTrue(unloaded.unloaded)
        assertFalse(unloaded.teleport)
        assertNull(unloaded.location)
        val classRow = group.row(canManage = true, canTeleport = true)
        assertNull(classRow.uuid)
        assertFalse(classRow.unloaded)
        assertFalse(classRow.manage)
        assertFalse(classRow.teleport)
    }
}
