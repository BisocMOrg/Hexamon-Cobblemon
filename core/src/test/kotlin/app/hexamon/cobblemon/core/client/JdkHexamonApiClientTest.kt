package app.hexamon.cobblemon.core.client

import app.hexamon.cobblemon.core.catalog.CatalogCache
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.config.ApiConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.SecretString
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.wire.CompleteRequestWire
import app.hexamon.cobblemon.core.wire.HexamonErrorCode
import app.hexamon.cobblemon.core.wire.OpenSessionRequestWire
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

class JdkHexamonApiClientTest {
    private lateinit var server: HttpServer
    private val ioPool = Executors.newFixedThreadPool(2)

    @BeforeEach
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = ioPool
    }

    @AfterEach
    fun tearDown() {
        server.stop(0)
        ioPool.shutdownNow()
    }

    @ParameterizedTest
    @ValueSource(strings = ["POST", "DELETE"])
    fun `an incomplete response body cannot pin session cleanup after headers arrive`(method: String) {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.createContext("/v1/battle/sessions") { exchange ->
            exchange.use {
                it.requestBody.readAllBytes()
                it.sendResponseHeaders(200, 64)
                it.responseBody.write('{'.code)
                it.responseBody.flush()
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        server.start()
        val config = server.loopbackConfig(ApiConfig(apiKey = SecretString.of("local-only"), requestTimeoutMs = 1_000))
        val client = JdkHexamonApiClient(config, "timeout-test", ioPool)
        try {
            val result =
                if (method == "DELETE") {
                    client.closeSession("fixture")
                } else {
                    client.openSession(OpenSessionRequestWire("base", "gen9doublesou", Side.P2))
                }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            val error = assertThrows(ExecutionException::class.java) { result.get(4, TimeUnit.SECONDS) }
            assertTrue(error.cause is TimeoutException || error.cause is java.net.http.HttpTimeoutException)
        } finally {
            release.countDown()
            client.shutdown()
        }
    }

    @Test
    fun `the client never follows a redirect with the server key`() {
        val followed = AtomicBoolean(false)
        server.createContext("/v1/battle/sessions") { exchange ->
            exchange.use {
                it.requestBody.readAllBytes()
                it.responseHeaders.add("Location", "/another-service")
                it.sendResponseHeaders(307, -1)
            }
        }
        server.createContext("/another-service") { exchange ->
            followed.set(true)
            exchange.use { it.sendResponseHeaders(401, -1) }
        }
        server.start()

        val config = server.loopbackConfig(ApiConfig(apiKey = SecretString.of("local-only")))
        val client = JdkHexamonApiClient(config, "redirect-test", ioPool)
        try {
            val response = client.openSession(OpenSessionRequestWire("base", "gen9doublesou", Side.P2))
            val error = assertThrows(ExecutionException::class.java) { response.get(5, TimeUnit.SECONDS) }
            assertEquals(307, (error.cause as HexamonApiException).problem.httpStatus)
            assertFalse(followed.get())
        } finally {
            client.shutdown()
        }
    }

    private fun registerCatalogRoutes() {
        server.createContext("/v1/models") { ex ->
            val body =
                """
                {
                  "models": [
                    {
                      "id": "hexamon-base",
                      "tier": "MODEL_TIER_BASE",
                      "status": "MODEL_STATUS_AVAILABLE",
                      "display_name": "Hexamon Base",
                      "descriptor": "Medium reasoning",
                      "format_ids": ["gen9vgc2025regi", "gen9doublesou"],
                      "search_modes": ["SEARCH_MODE_OFF", "SEARCH_MODE_LIGHT"]
                    }
                  ]
                }
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        server.createContext("/v1/formats") { ex ->
            val body =
                """
                {
                  "formats": [
                    {"id": "gen9vgc2025regi", "display_name": "VGC 2025 Reg I", "generation": 9, "open_team_sheets": false, "bring": 4},
                    {"id": "gen9doublesou", "display_name": "Gen 9 Doubles OU", "generation": 9, "open_team_sheets": false, "bring": 6}
                  ]
                }
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
    }

    private fun registerSessionRoutes(
        authHeaderCapture: AtomicReference<String>,
        sawGzipCapture: AtomicBoolean
    ) {
        server.createContext("/v1/battle/sessions") { ex ->
            authHeaderCapture.set(ex.requestHeaders.getFirst("Authorization").orEmpty())
            val body =
                if (ex.requestMethod == "POST") {
                    ex.responseHeaders.add("RateLimit-Limit", "60")
                    ex.responseHeaders.add("RateLimit-Remaining", "59")
                    ex.responseHeaders.add("RateLimit-Reset", "30")
                    """
                    {
                      "session_id": "sess-99",
                      "model": "hexamon-base",
                      "format": "gen9doublesou",
                      "side": "SIDE_P2",
                      "idle_timeout_seconds": 600,
                      "search": "SEARCH_MODE_OFF",
                      "credits_per_decision": 1
                    }
                    """.trimIndent()
                } else {
                    "{}"
                }.toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        server.createContext("/v1/battle/completions") { ex ->
            val rawBytes = ex.requestBody.readAllBytes()
            val isGzip =
                ex.requestHeaders
                    .getFirst("Content-Encoding")
                    .orEmpty()
                    .equals("gzip", ignoreCase = true)
            sawGzipCapture.set(isGzip)
            val decoded =
                if (isGzip) {
                    GZIPInputStream(rawBytes.inputStream()).use { String(it.readBytes(), StandardCharsets.UTF_8) }
                } else {
                    String(rawBytes, StandardCharsets.UTF_8)
                }
            assertTrue(decoded.contains(""""session_id":"sess-99""""))
            val body =
                """
                {
                  "id": "cmp-1",
                  "session_id": "sess-99",
                  "sequence": 1,
                  "decision": "DECISION_ACTION",
                  "decision_due": true,
                  "choice": "move 1 2, move 2 1",
                  "command": "/choose move 1 2, move 2 1|1",
                  "value_estimate": 0.42,
                  "latency_ms": 11,
                  "usage": {"lines": 10, "decisions": 1, "credits": 1}
                }
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
    }

    @Test
    fun `round-trips catalog, openSession, gzipped complete, rate-limit headers, and closeSession`() {
        val sawAuthHeader = AtomicReference("")
        val sawGzipComplete = AtomicBoolean(false)
        registerCatalogRoutes()
        registerSessionRoutes(sawAuthHeader, sawGzipComplete)
        server.start()

        val client =
            JdkHexamonApiClient(
                config = server.loopbackConfig(ApiConfig(apiKey = SecretString.of("hxm_live_test_secret"))),
                userAgent = "hexamon-cobblemon-test/0.1",
                ioExecutor = ioPool
            )

        val catalog = CatalogCache(client, Duration.ofMinutes(5)).refreshNow().get(5, TimeUnit.SECONDS)
        assertEquals(1, catalog.models.size)
        assertEquals(2, catalog.formats.size)

        val resolvedFormat =
            FormatResolver.resolveFormatId(
                requestedFormatId = "auto",
                defaultFormatId = "auto",
                modelId = "hexamon-base",
                battle = BattleDescriptor("b", 9, 2, 1, -1, 6, emptySet(), Side.P2),
                catalog = catalog
            )
        assertEquals("gen9doublesou", resolvedFormat)

        val session =
            client
                .openSession(
                    OpenSessionRequestWire("hexamon-base", "gen9doublesou", Side.P2, PolicyMode.Greedy, SearchMode.OFF)
                ).get(5, TimeUnit.SECONDS)
        assertEquals("sess-99", session.sessionId)
        assertEquals("Bearer hxm_live_test_secret", sawAuthHeader.get())
        assertNotNull(client.lastRateLimit())
        assertEquals(59, client.lastRateLimit()?.remaining)

        val largeLines = (1..25).map { "|switch|p2a: p2m1|Incineroar, L50, M|200/200" }
        val completion =
            client
                .complete(
                    CompleteRequestWire("sess-99", 1, largeLines, idempotencyKey = "turn-1")
                ).get(5, TimeUnit.SECONDS)
        assertTrue(sawGzipComplete.get())
        assertEquals("move 1 2, move 2 1", completion.choice)

        client.closeSession("sess-99").get(5, TimeUnit.SECONDS)
    }

    @Test
    fun `decodes RFC 9457 problem response into typed HexamonApiException`() {
        server.createContext("/v1/battle/sessions") { ex ->
            val body =
                """
                {
                  "title": "Rate Limited",
                  "detail": "Too many requests",
                  "code": "rate_limited",
                  "retry_after_seconds": 3,
                  "correlation_id": "req-abc-123"
                }
                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/problem+json")
            ex.sendResponseHeaders(429, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val client =
            JdkHexamonApiClient(
                config = server.loopbackConfig(ApiConfig(apiKey = SecretString.of("hxm_live_test_secret"))),
                userAgent = "hexamon-cobblemon-test/0.1",
                ioExecutor = ioPool
            )

        val thrown =
            assertThrows(ExecutionException::class.java) {
                client
                    .openSession(OpenSessionRequestWire("hexamon-base", "gen9vgc2025regi", Side.P2))
                    .get(5, TimeUnit.SECONDS)
            }
        val apiErr = thrown.cause as HexamonApiException
        assertEquals(429, apiErr.problem.httpStatus)
        assertEquals(HexamonErrorCode.RATE_LIMITED, apiErr.problem.code)
        assertEquals(3L, apiErr.problem.retryAfterSeconds)
        assertEquals("req-abc-123", apiErr.problem.correlationId)
    }
}
