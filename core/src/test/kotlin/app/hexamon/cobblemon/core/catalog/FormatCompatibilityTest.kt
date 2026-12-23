package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.config.DefaultsConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.wire.HexamonWireCodec
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.time.Instant

class FormatCompatibilityTest {
    private val catalog = fixture()
    private val defaults = DefaultsConfig()
    private val stock = setOf("Obtainable", "+Past", "+Unobtainable")
    private val battle = BattleDescriptor("arena", 9, 2, 1, 50, 4, stock, Side.P2, "cobblemon", 4)
    private val regI = "gen9vgc2025regi"
    private val regJ = "gen9vgc2025regj"
    private val base = "hexamon-base"

    // The game fixture serves every listed format for each of these eight model manifests.
    private fun fixture(): CatalogSnapshot {
        val json = requireNotNull(javaClass.getResourceAsStream("/catalog.json")).bufferedReader().use { it.readText() }
        val root = JsonParser.parseString(json).asJsonObject
        val ids = JsonArray()
        root.getAsJsonArray("formats").forEach { ids.add(it.asJsonObject["id"]) }
        root.getAsJsonArray("models").forEach { it.asJsonObject.add("format_ids", ids) }
        return CatalogSnapshot(
            HexamonWireCodec.decodeModels(root.toString()),
            HexamonWireCodec.decodeFormats(json),
            Instant.ofEpochSecond(1)
        )
    }

    @TestFactory
    fun `every fixture model format and search choice is checked explicitly and through defaults`(): List<DynamicTest> {
        assertEquals(8, catalog.models.distinctBy { it.id }.size)
        assertEquals(15, catalog.formats.distinctBy { it.id }.size)
        return buildList {
            for (model in catalog.models) {
                for (format in catalog.formats) {
                    for (mode in SearchMode.entries) {
                        add(
                            DynamicTest.dynamicTest("${model.id} / ${format.id} / ${mode.key}") {
                                verifyCombination(model.id, format, mode)
                            }
                        )
                    }
                }
            }
        }
    }

    private fun verifyCombination(
        id: String,
        format: FormatInfo,
        mode: SearchMode
    ) {
        // These expectations are independent of the codec's interpretation of status and modes.
        val online = id != "hexamon-max"
        val paid = id == "almanac-3-glance" && mode == SearchMode.FULL
        val accepted = online && (mode == SearchMode.OFF || paid)
        val choice = NpcBinding(id, format.id, mode)
        val inherited = defaults.copy(model = id, format = format.id, search = mode)
        val problem = BindingRules.problem(choice, defaults, catalog)
        assertEquals(accepted, problem == null)
        assertEquals(problem, BindingRules.problem(NpcBinding(), inherited, catalog))
        assertEquals(if (paid) mode else SearchMode.OFF, BindingRules.safeSearch(mode, catalog.findModel(id)))

        val matching = battle.copy(generation = format.generation)
        val expectedId = if (online) format.id else null
        val explicit = FormatResolver.resolveFormat(format.id, "auto", id, matching, catalog)
        assertEquals(expectedId, explicit.formatId)
        assertEquals(if (online) null else FormatRejection.MODEL_UNAVAILABLE, explicit.reason)
        val named = matching.copy(ruleSet = stock + format.id)
        assertEquals(expectedId, FormatResolver.resolveFormatId("auto", "auto", id, named, catalog))
        assertNull(FormatResolver.resolveFormatId(format.id, "auto", id, matching.copy(slotsPerActor = 1), catalog))
        assertNull(FormatResolver.resolveFormatId(format.id, "auto", id, matching.copy(generation = 4), catalog))
        assertNull(FormatResolver.resolveFormatId(format.id, "auto", id, matching.copy(teamSize = 6), catalog))
    }

    private fun resolve(
        actual: BattleDescriptor = battle,
        requested: String? = regI,
        configured: String = "auto",
        snapshot: CatalogSnapshot = catalog
    ): FormatResolution = FormatResolver.resolveFormat(requested, configured, base, actual, snapshot)

    @Test
    fun `auto needs regulation evidence when metadata ties and never uses list order`() {
        assertEquals(FormatRejection.AMBIGUOUS_FORMAT, resolve(requested = "auto").reason)
        val reversed = catalog.copy(formats = catalog.formats.reversed())
        assertEquals(FormatRejection.AMBIGUOUS_FORMAT, resolve(battle, "auto", regI, reversed).reason)
        assertEquals(regI, resolve(requested = null, configured = regI).formatId)
        assertEquals("gen5vgc2013", resolve(battle.copy(generation = 5), "auto").formatId)
        assertEquals(regJ, resolve(battle.copy(formatMod = regJ), "auto").formatId)
        for (rule in listOf("Regulation I", "[Gen 9] VGC 2025 Reg I", "VGC 2025 Regulation I", regI.uppercase())) {
            assertEquals(regI, resolve(battle.copy(ruleSet = stock + rule), "auto").formatId, rule)
        }
    }

