package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.config.DefaultsConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelStatus
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.wire.HexamonWireCodec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant

class BindingRulesTest {
    private val glance =
        HexamonWireCodec
            .decodeModels(
                """
                {"models": [{
                  "id": "almanac-3-glance",
                  "status": "MODEL_STATUS_AVAILABLE",
                  "display_name": "Almanac-3 Glance",
                  "portrait": "fan",
                  "format_ids": ["gen9vgc2025regi", "gen8vgc2022"],
                  "search_modes": ["SEARCH_MODE_OFF", "SEARCH_MODE_FULL"],
                  "default_policy": {"greedy": {}}
                }]}
                """.trimIndent()
            ).single()
    private val fixed =
        glance.copy(
            id = "fixed",
            displayName = "Fixed",
            searchModes = listOf(SearchMode.OFF),
            formatIds = listOf("gen9vgc2025regi")
        )
    private val offline = glance.copy(id = "offline", status = ModelStatus.OFFLINE)
    private val catalog =
        CatalogSnapshot(
            listOf(offline, fixed, glance),
            listOf(
                FormatInfo("gen9vgc2025regi", "VGC 2025 Regulation I", 9, false, 4),
                FormatInfo("gen8vgc2022", "VGC 2022", 8, false, 4)
            ),
            Instant.ofEpochSecond(1)
        )
    private val defaults = DefaultsConfig(model = glance.id, format = "gen8vgc2022")
    private val battle = BattleDescriptor("battle", 9, 2, 1, -1, 4, emptySet(), Side.P2)

    @Test
    fun `reads catalog portrait and defaults missing search metadata to standard play`() {
        assertEquals("Almanac-3 Glance", glance.displayName)
        assertEquals("fan", glance.portrait)
        assertEquals(PolicyMode.Greedy, glance.defaultPolicy)
        assertEquals(listOf(SearchMode.OFF, SearchMode.FULL), glance.searchModes)
        val minimal = HexamonWireCodec.decodeModels("""{"models":[{"id":"minimal"}]}""").single()
        assertEquals("", minimal.portrait)
        assertEquals(listOf(SearchMode.OFF), minimal.searchModes)
    }

    @Test
    fun `rejects unavailable and unknown models including inherited defaults`() {
        assertNotNull(BindingRules.problem(NpcBinding(modelId = "unknown"), defaults, catalog))
        assertNotNull(BindingRules.problem(NpcBinding(), defaults.copy(model = offline.id), catalog))
        assertNotNull(BindingRules.problem(NpcBinding(), defaults, catalog.copy(models = emptyList())))
        assertEquals(fixed.id, FormatResolver.resolveModelId(null, "", catalog))
        assertEquals(glance.id, FormatResolver.resolveModelId("ALMANAC-3-GLANCE", "", catalog))
    }

    @Test
    fun `explicit auto overrides a fixed server format and null still checks inherited compatibility`() {
        assertEquals(
            "gen8vgc2022",
            FormatResolver.resolveFormatId(null, defaults.format, glance.id, battle.copy(generation = 8), catalog)
        )
        assertNull(FormatResolver.resolveFormatId(null, defaults.format, glance.id, battle, catalog))
        assertEquals(
            "gen9vgc2025regi",
            FormatResolver.resolveFormatId(NpcBinding.AUTO_FORMAT, defaults.format, glance.id, battle, catalog)
        )
        val binding = NpcBinding(modelId = fixed.id)
        assertNotNull(BindingRules.problem(binding, defaults, catalog))
        assertNull(BindingRules.problem(binding.copy(formatId = NpcBinding.AUTO_FORMAT), defaults, catalog))
    }

    @Test
    fun `formats must be advertised by the selected model even when listed globally`() {
        val binding = NpcBinding(modelId = fixed.id, formatId = "gen8vgc2022")
        assertNotNull(BindingRules.problem(binding, defaults, catalog))
        assertNull(FormatResolver.resolveFormatId(binding.formatId, "auto", fixed.id, battle, catalog))
        val noFormats = catalog.copy(models = listOf(fixed.copy(formatIds = emptyList())))
        assertNotNull(BindingRules.problem(binding.copy(formatId = "auto"), defaults, noFormats))
        assertNull(FormatResolver.resolveFormatId("auto", "auto", fixed.id, battle, noFormats))
    }

    @Test
    fun `only advertised search choices can override or inherit paid search`() {
        val paid = defaults.copy(search = SearchMode.FULL, format = "auto")
        assertNull(BindingRules.problem(NpcBinding(), paid, catalog))
        assertNotNull(BindingRules.problem(NpcBinding(searchMode = SearchMode.LIGHT), paid, catalog))
        val switched = NpcBinding(modelId = fixed.id)
        assertNotNull(BindingRules.problem(switched, paid, catalog))
        assertNull(BindingRules.problem(switched.copy(searchMode = SearchMode.OFF), paid, catalog))
        assertNull(BindingRules.problem(NpcBinding(searchMode = SearchMode.FULL), defaults, catalog))
    }

    @Test
    fun `before refresh standard bindings can be stored but no unverified session can start`() {
        val empty = CatalogSnapshot.EMPTY
        assertNull(BindingRules.problem(NpcBinding(), defaults, empty))
        assertNull(FormatResolver.resolveFormatId(null, defaults.format, glance.id, battle, empty))
        assertNotNull(BindingRules.problem(NpcBinding(searchMode = SearchMode.FULL), defaults, empty))
        assertNotNull(BindingRules.problem(NpcBinding(), defaults.copy(search = SearchMode.LIGHT), empty))
    }

    @Test
    fun `battle checks drop unsupported paid search after catalog changes`() {
        assertEquals(SearchMode.FULL, BindingRules.safeSearch(SearchMode.FULL, glance))
        assertEquals(SearchMode.OFF, BindingRules.safeSearch(SearchMode.LIGHT, glance))
        assertEquals(SearchMode.OFF, BindingRules.safeSearch(SearchMode.FULL, fixed))
        assertEquals(SearchMode.OFF, BindingRules.safeSearch(SearchMode.FULL, offline))
        assertEquals(SearchMode.OFF, BindingRules.safeSearch(SearchMode.FULL, null))
    }
}
