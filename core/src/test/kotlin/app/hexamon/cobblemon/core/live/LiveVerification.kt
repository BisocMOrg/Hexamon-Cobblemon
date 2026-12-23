package app.hexamon.cobblemon.core.live

import app.hexamon.cobblemon.core.catalog.BindingRules
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.client.JdkHexamonApiClient
import app.hexamon.cobblemon.core.config.ApiConfig
import app.hexamon.cobblemon.core.config.DefaultsConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.CatalogSnapshot
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.SecretString
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.protocol.ChoiceParseResult
import app.hexamon.cobblemon.core.protocol.ChoiceParser
import app.hexamon.cobblemon.core.protocol.ParsedSlotChoice
import app.hexamon.cobblemon.core.protocol.ShowdownProtocolNormalizer
import app.hexamon.cobblemon.core.wire.CompleteRequestWire
import app.hexamon.cobblemon.core.wire.DecisionKind
import app.hexamon.cobblemon.core.wire.OpenSessionRequestWire
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** These checks spend real credits on synthetic battles. They always use the public Hexamon endpoint. */
object LiveVerification {
    private val logger = LoggerFactory.getLogger(LiveVerification::class.java)
    private const val PRIMARY = "hexamon-base"
    private const val FORMAT = "gen9vgc2025regi"