    @Test
    fun `fixed formats cannot override incompatible mod generation geometry or regulation`() {
        assertEquals(FormatRejection.GENERATION_MISMATCH, resolve(battle.copy(generation = 8)).reason)
        assertEquals(FormatRejection.RULE_CONFLICT, resolve(battle.copy(formatMod = regJ)).reason)
        assertEquals(FormatRejection.RULE_CONFLICT, resolve(battle.copy(ruleSet = setOf(regI, regJ))).reason)
        assertEquals(FormatRejection.RULE_CONFLICT, resolve(battle.copy(formatMod = "gen9champions")).reason)
        assertEquals(FormatRejection.RULE_CONFLICT, resolve(battle.copy(ruleSet = setOf("Regulation F"))).reason)
        for (size in listOf(0, 1, 3)) {
            assertEquals(FormatRejection.UNSUPPORTED_GEOMETRY, resolve(battle.copy(slotsPerActor = size)).reason)
        }
        assertEquals(FormatRejection.UNSUPPORTED_GEOMETRY, resolve(battle.copy(actorsPerSide = 2)).reason)
        assertEquals(FormatRejection.FORMAT_NOT_ADVERTISED, resolve(requested = "gen9doublesou").reason)
    }

    @Test
    fun `bring limits apply to both participating teams and respect explicit selection at preview`() {
        assertEquals(regI, resolve(battle.copy(teamSize = 2, opponentTeamSize = 2)).formatId)
        for (size in listOf(0, 1, 5, 6, 7)) {
            assertEquals(FormatRejection.TEAM_SIZE_MISMATCH, resolve(battle.copy(teamSize = size)).reason)
            assertEquals(FormatRejection.TEAM_SIZE_MISMATCH, resolve(battle.copy(opponentTeamSize = size)).reason)
        }
        val full = battle.copy(teamSize = 6, opponentTeamSize = 6)
        val pickFour = setOf("Team Preview", "Picked Team Size = 4")
        assertEquals(regI, resolve(full.copy(ruleSet = pickFour)).formatId)
        for (rules in listOf(setOf("Team Preview"), setOf("Picked Team Size = 6"), pickFour + "Picked Team Size = 3")) {
            assertEquals(FormatRejection.TEAM_SIZE_MISMATCH, resolve(full.copy(ruleSet = rules)).reason)
        }
    }

    @Test
    fun `open sheets and series markers are independent and cannot enter a single completion`() {
        for (rule in listOf("Best Of = 3", "Bo3", "${regI}bo3", "$regI@@@!openteamsheets,Best Of = 3")) {
            assertEquals(FormatRejection.UNSUPPORTED_SERIES, resolve(battle.copy(ruleSet = stock + rule)).reason, rule)
        }
        for (rule in listOf("Open Team Sheets", "Force Open Team Sheets", "OTS", "$regI@@@openteamsheets")) {
            assertEquals(FormatRejection.OPEN_TEAM_SHEETS, resolve(battle.copy(ruleSet = stock + rule)).reason, rule)
        }
        val closedGame = battle.copy(ruleSet = stock + setOf("!openteamsheets", "Best Of = 1"))
        repeat(3) { game ->
            assertEquals(regI, resolve(closedGame.copy(battleId = "game-$game")).formatId)
        }
    }

    @Test
    fun `unusable catalog entries never appear in the picker or validate at bind or battle time`() {
        val original = requireNotNull(catalog.findFormat(regI))
        for (entry in listOf(
            original.copy(id = "${regI}bo3"),
            original.copy(id = "$regI@@@forceopenteamsheets,Best Of = 3"),
            original.copy(id = "gen9singles"),
            original.copy(id = "gen9unknown"),
            original.copy(generation = 8),
            original.copy(generation = 0),
            original.copy(bring = 0),
            original.copy(openTeamSheets = true)
        )) {
            val model = requireNotNull(catalog.findModel(base)).copy(formatIds = listOf(entry.id))
            val broken = catalog.copy(models = listOf(model), formats = listOf(entry))
            assertEquals(emptyList<FormatInfo>(), FormatResolver.supportedFormats(model, broken))
            assertNotNull(BindingRules.problem(NpcBinding(), defaults, broken))
            assertNotNull(BindingRules.problem(NpcBinding(base, entry.id), defaults, broken))
            assertNull(resolve(battle, entry.id, snapshot = broken).formatId)
            assertNull(resolve(battle, "auto", snapshot = broken).formatId)
        }
        val missing = catalog.copy(formats = emptyList())
        assertEquals(FormatRejection.INCOMPLETE_FORMAT, resolve(snapshot = missing).reason)
        assertEquals(FormatRejection.NO_CATALOG, resolve(snapshot = CatalogSnapshot.EMPTY).reason)
        assertNotNull(BindingRules.problem(NpcBinding(base, regI), defaults, missing))
    }
}
