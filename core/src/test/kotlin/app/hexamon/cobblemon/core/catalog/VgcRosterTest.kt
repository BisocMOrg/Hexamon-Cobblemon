package app.hexamon.cobblemon.core.catalog

import app.hexamon.cobblemon.core.wire.HexamonWireCodec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

class VgcRosterTest {
    private val pikachu = member("pikachu", "static")
    private val common =
        listOf(pikachu, member("raichu", "static"), member("gyarados", "intimidate"), member("jolteon", "voltabsorb"))
    private val regI = "gen9vgc2025regi"

    private fun member(
        species: String,
        ability: String
    ) = RosterSlot(species, 50, ability, null, listOf("protect"))

    @TestFactory
    fun `each supported regulation checks the four active participants`(): List<DynamicTest> {
        val file = checkNotNull(javaClass.getResourceAsStream("/catalog.json")).bufferedReader().use { it.readText() }
        return HexamonWireCodec.decodeFormats(file).map { format ->
            DynamicTest.dynamicTest(format.id) {
                fun issue(first: RosterSlot) = VgcRoster.problem(format.id, listOf(first) + common.drop(1))

                assertNull(VgcRoster.problem(format.id, common))
                assertEquals(RosterProblem.TEAM_SIZE, VgcRoster.problem(format.id, common.drop(1)))
                assertEquals(RosterProblem.SPECIES, issue(pikachu.copy(species = "unknown")))
                assertEquals(RosterProblem.DUPLICATE_SPECIES, issue(common.last()))
                assertEquals(RosterProblem.LEVEL, issue(pikachu.copy(level = 51)))
                assertEquals(RosterProblem.ABILITY, issue(pikachu.copy(ability = "drizzle")))
                assertEquals(RosterProblem.ITEM, issue(pikachu.copy(item = "unknown")))
                assertEquals(RosterProblem.MOVES, issue(pikachu.copy(moves = listOf("unknown"))))
                assertEquals(RosterProblem.MOVES, issue(pikachu.copy(moves = listOf("earthquake"))))
                assertEquals(RosterProblem.MOVES, issue(pikachu.copy(moves = listOf("protect", "protect"))))
            }
        }
    }

    @Test
    fun `Regulations F G H I and J admit different species and restricted counts`() {
        val rain = member("kyogre", "drizzle")
        val sun = member("groudon", "drought")
        val teams = listOf(rain, sun) + common.takeLast(2)
        assertEquals(RosterProblem.RESTRICTED_LIMIT, VgcRoster.problem("gen9vgc2024regg", teams))
        assertNull(VgcRoster.problem(regI, teams))
        assertEquals(RosterProblem.SPECIES, VgcRoster.problem("gen9vgc2024regf", teams))
        val mythical = listOf(member("mew", "synchronize")) + common.drop(1)
        assertEquals(RosterProblem.SPECIES, VgcRoster.problem(regI, mythical))
        assertNull(VgcRoster.problem("gen9vgc2025regj", mythical))
        val paradox = listOf(member("fluttermane", "protosynthesis")) + common.drop(1)
        assertEquals(RosterProblem.SPECIES, VgcRoster.problem("gen9vgc2024regh", paradox))
        assertNull(VgcRoster.problem("gen9vgc2024regf", paradox))
    }

    @Test
    fun `generation item move and combination restrictions are independent`() {
        val team = common.map { it.copy(item = "leftovers") }
        assertEquals(RosterProblem.DUPLICATE_ITEM, VgcRoster.problem(regI, team))
        val special = listOf(member("oranguru", "symbiosis")) + common.drop(1)
        assertEquals(RosterProblem.BANNED_COMBINATION, VgcRoster.problem("gen7vgc2018", special))
        val low = common.map { it.copy(level = 45) }
        assertNull(VgcRoster.problem("gen5vgc2013", low))
        assertEquals(RosterProblem.LEVEL, VgcRoster.problem(regI, low))
        val future = listOf(member("dragonite", "innerfocus")) + common.drop(1)
        assertEquals(RosterProblem.SPECIES, VgcRoster.problem("gen8vgc2020", future))
        assertNull(VgcRoster.problem("gen8vgc2022", future))
        assertEquals(RosterProblem.UNKNOWN_REGULATION, VgcRoster.problem("gen9vgcunknown", common))
    }
}
