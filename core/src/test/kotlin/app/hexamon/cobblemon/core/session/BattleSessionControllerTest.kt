package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.config.ResilienceConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.ResolvedSessionSpec
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.protocol.ParsedSlotChoice
import app.hexamon.cobblemon.core.wire.ApiProblem
import app.hexamon.cobblemon.core.wire.CompleteRequestWire
import app.hexamon.cobblemon.core.wire.CompleteResponseWire
import app.hexamon.cobblemon.core.wire.CompletionSessionWire
import app.hexamon.cobblemon.core.wire.DecisionKind
import app.hexamon.cobblemon.core.wire.HexamonErrorCode
import app.hexamon.cobblemon.core.wire.OpenSessionRequestWire
import app.hexamon.cobblemon.core.wire.RateLimitSnapshot
import app.hexamon.cobblemon.core.wire.UsageWire
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BattleSessionControllerTest {
    private val scheduler = Executors.newSingleThreadScheduledExecutor()

    @AfterEach
    fun tearDown() {
        scheduler.shutdownNow()
    }

    private fun testBattle(): BattleDescriptor =
        BattleDescriptor(
            battleId = "b-1",
            generation = 9,
            slotsPerActor = 2,
            actorsPerSide = 1,
            adjustLevel = 50,
            teamSize = 6,
            ruleSet = emptySet(),
            ourSide = Side.P2
        )

    private fun testSpec(): ResolvedSessionSpec =
        ResolvedSessionSpec(
            modelId = "hexamon-base",
            formatId = "gen9vgc2025regi",
            side = Side.P2,
            policy = PolicyMode.Greedy,
            search = SearchMode.OFF,
            targetElo = 0
        )

    @Test
    fun `transparently reopens session and replays history on 404 session_not_found`() {
        val opens = AtomicInteger(0)
        val completedCalls = mutableListOf<CompleteRequestWire>()
        val closedIds = mutableListOf<String>()

        val fakeClient =
            object : StubApiClient() {
                override fun openSession(request: OpenSessionRequestWire): CompletableFuture<CompletionSessionWire> {
                    val n = opens.incrementAndGet()
                    return CompletableFuture.completedFuture(
                        CompletionSessionWire(
                            sessionId = "sess-$n",
                            model = request.model,
                            format = request.format,
                            side = request.side,
                            idleTimeoutSeconds = 600,
                            expiresAt = "",
                            search = request.search,
                            targetElo = request.targetElo,
                            creditsPerDecision = 1
                        )
                    )
                }

                override fun complete(request: CompleteRequestWire): CompletableFuture<CompleteResponseWire> {
                    completedCalls += request
                    if (request.sessionId == "sess-1" && request.sequence == 2) {
                        return CompletableFuture.failedFuture(
                            HexamonApiException(
                                ApiProblem(
                                    httpStatus = 404,
                                    code = HexamonErrorCode.SESSION_NOT_FOUND,
                                    title = "Not Found",
                                    detail = "expired",
                                    correlationId = "corr-1",
                                    retryAfterSeconds = null,
                                    violations = emptyList(),
                                    problems = emptyList()
                                )
                            )
                        )
                    }
                    return CompletableFuture.completedFuture(
                        CompleteResponseWire(
                            id = "c-${completedCalls.size}",
                            sessionId = request.sessionId,
                            sequence = request.sequence,
                            decision = DecisionKind.ACTION,
                            decisionDue = true,
                            choice = "move 1 2, move 2 1",
                            command = "/choose move 1 2, move 2 1",
                            alternatives = emptyList(),
                            valueEstimate = 0.25,
                            modelDigest = "abc123",
                            latencyMs = 15,
                            replayed = false,
                            usage = UsageWire(request.lines.size, 1, 1)
                        )
                    )
                }

                override fun closeSession(sessionId: String): CompletableFuture<Unit> {
                    closedIds += sessionId
                    return CompletableFuture.completedFuture(Unit)
                }
            }

        val metrics = SessionMetrics()
        val cb = CircuitBreaker(failureThreshold = 5, openDuration = Duration.ofSeconds(30))
        val controller =
            BattleSessionController(
                battle = testBattle(),
                spec = testSpec(),
                resilience = ResilienceConfig(turnTimeoutMs = 5_000L, maxRetries = 1),
                client = fakeClient,
                circuitBreaker = cb,
                metrics = metrics,
                scheduler = scheduler
            )

        val chunks =
            mutableListOf(
                "update\n|start\n|turn|1",
                "sideupdate\np2\n|request|{\"active\":[],\"side\":{\"id\":\"p2\",\"name\":\"npc\",\"pokemon\":[]}}"
            )
        val turn1 = controller.requestDecision(chunks, captureEnabled = false).future.get(5, TimeUnit.SECONDS)
        assertTrue(turn1 is TurnOutcome.Decided)

        chunks += "update\n|turn|2"
        chunks += "sideupdate\np2\n|request|{\"active\":[],\"side\":{\"id\":\"p2\",\"name\":\"npc\",\"pokemon\":[]}}"
        val turn2 = controller.requestDecision(chunks, captureEnabled = false).future.get(5, TimeUnit.SECONDS)
        assertTrue(turn2 is TurnOutcome.Decided)
        assertEquals(
            listOf(ParsedSlotChoice.Move(1, 2, null), ParsedSlotChoice.Move(2, 1, null)),
            (turn2 as TurnOutcome.Decided).choices
        )
        assertEquals(2, opens.get())
        assertEquals(1L, metrics.snapshot().totalReplays)
        val replayedReq = completedCalls.last()
        assertEquals("sess-2", replayedReq.sessionId)
        assertEquals(1, replayedReq.sequence)
        assertTrue(replayedReq.lines.contains("|start"))
        assertTrue(replayedReq.lines.contains("|turn|2"))
        assertTrue(replayedReq.lines.last().startsWith("|request|"))

        controller.close().get(5, TimeUnit.SECONDS)
        assertEquals(listOf("sess-2"), closedIds)
        assertEquals(SessionPhase.CLOSED, controller.currentPhase())
        assertEquals(0, metrics.snapshot().activeSessions)
    }

    @Test
    fun `falls back cleanly when turn timeout deadline expires`() {
        val neverCompletingClient =
            object : StubApiClient() {
                override fun openSession(request: OpenSessionRequestWire): CompletableFuture<CompletionSessionWire> =
                    CompletableFuture()
            }
        val metrics = SessionMetrics()
        val cb = CircuitBreaker(failureThreshold = 5, openDuration = Duration.ofSeconds(30))
        val controller =
            BattleSessionController(
                battle = testBattle(),
                spec = testSpec(),
                resilience = ResilienceConfig(turnTimeoutMs = 250L, maxRetries = 0),
                client = neverCompletingClient,
                circuitBreaker = cb,
                metrics = metrics,
                scheduler = scheduler
            )

        val outcome =
            controller
                .requestDecision(listOf("update\n|turn|1"), captureEnabled = false)
                .future
                .get(3, TimeUnit.SECONDS)
        assertTrue(outcome is TurnOutcome.Fallback)
        assertEquals(FallbackReason.TIMEOUT, (outcome as TurnOutcome.Fallback).reason)
        assertEquals(1L, metrics.snapshot().fallbacksByReason[FallbackReason.TIMEOUT])
    }

    @Test
    fun `payload chunker respects 256 line limit`() {
        val lines = (1..600).map { "|turn|$it" }
        val chunks = PayloadChunker.chunk(lines)
        assertEquals(3, chunks.size)
        assertEquals(256, chunks[0].size)
        assertEquals(256, chunks[1].size)
        assertEquals(88, chunks[2].size)
    }

    private open class StubApiClient : HexamonApiClient {
        override fun listModels(): CompletableFuture<List<ModelInfo>> = CompletableFuture.completedFuture(emptyList())

        override fun listFormats(): CompletableFuture<List<FormatInfo>> = CompletableFuture.completedFuture(emptyList())

        override fun openSession(request: OpenSessionRequestWire): CompletableFuture<CompletionSessionWire> =
            throw UnsupportedOperationException()

        override fun complete(request: CompleteRequestWire): CompletableFuture<CompleteResponseWire> =
            throw UnsupportedOperationException()

        override fun closeSession(sessionId: String): CompletableFuture<Unit> = CompletableFuture.completedFuture(Unit)

        override fun lastRateLimit(): RateLimitSnapshot? = null
    }
}