    @JvmStatic
    fun main(args: Array<String>) {
        val secret = SecretString.of(System.getenv("HEXAMON_API_KEY"))
        require(secret.isNotEmpty()) { "Missing HEXAMON_API_KEY" }
        val pool = Executors.newFixedThreadPool(3)
        try {
            val config = ApiConfig(origin = "https://hexamon.app", apiKey = secret, requestTimeoutMs = 30_000)
            val client = JdkHexamonApiClient(config, "hexamon-cobblemon/release-check", pool)
            val catalog = CatalogSnapshot(client.listModels().await(), client.listFormats().await(), Instant.now())
            val checks = plan(catalog, args.single())
            check(checks.isNotEmpty()) { "No eligible model and format pairs" }
            val cost = checks.sumOf { it.searchCredits() }
            check(cost <= 250L) { "Catalog exceeds 250 credits. Review the live test budget first." }
            logger.info("Planned {} live decisions for {} credits", checks.size, cost)
            var credits = 0
            for (test in checks) {
                val quota = client.lastRateLimit()
                if (quota?.remaining != null && quota.remaining < 4) {
                    TimeUnit.SECONDS.sleep((quota.resetSeconds ?: 60).coerceIn(1, 90) + 1)
                }
                logger.info("Testing {} / {} / {}", test.model, test.format.id, test.search.key)
                credits += test.run(client, catalog)
            }
            logger.info("Verified {} hosted decisions using {} credits", checks.size, credits)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun plan(
        catalog: CatalogSnapshot,
        mode: String
    ): List<Case> {
        val base = checkNotNull(catalog.findModel(PRIMARY)) { "Missing $PRIMARY" }
        check(base.isAvailable) { "$PRIMARY is offline" }
        val formats = FormatResolver.supportedFormats(base, catalog)
        check(formats.size == base.formatIds.distinct().size) { "Unsupported or missing live format metadata" }
        return when (mode) {
            "smoke" -> listOf(Case(PRIMARY, formats.single { it.id == FORMAT }, SearchMode.OFF))
            "formats" -> formats.map { Case(PRIMARY, it, SearchMode.OFF) }
            "matrix" ->
                catalog.availableModels().flatMap { model ->
                    val advertised = FormatResolver.supportedFormats(model, catalog)
                    check(advertised.isNotEmpty() && advertised.size == model.formatIds.distinct().size)
                    advertised.flatMap { format -> model.searchModes.distinct().map { Case(model.id, format, it) } }
                }
            else -> error("Unknown live suite")
        }
    }

    private data class Case(
        val model: String,
        val format: FormatInfo,
        val search: SearchMode
    ) {
        fun searchCredits() =
            when (search) {
                SearchMode.OFF -> 1L
                SearchMode.LIGHT -> 3L
                SearchMode.FULL -> 8L
            }

        fun run(
            client: JdkHexamonApiClient,
            catalog: CatalogSnapshot
        ): Int {
            val descriptor = BattleDescriptor("synthetic", format.generation, 2, 1, 50, 4, emptySet(), Side.P2)
            val binding = NpcBinding(model, format.id, search)
            check(BindingRules.problem(binding, DefaultsConfig(), catalog) == null)
            check(FormatResolver.resolveFormatId(format.id, "auto", model, descriptor, catalog) == format.id)
            val request = OpenSessionRequestWire(model, format.id, Side.P2, search = search)
            val session = client.openSession(request).await()
            try {
                check(session.model == model && session.format == format.id && session.side == Side.P2)
                check(session.search == search && session.targetElo == 0)
                check(session.creditsPerDecision.toLong() == searchCredits()) { "Unexpected decision price" }
                val lines = ShowdownProtocolNormalizer(descriptor).normalizeChunks(doublesTurn(format))
                val call = CompleteRequestWire(session.sessionId, 1, lines, idempotencyKey = "release-turn-1")
                val decision = client.complete(call).await()
                check(decision.sessionId == session.sessionId && decision.sequence == 1)
                check(decision.decisionDue && decision.decision == DecisionKind.ACTION) { "No playable decision" }
                val result = ChoiceParser.parse(decision.choice.ifBlank { decision.command })
                check(result is ChoiceParseResult.Success && result.choices.size == 2) { "Invalid doubles response" }
                val choices = result.choices
                val switches = choices.filterIsInstance<ParsedSlotChoice.Switch>().map { it.partySlot1Based }
                check(switches.distinct().size == switches.size && switches.all { it in 3..4 })
                check(choices.all { it is ParsedSlotChoice.Switch || it == ParsedSlotChoice.Move(1) }) {
                    "Expected Protect or a legal switch"
                }
                check(decision.usage.decisions == 1 && decision.usage.credits == session.creditsPerDecision)
                return decision.usage.credits
            } finally {
                client.closeSession(session.sessionId).await()
            }
        }
    }

    private fun <T> CompletableFuture<T>.await(): T =
        try {
            get(40, TimeUnit.SECONDS)
        } catch (ex: ExecutionException) {
            val problem = (ex.cause as? HexamonApiException)?.problem
            val status = problem?.let { "${it.httpStatus} ${it.code}" } ?: ex.cause?.javaClass?.simpleName
            error("Hosted request failed: $status")
        }

    private fun doublesTurn(format: FormatInfo): List<String> {
        val move = """{"move":"Protect","id":"protect","pp":16,"maxpp":16,"target":"self","disabled":false}"""
        val active = """{"moves":[$move]}"""
        val abilities = listOf("static", "static", "intimidate", "voltabsorb")
        val team =
            listOf("Pikachu", "Raichu", "Gyarados", "Jolteon")
                .mapIndexed { i, species ->
                    """{"ident":"p2: $species","details":"$species, L50, M",""" +
                        """"condition":"150/150","active":${i < 2},""" +
                        """"stats":{"atk":100,"def":100,"spa":100,"spd":100,"spe":100},"moves":["protect"],""" +
                        """"baseAbility":"${abilities[i]}","item":"","pokeball":"pokeball"}"""
                }.joinToString(",")
        return listOf(
            """
            update
            |player|p1|Guest||
            |player|p2|Trainer||
            |teamsize|p1|4
            |teamsize|p2|4
            |gametype|doubles
            |gen|${format.generation}
            |tier|${format.displayName}
            |start
            |switch|p1a: Gengar|Gengar, L50, M|100/100
            |switch|p2a: Pikachu|Pikachu, L50, M|150/150
            |switch|p1b: Charizard|Charizard, L50, M|100/100
            |switch|p2b: Raichu|Raichu, L50, M|150/150
            |turn|1
            """.trimIndent(),
            "sideupdate\np2\n" +
                """|request|{"active":[$active,$active],""" +
                """"side":{"name":"Trainer","id":"p2","pokemon":[$team]},"rqid":1}"""
        )
    }
}
