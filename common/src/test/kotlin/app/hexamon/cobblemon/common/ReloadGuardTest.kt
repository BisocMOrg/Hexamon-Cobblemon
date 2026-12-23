package app.hexamon.cobblemon.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReloadGuardTest {
    @Test
    fun `reload skips all work until the final Hexamon controller is gone`() {
        for (active in listOf(2, 1)) {
            assertNull(reloadIfIdle(active) { error("Active controllers still need their watchdog") })
        }
        val warnings = listOf("Missing API key")
        assertEquals(warnings, reloadIfIdle(0) { warnings })
        assertEquals(emptyList<String>(), reloadIfIdle(0) { emptyList() })
    }
}
