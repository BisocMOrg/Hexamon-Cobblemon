package app.hexamon.cobblemon.common.client

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TrainerLayoutTest {
    private val frame = Box(12, 20, 440, 212)

    @Test
    fun `portrait divider and model field stay aligned at full width`() {
        val layout = TrainerLayout(frame, listOf("off", "full"))
        assertEquals(210, layout.dividerX)
        assertEquals(Box(13, 52, 83, 90), layout.trainerPortrait)
        assertEquals(Box(228, 81, 141, 25), layout.modelField)
        assertEquals(Box(367, 55, 83, 83), layout.modelPortrait)
        assertEquals(96, layout.portraits.center)
        assertEquals(2, layout.settings.y - layout.portraits.bottom)
    }

    @Test
    fun `standard play uses the whole settings row even if off is repeated`() {
        for (modes in listOf(emptyList(), listOf("off"), listOf("off", "off"))) {
            val layout = TrainerLayout(frame, modes)
            assertNull(layout.searchDividerX)
            assertEquals(Box(23, 161, 418, 23), layout.formatField)
        }
    }

    @Test
    fun `format and search controls use equal columns independent of the portrait divider`() {
        val layout = TrainerLayout(frame, listOf("off", "full"))
        assertEquals(232, layout.searchDividerX)
        assertEquals(Box(23, 161, 198, 23), layout.formatField)
        assertEquals(Box(242, 161, 98, 23), layout.searchButton(0))
        assertEquals(Box(342, 161, 98, 23), layout.searchButton(1))
    }

    @Test
    fun `a narrow odd width scales the portraits and keeps all choices inside the panel`() {
        val layout = TrainerLayout(Box(0, 0, 321, 212), listOf("off", "light", "full"))
        assertEquals(64, layout.trainerPortrait.w)
        assertEquals(144, layout.dividerX)
        assertEquals(160, layout.searchDividerX)
        assertEquals(Box(162, 61, 95, 25), layout.modelField)
        assertEquals(Box(264, 141, 45, 23), layout.searchButton(2))
    }
}
