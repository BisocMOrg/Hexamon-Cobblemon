package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.capture.TranscriptCaptureQueue
import app.hexamon.cobblemon.core.capture.TranscriptSink
import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.client.HexamonApiException
import app.hexamon.cobblemon.core.config.ResilienceConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.ResolvedSessionSpec
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.wire.CompleteRequestWire
import app.hexamon.cobblemon.core.wire.CompleteResponseWire
import app.hexamon.cobblemon.core.wire.CompletionSessionWire
import app.hexamon.cobblemon.core.wire.DecisionKind
import app.hexamon.cobblemon.core.wire.HexamonWireCodec
import app.hexamon.cobblemon.core.wire.UsageWire
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

internal class BattleLifecycleTest {
    private val client = mockk<HexamonApiClient>()
    private val time = TestTimeSource()
    private val metrics = SessionMetrics()
    private val breaker = CircuitBreaker(3, Duration.ofSeconds(30))
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val deletion = CompletableFuture<Unit>()
    private val decision = CompletableFuture<CompleteResponseWire>()
    private val spec = ResolvedSessionSpec("base", "auto", Side.P2, PolicyMode.Greedy, SearchMode.OFF, 0)
    private val opened = CompletionSessionWire("owned", "base", "auto", Side.P2, 600, "", SearchMode.OFF, 0, 1)
    private val turn = listOf("update\n|start\n|turn|1")

    init {
        every { client.openSession(any()) } returns CompletableFuture.completedFuture(opened)
        every { client.complete(any()) } returns decision
        every { client.closeSession(any()) } returns deletion
    }

    private fun controller(capture: TranscriptCaptureQueue? = null) =
        BattleSessionController(
            battle = BattleDescriptor("test", 9, 2, 1, 50, 4, emptySet(), Side.P2),
            spec = spec,
            resilience = ResilienceConfig(turnTimeoutMs = 60_000, maxRetries = 0),
            client = client,
            circuitBreaker = breaker,
            metrics = metrics,
            scheduler = watchdog,
            captureWriter = capture,
            time = time
        )

    private fun response(sequence: Int = 1) =
        CompleteResponseWire(
            id = "test",
            sessionId = opened.sessionId,
            sequence = sequence,
            decision = DecisionKind.ACTION,
            decisionDue = true,
            choice = "move 1 2, move 2 1",
            command = "",
            alternatives = emptyList(),
            valueEstimate = 0.5,
            modelDigest = "",
            latencyMs = 10,
            replayed = false,
            usage = UsageWire(1, 1, 1)
        )

    @AfterEach
    fun stop() {
        deletion.complete(Unit)
        watchdog.shutdownNow()
    }

