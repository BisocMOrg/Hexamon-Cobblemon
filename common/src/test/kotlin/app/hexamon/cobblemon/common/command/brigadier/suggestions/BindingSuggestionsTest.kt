package app.hexamon.cobblemon.common.command.brigadier.suggestions

import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.domain.ModelStatus
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class BindingSuggestionsTest {
    private val doubles = FormatInfo("gen9doublesou", "Doubles", 9, false, 6)
    private val singles = FormatInfo("gen9ou", "Singles", 9, false, 6)
    private val openSheets = FormatInfo("gen9vgc2025regi", "VGC", 9, true, 4)
    private val model =
        ModelInfo(
            id = "mixed",
            displayName = "Mixed",
            descriptor = "",
            summary = "",
            status = ModelStatus.AVAILABLE,
            tier = "",
            formatIds = listOf(singles.id, doubles.id, openSheets.id, doubles.id),
            searchModes = listOf(SearchMode.OFF, SearchMode.FULL),
            defaultPolicy = PolicyMode.Default
        )
    private val catalog =
        CatalogSnapshot(
            models =
                listOf(
                    model,
                    model.copy(id = "unsupported", formatIds = listOf(singles.id, openSheets.id)),
                    model.copy(id = "empty", formatIds = emptyList()),
                    model.copy(id = "missing", formatIds = listOf("absent")),
                    model.copy(id = "offline", status = ModelStatus.OFFLINE),
                    model.copy(id = "standard", searchModes = listOf(SearchMode.OFF))
                ),
            formats = listOf(doubles, singles, openSheets),
            fetchedAt = Instant.ofEpochSecond(1)
        )

    @Test
    fun `models without playable formats offer no arguments even when typed manually`() {
        assertEquals(listOf("mixed", "standard"), catalog.suggestedModels())
        for (id in listOf("unsupported", "empty", "missing", "offline", "unknown")) {
            assertTrue(catalog.suggestedFormats(id).isEmpty(), id)
            assertTrue(catalog.suggestedSearchModes(NpcBinding(id, "auto")).isEmpty(), id)
        }
    }

    @Test
    fun `only a compatible model and format offer supported search modes`() {
        assertEquals(listOf("auto", doubles.id), catalog.suggestedFormats("MIXED"))
        for (format in listOf("AUTO", doubles.id.uppercase())) {
            assertEquals(listOf("off", "full"), catalog.suggestedSearchModes(NpcBinding("Mixed", format)))
        }
        assertTrue(catalog.suggestedSearchModes(NpcBinding("mixed", singles.id)).isEmpty())
        assertTrue(catalog.suggestedSearchModes(NpcBinding("mixed", "unknown")).isEmpty())
        assertTrue(catalog.suggestedSearchModes(NpcBinding("standard", "auto")).isEmpty())
    }
}
