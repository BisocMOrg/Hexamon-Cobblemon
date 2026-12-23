package app.hexamon.cobblemon.core.protocol

import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.Side
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShowdownProtocolNormalizerTest {
    private val playerUuid = "11111111-1111-4111-8111-111111111111"
    private val npcUuid = "22222222-2222-4222-8222-222222222222"
    private val p1Mon1 = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1"
    private val p1Mon2 = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa2"
    private val p2Mon1 = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb1"
    private val p2Mon2 = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2"

    private fun doublesDescriptor(side: Side = Side.P2): BattleDescriptor =
        BattleDescriptor(
            battleId = "battle-42",
            generation = 9,
            slotsPerActor = 2,
            actorsPerSide = 1,
            adjustLevel = -1,
            teamSize = 6,
            ruleSet = setOf("Obtainable", "Past", "Bag Clause"),
            ourSide = side
        )

    private fun sampleCobblemonChunks(): List<String> =
        listOf(
            """
            update
            |player|p1|$playerUuid|
            |player|p2|$npcUuid|
            |gametype|doubles
            |gen|9
            |tier|
            |rule|Obtainable
            |rule|Bag Clause
            |rule|Wild Alpha
            |start
            |split|p1
            |switch|p1a: $p1Mon1|Flutter Mane, $p1Mon1, L50|131/131
            |switch|p1a: $p1Mon1|Flutter Mane, $p1Mon1, L50|100/100
            |split|p2
            |switch|p2a: $p2Mon1|Incineroar, $p2Mon1, L50, M|202/202
            |switch|p2a: $p2Mon1|Incineroar, $p2Mon1, L50, M|100/100
            |bagitem|p1a: $p1Mon1|potion
            |capture|p1a: $p1Mon1
            |-anim|p1a: $p1Mon1|Moonblast|p2a: $p2Mon1
            |split|p1
            |-damage|p1a: $p1Mon1|92/131
            |-damage|p1a: $p1Mon1|70/100
            |split|p2
            |-damage|p2a: $p2Mon1|154/202
            |-damage|p2a: $p2Mon1|76/100
            |-sidestart|p1: $playerUuid|move: Tailwind
            |turn|1
            """.trimIndent(),
            """
            sideupdate
            p1
            |request|{"active":[{"moves":[{"move":"Moonblast","id":"moonblast"}]}],"side":{"name":"$playerUuid","id":"p1","pokemon":[{"ident":"p1: $p1Mon1","details":"Flutter Mane, $p1Mon1, L50","condition":"92/131"}]}}
            """.trimIndent(),
            """
            sideupdate
            p2
            |request|{"teamPreview":true,"side":{"name":"$npcUuid","id":"p2","pokemon":[]}}
            """.trimIndent(),
            """
            sideupdate
            p2
            |request|{"active":[{"moves":[{"move":"Fake Out","id":"fakeout","pp":16,"maxpp":16,"target":"normal"}]}],"side":{"name":"$npcUuid","id":"p2","pokemon":[{"ident":"p2: $p2Mon1","details":"Incineroar, $p2Mon1, L50, M","condition":"154/202","active":true,"moves":["fakeout"],"baseTypes":["Fire","Dark"],"types":["Fire","Dark"]}]}}
            """.trimIndent()
        )

    @Test
    fun `enforces strict hidden info isolation on split lines and drops opponent sideupdate`() {
        val normalizer = ShowdownProtocolNormalizer(doublesDescriptor(Side.P2))
        val lines = normalizer.normalizeChunks(sampleCobblemonChunks())
        val joined = lines.joinToString("\n")

        assertFalse(joined.contains(playerUuid))
        assertFalse(joined.contains(npcUuid))
        assertFalse(joined.contains(p1Mon1))
        assertFalse(joined.contains(p2Mon1))
        assertFalse(joined.contains("|split|"))
        assertFalse(joined.contains("|bagitem|"))
        assertFalse(joined.contains("|capture|"))
        assertFalse(joined.contains("Bag Clause"))
        assertFalse(joined.contains("Wild Alpha"))
        assertFalse(joined.contains("teamPreview"))
        assertFalse(joined.contains("131/131"))
        assertFalse(joined.contains("92/131"))

        assertTrue(lines.contains("|-damage|p1a: p1m1|70/100"))
        assertTrue(lines.contains("|switch|p2a: p2m1|Incineroar, L50, M|202/202"))
        assertTrue(lines.contains("|-damage|p2a: p2m1|154/202"))
        assertTrue(lines.contains("|-anim|p1a: p1m1|Moonblast|p2a: p2m1"))
        assertTrue(lines.contains("|-sidestart|p1: Player1|move: Tailwind"))

        val startIdx = lines.indexOf("|start")
        assertTrue(startIdx > 0)
        assertTrue(lines.subList(0, startIdx).contains("|rule|!Adjust Level"))
        assertTrue(lines.subList(0, startIdx).contains("|rule|!Species Clause"))

        val lastLine = lines.last()
        assertTrue(lastLine.startsWith("|request|"))
        assertTrue(lastLine.contains(""""name":"Trainer2""""))
        assertTrue(lastLine.contains(""""ident":"p2: p2m1""""))
        assertTrue(lastLine.contains(""""details":"Incineroar, L50, M""""))
        assertFalse(lastLine.contains("baseTypes"))
    }

    @Test
    fun `chat diagnostics and unrecognized winner names stay out of battle requests`() {
        val normalizer = ShowdownProtocolNormalizer(doublesDescriptor())
        val clean =
            normalizer.normalizeChunks(
                listOf(
                    "update\n|player|p1|$playerUuid|\n|c:|1|$playerUuid|private text\n|message|$playerUuid",
                    "sideupdate\np2\n|error|$npcUuid",
                    "|win|unrecognized\n|win|$playerUuid"
                )
            )
        assertEquals(listOf("|player|p1|Player1||", "|win|Player1"), clean)
    }

    @Test
    fun `bare split messages use the seat view across chunks and calls`() {
        val normalizer = ShowdownProtocolNormalizer(doublesDescriptor())
        val privateHp = "|-damage|p1a: $p1Mon1|92/131"
        val publicHp = "|-damage|p1a: $p1Mon1|70/100"
        assertTrue(normalizer.normalizeChunks(listOf("|split|p1\r\n", privateHp)).isEmpty())
        val own = "|split|p2\n|-heal|p2a: $p2Mon1|123/154\n|-heal|p2a: $p2Mon1|80/100"
        val clean = normalizer.normalizeChunks(listOf(publicHp, own, "|turn|2"))
        assertEquals(listOf("|-damage|p1a: p1m1|70/100", "|-heal|p2a: p2m1|123/154", "|turn|2"), clean)
        val other = ShowdownProtocolNormalizer(doublesDescriptor(Side.P1))
        assertEquals(
            listOf("|-damage|p1a: p1m1|92/131"),
            other.normalizeChunks(listOf("|split|p1\n$privateHp\n$publicHp"))
        )
        assertTrue(normalizer.normalizeChunks(listOf("|split|unknown\n$privateHp\n$publicHp")).isEmpty())
    }

    @Test
    fun `diagnostics team exports and unknown extensions cannot leak through a generic update`() {
        val normalizer = ShowdownProtocolNormalizer(doublesDescriptor())
        val suppressed =
            listOf(
                "raw",
                "html",
                "uhtml",
                "uhtmlchange",
                "showteam",
                "chat",
                "c",
                "c:",
                "pm",
                "error",
                "debug",
                "warning",
                "request",
                "split",
                "custom-extension"
            )
        for (verb in suppressed) {
            assertNull(normalizer.normalizeUpdateLine("|$verb|private text"), verb)
        }
        val clean =
            normalizer.normalizeChunks(
                listOf(
                    "update\n|-weather|RainDance|[from] ability: Drizzle|[of] p2a: $p2Mon1",
                    "|move|p2a: $p2Mon1|Splash|p2a: $p2Mon1|[extra] $playerUuid",
                    "|-terastallize|p2a: $p2Mon1|Fire",
                    "|-fieldstart|move: Trick Room"
                )
            )
        assertEquals(4, clean.size)
        assertTrue(clean.first().endsWith("[of] p2a: p2m1"))
        assertTrue(clean[1].startsWith("|move|p2a: p2m1|Splash|p2a: p2m1"))
        assertFalse(clean.joinToString().contains(playerUuid))
        assertEquals("|-terastallize|p2a: p2m1|Fire", clean[2])
        assertEquals("|-fieldstart|move: Trick Room", clean[3])
    }

    @Test
    fun `rejects mismatched request seats and malformed private payloads in every envelope`() {
        val normalizer = ShowdownProtocolNormalizer(doublesDescriptor())
        val privateRequests =
            listOf(
                """{"side":{"id":"p1","name":"Opponent","pokemon":[]}}""",
                """{"side":{"id":"p2","pokemon":[{"ident":"p1: Opponent"}]}}""",
                """{"side":{"id":"p2","pokemon":[null]}}""",
                """{"side":{"id":"p2","pokemon":[{"ident":"unscoped"}]}}""",
                """{"side":{"id":"p2","pokemon":{}}}""",
                """{"side":false}""",
                """{"active":[],"side":{"name":"Opponent"}}""",
                """{"active":[{"moves":"private"}],"side":{"id":"p2"}}""",
                """{"active":[]}""",
                """{"side":{"id":"p2"}} trailing""",
                """{"side":"""
            )
        for (envelope in listOf("", "update\n", "sideupdate\np2\n")) {
            val input = privateRequests.map { "$envelope|request|$it" }
            assertTrue(normalizer.normalizeChunks(input).isEmpty())
        }
        val crossed = "sideupdate\np1\n|request|{\"side\":{\"id\":\"p2\"}}"
        assertTrue(normalizer.normalizeChunks(listOf(crossed)).isEmpty())
    }

    @Test
    fun `keeps mechanics while removing private fields and residual UUIDs from the request`() {
        val normalizer = ShowdownProtocolNormalizer(doublesDescriptor())
        val request =
            """|request|{"rqid":9,"private":"secret","active":[{"canTerastallize":"Fire",""" +
                """"moves":[{"move":"Protect","id":"protect","pp":8,"secret":"secret"}]}],""" +
                """"side":{"id":"p2","name":"Guide","pokemon":[{"ident":"p2: $p2Mon1",""" +
                """"details":"Pikachu, $p2Mon1, L50","item":"$npcUuid","nickname":"secret","stats":{"spe":99}}]}}"""
        val clean = requireNotNull(normalizer.normalizeRequestLine(request))
        for (privateText in listOf("secret", "Guide", p2Mon1, npcUuid)) assertFalse(clean.contains(privateText))
        for (mechanic in listOf("canTerastallize", "protect", "spe", "p2: p2m1", "Pikachu, L50")) {
            assertTrue(clean.contains(mechanic))
        }
        assertEquals(
            """|request|{"wait":true}""",
            normalizer.normalizeRequestLine("""|request|{"wait":true,"secret":"secret"}""")
        )
    }

    @Test
    fun `preserves distinct aliases for duplicate species when Species Clause is off`() {
        val normalizer = ShowdownProtocolNormalizer(doublesDescriptor(Side.P2))
        val lines =
            normalizer.normalizeChunks(
                listOf(
                    """
                    update
                    |switch|p1a: $p1Mon1|Pikachu, $p1Mon1, L50, M|100/100
                    |switch|p1b: $p1Mon2|Pikachu, $p1Mon2, L50, F|100/100
                    |-ability|p2a: $p2Mon1|Intimidate|boost|[of] p1a: $p1Mon1
                    |-ability|p2b: $p2Mon2|Intimidate|boost|[of] p1b: $p1Mon2
                    """.trimIndent()
                )
            )

        assertTrue(lines.contains("|switch|p1a: p1m1|Pikachu, L50, M|100/100"))
        assertTrue(lines.contains("|switch|p1b: p1m2|Pikachu, L50, F|100/100"))
        assertTrue(lines.contains("|-ability|p2a: p2m1|Intimidate|boost|[of] p1a: p1m1"))
        assertTrue(lines.contains("|-ability|p2b: p2m2|Intimidate|boost|[of] p1b: p1m2"))
    }

    @Test
    fun `stripUuidFromDetails leaves standard Showdown details intact`() {
        assertEquals(
            "Urshifu-Rapid-Strike, L50, F, shiny",
            ShowdownProtocolNormalizer.stripUuidFromDetails(
                "Urshifu-Rapid-Strike, 550e8400-e29b-41d4-a716-446655440000, L50, F, shiny"
            )
        )
        assertEquals(
            "Miraidon, L50",
            ShowdownProtocolNormalizer.stripUuidFromDetails("Miraidon, L50")
        )
    }
}