    @Test
    fun `a stalled capture cannot block synchronous decisions or a turn started by the first callback`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recorded = CopyOnWriteArrayList<Int>()
        val sink =
            TranscriptSink { frame ->
                entered.countDown()
                check(release.await(20, TimeUnit.SECONDS))
                recorded.add(frame.sequence)
            }
        val queue = TranscriptCaptureQueue(sink)
        val session = controller(queue)
        every { client.complete(any()) } answers {
            CompletableFuture.completedFuture(response(firstArg<CompleteRequestWire>().sequence))
        }
        try {
            val outcomes =
                CompletableFuture
                    .supplyAsync {
                        val first = session.requestDecision(turn, true).future
                        first
                            .thenCompose { session.requestDecision(turn + "update\n|turn|2", true).future }
                            .thenApply { listOf(first.join(), it) }
                    }.thenCompose { it }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            outcomes.get(5, TimeUnit.SECONDS).forEach { assertInstanceOf(TurnOutcome.Decided::class.java, it) }
            assertTrue(recorded.isEmpty())
            assertEquals(2L, metrics.snapshot().totalDecisions)
            assertEquals(0L, metrics.snapshot().totalFallbacks)
        } finally {
            release.countDown()
            queue.close()
            session.close()
        }
        assertEquals(listOf(1, 2), recorded)
    }

    @Test
    fun `a reply after the deadline loses even if the watchdog has not executed`() {
        val captured = CopyOnWriteArrayList<Int>()
        val queue = TranscriptCaptureQueue({ captured.add(it.sequence) })
        val session = controller(queue)
        queue.use {
            val dispatch = session.requestDecision(turn, true)
            time += 61.seconds
            decision.complete(response())
            val fallback = assertInstanceOf(TurnOutcome.Fallback::class.java, dispatch.future.join())
            assertEquals(FallbackReason.TIMEOUT, fallback.reason)
            assertEquals(0L, metrics.snapshot().totalDecisions)
        }
        assertTrue(captured.isEmpty())
        session.close()
    }

    @Test
    fun `a foreign reply cannot authorize a decision or change the ID that is cleaned up`() {
        val session = controller()
        val pending = session.requestDecision(turn, false)
        decision.complete(response().copy(sessionId = "foreign"))
        assertInstanceOf(TurnOutcome.Fallback::class.java, pending.future.join())
        assertEquals("owned", session.currentSessionId())
        session.close()
        verify(exactly = 1) { client.closeSession("owned") }
        verify(exactly = 0) { client.closeSession("foreign") }
    }

    @Test
    fun `a stale completion for the same session is rejected before the choice is applied`() {
        val session = controller()
        val pending = session.requestDecision(turn, false)
        decision.complete(response(sequence = 2))
        assertInstanceOf(TurnOutcome.Fallback::class.java, pending.future.join())
        assertEquals(0L, metrics.snapshot().totalDecisions)
        assertEquals(1L, metrics.snapshot().totalFallbacks)
        session.close()
    }

    @Test
    fun `a synchronous mismatch still rechecks the budget after cleanup`() {
        val session = controller()
        val mismatch = HexamonWireCodec.decodeProblem(409, """{"code":"sequence_mismatch"}""", null)
        every { client.complete(any()) } throws HexamonApiException(mismatch)
        val pending = session.requestDecision(turn, false)
        verify(exactly = 1) { client.closeSession("owned") }
        time += 61.seconds
        deletion.complete(Unit)
        val result = assertInstanceOf(TurnOutcome.Fallback::class.java, pending.future.get(5, TimeUnit.SECONDS))
        assertEquals(FallbackReason.TIMEOUT, result.reason)
        assertEquals(0L, metrics.snapshot().totalReplays)
        assertEquals(0, metrics.snapshot().activeSessions)
        verify(exactly = 1) { client.openSession(any()) }
        session.close()
    }

    @Test
    fun `a revoked breaker permit cannot replay after an outstanding delete`() {
        val session = controller()
        val pending = session.requestDecision(turn, false)
        val mismatch = HexamonWireCodec.decodeProblem(409, """{"code":"sequence_mismatch"}""", null)
        decision.completeExceptionally(HexamonApiException(mismatch))
        breaker.tripImmediately()
        deletion.complete(Unit)
        val result = assertInstanceOf(TurnOutcome.Fallback::class.java, pending.future.get(5, TimeUnit.SECONDS))
        assertEquals(FallbackReason.CIRCUIT_OPEN, result.reason)
        assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        assertEquals(0L, metrics.snapshot().totalReplays)
        verify(exactly = 1) { client.openSession(any()) }
        session.close()
    }

    @Test
    fun `fallback diagnostics contain a stable code without upstream messages or IDs`() {
        val session = controller()
        val pending = session.requestDecision(turn, false)
        val body = """{"code":"quota_exhausted","detail":"sensitive","correlation_id":"private"}"""
        decision.completeExceptionally(HexamonApiException(HexamonWireCodec.decodeProblem(429, body, null)))
        val result = assertInstanceOf(TurnOutcome.Fallback::class.java, pending.future.join())
        assertEquals("HTTP 429 / quota_exhausted", result.detail)
        assertTrue(result.permanentForBattle)
        session.close()
    }

    @Test
    fun `closing during retirement prevents replay and cancellation cannot discard the cleanup`() {
        val session = controller()
        val pending = session.requestDecision(turn, false)
        val mismatch = HexamonWireCodec.decodeProblem(409, """{"code":"sequence_mismatch"}""", null)
        decision.completeExceptionally(HexamonApiException(mismatch))
        assertNull(session.currentSessionId())
        assertEquals(0, metrics.snapshot().activeSessions)
        assertTrue(session.close().cancel(false))
        val drain = session.closeAndDrain()
        assertFalse(drain.isDone)
        assertTrue(pending.future.isCancelled)
        deletion.complete(Unit)
        drain.get(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.CLOSED, session.currentPhase())
        assertEquals(0L, metrics.snapshot().totalReplays)
        verify(exactly = 1) { client.openSession(any()) }
        verify(exactly = 1) { client.closeSession("owned") }
    }

    @Test
    fun `a superseding turn waits for the same deletion and submits only its newest prompt`() {
        val session = controller()
        val original = mutableListOf<CompleteRequestWire>()
        every { client.complete(capture(original)) } returns decision
        val first = session.requestDecision(turn + prompt(1), false)
        val mismatch = HexamonWireCodec.decodeProblem(409, """{"code":"sequence_mismatch"}""", null)
        decision.completeExceptionally(HexamonApiException(mismatch))
        val sent = mutableListOf<CompleteRequestWire>()
        every { client.openSession(any()) } returns CompletableFuture.completedFuture(opened.copy(sessionId = "next"))
        every { client.complete(capture(sent)) } returns
            CompletableFuture.completedFuture(
                response().copy(sessionId = "next")
            )
        val next = session.requestDecision(turn + prompt(1) + "update\n|turn|2" + prompt(2), false)
        assertTrue(first.future.isCancelled)
        assertTrue(sent.isEmpty())
        assertFalse(next.future.isDone)
        deletion.complete(Unit)
        assertInstanceOf(TurnOutcome.Decided::class.java, next.future.get(5, TimeUnit.SECONDS))
        val request = sent.single()
        assertEquals("next", request.sessionId)
        assertEquals(1, request.sequence)
        assertTrue(request.lines.single { it.startsWith("|request|") }.contains("\"rqid\":2"))
        assertEquals(original.single().lines.dropLast(1) + "|turn|2", request.lines.dropLast(1))
        assertEquals(1L, metrics.snapshot().totalDecisions)
        assertEquals(0L, metrics.snapshot().totalReplays)
        session.closeAndDrain().get(5, TimeUnit.SECONDS)
        verify(exactly = 1) { client.closeSession("owned") }
        verify(exactly = 1) { client.closeSession("next") }
    }

    private fun prompt(index: Int) =
        "sideupdate\np2\n|request|{\"rqid\":$index,\"side\":{\"id\":\"p2\",\"pokemon\":[]}}"

    @Test
    fun `server drain includes the deletion of an opening that outlives its battle`() {
        val opening = CompletableFuture<CompletionSessionWire>()
        every { client.openSession(any()) } returns opening
        val session = controller()
        session.eagerOpen()
        val drain = session.closeAndDrain()
        assertFalse(drain.isDone)
        opening.complete(opened)
        assertFalse(drain.isDone)
        deletion.complete(Unit)
        drain.get(5, TimeUnit.SECONDS)
        verify(exactly = 1) { client.closeSession("owned") }
        verify(exactly = 0) { client.complete(any()) }
        assertEquals(0, metrics.snapshot().activeSessions)
        assertNull(session.currentSessionId())
    }
}
