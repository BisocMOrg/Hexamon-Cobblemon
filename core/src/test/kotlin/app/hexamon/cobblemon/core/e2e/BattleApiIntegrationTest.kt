package app.hexamon.cobblemon.core.e2e

import app.hexamon.cobblemon.core.capture.TranscriptCaptureQueue
import app.hexamon.cobblemon.core.capture.TranscriptCaptureWriter
import app.hexamon.cobblemon.core.catalog.BindingRules
import app.hexamon.cobblemon.core.catalog.CatalogCache
import app.hexamon.cobblemon.core.catalog.FormatResolver
import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.config.ResilienceConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.ResolvedSessionSpec
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.SecretString
import app.hexamon.cobblemon.core.domain.Side
import app.hexamon.cobblemon.core.e2e.LoopbackBattleApi.Response
import app.hexamon.cobblemon.core.e2e.LoopbackBattleApi.SessionTrace
import app.hexamon.cobblemon.core.protocol.ParsedSlotChoice
import app.hexamon.cobblemon.core.session.BattleSessionController
import app.hexamon.cobblemon.core.session.BreakerClock
import app.hexamon.cobblemon.core.session.CircuitBreaker
import app.hexamon.cobblemon.core.session.CircuitBreakerState
import app.hexamon.cobblemon.core.session.FallbackReason
import app.hexamon.cobblemon.core.session.SessionMetrics
import app.hexamon.cobblemon.core.session.SessionPhase
import app.hexamon.cobblemon.core.session.TurnOutcome
import com.google.gson.JsonParser
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class BattleApiIntegrationTest {
    @TempDir
    lateinit var captures: Path

    private val api = LoopbackBattleApi()
    private val client = api.client()
    private val capture by lazy { TranscriptCaptureQueue(TranscriptCaptureWriter(captures, 2)) }
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val metrics = SessionMetrics()
    private val breakerClock = BreakerClock()
    private val breaker = CircuitBreaker(1, Duration.ofMinutes(1), breakerClock)
    private val controllers = mutableListOf<BattleSessionController>()
    private val battle = BattleDescriptor("doubles", 9, 2, 1, 50, 6, emptySet(), Side.P2)
    private val catalog by lazy {
        CatalogCache(client, Duration.ofMinutes(5)).refreshNow().get(10, TimeUnit.SECONDS)
    }

    @AfterEach
    fun stop() {
        try {
            controllers.forEach { it.close().get(10, TimeUnit.SECONDS) }
        } finally {
            capture.close()
            scheduler.shutdownNow()
            api.close()
        }
    }

    private fun controller(
        timeoutMs: Long = 10_000,
        retries: Int = 2,
        http: HexamonApiClient = client,
        battleId: String = battle.battleId
    ): BattleSessionController {
        val model = FormatResolver.resolveModelId(null, "", catalog)
        val format = requireNotNull(FormatResolver.resolveFormatId(null, "auto", model, battle, catalog))
        val mode = BindingRules.safeSearch(SearchMode.FULL, catalog.findModel(model))
        return BattleSessionController(
            battle = battle.copy(battleId = battleId),
            spec = ResolvedSessionSpec(model, format, battle.ourSide, PolicyMode.Greedy, mode, 0),
            resilience = ResilienceConfig(turnTimeoutMs = timeoutMs, maxRetries = retries),
            client = http,
            circuitBreaker = breaker,
            metrics = metrics,
            scheduler = scheduler,
            captureWriter = capture
        ).also { controllers.add(it) }
    }

    private fun BattleSessionController.turn(
        history: List<String> = firstTurn(),
        capture: Boolean = false
    ): TurnOutcome = requestDecision(history, capture).future.get(15, TimeUnit.SECONDS)

    @Test
    fun `selects an available doubles model and sends only seat-visible data over compressed HTTP`() {
        val session = controller()
        session.eagerOpen()
        val result = assertInstanceOf(TurnOutcome.Decided::class.java, session.turn(capture = true))
        assertEquals(listOf(ParsedSlotChoice.Move(1, 2), ParsedSlotChoice.Move(2, 1)), result.choices)
        assertEquals(12, result.serverLatencyMs)
        assertEquals(0.375, result.valueEstimate)
        assertEquals(46, client.lastRateLimit()?.remaining)
        val open = api.sessions.single()
        assertEquals("focus", open["model"].asString)
        assertEquals("gen9doublesou", open["format"].asString)
        assertEquals("SIDE_P2", open["side"].asString)
        assertEquals("SEARCH_MODE_FULL", open["search"].asString)
        assertTrue(open.getAsJsonObject("policy").has("greedy"))
        assertFalse(open.has("target_elo"))

        val call = api.completions.single()
        assertTrue(call.compressed)
        assertEquals(1, call.sequence)
        assertEquals("session-1", call.session)
        assertTrue("|player|p1|Player1||" in call.lines)
        assertTrue("|-damage|p1a: p1m1|70/100" in call.lines)
        assertTrue("|-damage|p2a: p2m1|154/202" in call.lines)
        val request = JsonParser.parseString(call.lines.last().removePrefix("|request|")).asJsonObject
        val side = request.getAsJsonObject("side")
        assertEquals("Trainer2", side["name"].asString)
        val member = side.getAsJsonArray("pokemon").first().asJsonObject
        assertEquals("p2: p2m1", member["ident"].asString)
        assertEquals("Incineroar, L50, M", member["details"].asString)
        assertFalse(member.has("baseTypes"))

        assertInstanceOf(TurnOutcome.Decided::class.java, session.turn(firstTurn() + nextTurn(2)))
        val delta = api.completions.last()
        assertEquals(2, delta.sequence)
        assertEquals("|turn|2", delta.lines.first())
        assertEquals(2, delta.lines.size)
        assertTrue(delta.lines.last().startsWith("|request|"))
        assertEquals(2L, metrics.snapshot().totalDecisions)
        capture.close()
        val record = Files.readAllLines(captures.resolve("doubles-p2.jsonl")).single()
        val captured = JsonParser.parseString(record).asJsonObject
        assertEquals(call.lines, captured.getAsJsonArray("lines").map { it.asString })
        assertEquals(result.rawChoice, captured["choice"].asString)
        assertEquals(1, captured["sequence"].asInt)
        val actual = listOf(open, call.body, delta.body, record).joinToString("\n")
        val privateFields =
            listOf(OPPONENT, TRAINER, "GuestOne", "GuideTwo", "92/131", "hidden", LoopbackBattleApi.TEST_KEY)
        for (secret in privateFields) {
            assertFalse(actual.contains(secret), "Private field leaked into a request or capture")
        }
        assertEquals(1, metrics.snapshot().activeSessions)
        session.close().get(10, TimeUnit.SECONDS)
        session.close().get(10, TimeUnit.SECONDS)
        assertEquals(listOf("session-1"), api.deleted)
        assertEquals(SessionPhase.CLOSED, session.currentPhase())
        assertEquals(0, metrics.snapshot().activeSessions)
    }

    @Test
    fun `splits long history into ordered calls with a decision only on the final request`() {
        val history = (1..260).map { "|turn|$it" }
        val chunks = listOf("update\n" + history.joinToString("\n"), request(260))
        api.replies.add { it.decision("", due = false) }
        assertInstanceOf(TurnOutcome.Decided::class.java, controller().turn(chunks))
        val calls = api.completions
        assertEquals(listOf(1, 2), calls.map { it.sequence })
        assertEquals(listOf(256, 5), calls.map { it.lines.size })
        val combined = calls.flatMap { it.lines }
        assertEquals(history, combined.dropLast(1))
        assertTrue(combined.last().startsWith("|request|"))
        assertEquals(2, calls.map { it.body["idempotency_key"].asString }.distinct().size)
        assertEquals(1L, metrics.snapshot().totalDecisions)
    }

    @Test
    fun `429 and 503 backoffs retry the same body and idempotency key without double counting`() {
        api.replies.add { Response("""{"code":"rate_limited"}""", 429, retryAfter = 1) }
        api.replies.add { Response("""{"code":"unavailable","retry_after_seconds":1}""", 503) }
        assertInstanceOf(TurnOutcome.Decided::class.java, controller().turn())
        val attempts = api.completions
        assertEquals(3, attempts.size)
        assertTrue(
            attempts
                .first()
                .body["idempotency_key"]
                .asString
                .isNotBlank()
        )
        assertEquals(1, attempts.map { it.body }.distinct().size)
        for ((before, after) in attempts.zipWithNext()) {
            assertTrue(after.receivedAt - before.receivedAt >= TimeUnit.SECONDS.toNanos(1))
        }
        assertEquals(1L, metrics.snapshot().totalDecisions)
        assertEquals(0L, metrics.snapshot().totalFallbacks)
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
    }

    @ParameterizedTest
    @CsvSource("404, session_not_found", "409, sequence_mismatch")
    fun `reopens and replays prior turns with only the latest request`(
        status: Int,
        code: String
    ) {
        val trace = SessionTrace(client)
        val session = controller(http = trace)
        assertInstanceOf(TurnOutcome.Decided::class.java, session.turn())
        if (status == 409) {
            // A live seat still occupies the only available slot until the old session is retired.
            api.openReplies.add {
                if ("deleted session-1" in trace.events) {
                    Response("""{"session_id":"session-2","side":"SIDE_P2"}""")
                } else {
                    Response("""{"code":"concurrency_limit"}""", 429)
                }
            }
        }
        api.replies.add { Response("""{"code":"$code"}""", status) }
        assertInstanceOf(TurnOutcome.Decided::class.java, session.turn(firstTurn() + nextTurn(2)))
        val calls = api.completions
        assertEquals(listOf("session-1", "session-1", "session-2"), calls.map { it.session })
        assertEquals(listOf(1, 2, 1), calls.map { it.sequence })
        assertEquals(calls.first().lines.dropLast(1) + calls[1].lines, calls.last().lines)
        assertEquals(1, calls.last().lines.count { it.startsWith("|request|") })
        assertEquals(1L, metrics.snapshot().totalReplays)
        assertEquals(1, metrics.snapshot().activeSessions)
        val retirement = if (status == 409) listOf("delete session-1", "deleted session-1") else emptyList()
        assertEquals(listOf("open") + retirement + "open", trace.events)
        session.close().get(10, TimeUnit.SECONDS)
        val expectedDeletes = if (status == 409) listOf("session-1", "session-2") else listOf("session-2")
        assertEquals(expectedDeletes, api.deleted)
        assertEquals(0, metrics.snapshot().activeSessions)
    }

    @Test
    fun `a failed delete still allows one replacement when there is time left`() {
        val trace = SessionTrace(client)
        api.replies.add { Response("""{"code":"sequence_mismatch"}""", 409) }
        api.deleteReplies.add { Response("""{"code":"unavailable"}""", 503) }
        val session = controller(http = trace)
        assertInstanceOf(TurnOutcome.Decided::class.java, session.turn())
        assertEquals(listOf("open", "delete session-1", "failed session-1", "open"), trace.events)
        assertEquals(listOf("session-1", "session-2"), api.completions.map { it.session })
        assertEquals(api.completions.first().lines, api.completions.last().lines)
        assertEquals(1L, metrics.snapshot().totalReplays)
        assertEquals(0L, metrics.snapshot().totalFallbacks)
        session.close().get(5, TimeUnit.SECONDS)
        assertEquals(listOf("session-1", "session-2"), api.deleted)
        assertEquals(0, metrics.snapshot().activeSessions)
    }

    @Test
    fun `a sequence mismatch on the replacement cannot start a second replay for the same turn`() {
        repeat(2) { api.replies.add { Response("""{"code":"sequence_mismatch"}""", 409) } }
        val session = controller()
        val outcome = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn())
        assertEquals(FallbackReason.HTTP_ERROR, outcome.reason)
        assertEquals(listOf("session-1", "session-2"), api.completions.map { it.session })
        assertEquals(2, api.sessions.size)
        assertEquals(1L, metrics.snapshot().totalReplays)
        session.close().get(5, TimeUnit.SECONDS)
        assertEquals(listOf("session-1", "session-2"), api.deleted)
        assertEquals(0, metrics.snapshot().activeSessions)
    }

    @Test
    fun `a slow sequence mismatch delete consumes the turn budget and cannot reopen after timeout`() {
        val trace = SessionTrace(client)
        val session = controller(timeoutMs = 2_000, http = trace)
        assertInstanceOf(TurnOutcome.Decided::class.java, session.turn())
        val release = CountDownLatch(1)
        api.replies.add { Response("""{"code":"sequence_mismatch"}""", 409) }
        api.deleteReplies.add {
            check(release.await(10, TimeUnit.SECONDS))
            Response("{}", 204)
        }
        try {
            val dispatch = session.requestDecision(firstTurn() + nextTurn(2), captureEnabled = false)
            assertEquals("session-1", api.firstDeletion.get(5, TimeUnit.SECONDS))
            assertFalse(trace.firstDeleteHandled.isDone)
            val outcome = assertInstanceOf(TurnOutcome.Fallback::class.java, dispatch.future.get(5, TimeUnit.SECONDS))
            assertEquals(FallbackReason.TIMEOUT, outcome.reason)
        } finally {
            release.countDown()
        }
        trace.firstDeleteHandled.get(5, TimeUnit.SECONDS)
        assertEquals(listOf("open", "delete session-1", "deleted session-1"), trace.events)
        assertEquals(1, api.sessions.size)
        assertEquals(2, api.completions.size)
        assertEquals(1L, metrics.snapshot().totalDecisions)
        assertEquals(1L, metrics.snapshot().fallbacksByReason[FallbackReason.TIMEOUT])
        session.close().get(5, TimeUnit.SECONDS)
        assertEquals(listOf("session-1"), api.deleted)
        assertEquals(0, metrics.snapshot().activeSessions)
    }

    @ParameterizedTest
    @CsvSource("404, not_found", "409, conflict", "409,", "404, sequence_mismatch", "409, session_not_found")
    fun `unrelated errors and mismatched status codes cannot trigger a replay`(
        status: Int,
        code: String?
    ) {
        val body = code?.let { """{"code":"$it"}""" } ?: "{}"
        api.replies.add { Response(body, status) }
        val session = controller(retries = 0)
        val outcome = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn())
        assertEquals(FallbackReason.HTTP_ERROR, outcome.reason)
        assertEquals(0L, metrics.snapshot().totalReplays)
        assertEquals(1, api.sessions.size)
        assertEquals(1, api.completions.size)
        assertTrue(api.deleted.isEmpty())
    }

    @Test
    fun `exhausting the retry allowance stops after the last permitted attempt`() {
        repeat(2) { api.replies.add { Response("""{"code":"rate_limited"}""", 429, retryAfter = 1) } }
        val session = controller(retries = 1)
        val failed = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn())
        assertEquals(FallbackReason.HTTP_ERROR, failed.reason)
        assertFalse(failed.permanentForBattle)
        assertEquals(2, api.completions.size)
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
        assertEquals(1L, metrics.snapshot().totalFallbacks)
    }

    @Test
    fun `does not retry past the deadline and stops sending requests when the circuit opens`() {
        api.replies.add { Response("""{"code":"unavailable"}""", 503, retryAfter = 60) }
        val session = controller()
        val failed = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn())
        assertEquals(FallbackReason.HTTP_ERROR, failed.reason)
        assertFalse(failed.permanentForBattle)
        assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        val blocked = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn(firstTurn() + nextTurn(2)))
        assertEquals(FallbackReason.CIRCUIT_OPEN, blocked.reason)
        assertEquals(1, api.completions.size)
        assertEquals(1L, metrics.snapshot().fallbacksByReason[FallbackReason.CIRCUIT_OPEN])
        assertEquals(2L, metrics.snapshot().totalFallbacks)
    }

    @Test
    fun `one real turn probes recovery and a competing battle catches up without old requests`() {
        api.replies.add { Response("""{"code":"unavailable"}""", 503) }
        val original = controller(retries = 0)
        assertInstanceOf(TurnOutcome.Fallback::class.java, original.turn())
        original.close().get(5, TimeUnit.SECONDS)
        val probe = controller(battleId = "probe")
        val competitor = controller(battleId = "other")
        breakerClock.advance(60)
        probe.eagerOpen()
        competitor.eagerOpen()
        assertEquals(CircuitBreakerState.HALF_OPEN, breaker.currentState())
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        api.replies.add {
            received.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            it.decision()
        }
        val dispatch = probe.requestDecision(firstTurn(), captureEnabled = false)
        try {
            assertTrue(received.await(5, TimeUnit.SECONDS))
            val competing = competitor.requestDecision(firstTurn(), captureEnabled = false)
            assertTrue(competing.future.isDone)
            val blocked = assertInstanceOf(TurnOutcome.Fallback::class.java, competing.future.join())
            assertEquals(FallbackReason.CIRCUIT_OPEN, blocked.reason)
            assertEquals(2, api.sessions.size)
        } finally {
            release.countDown()
        }
        assertInstanceOf(TurnOutcome.Decided::class.java, dispatch.future.get(5, TimeUnit.SECONDS))
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
        assertInstanceOf(TurnOutcome.Decided::class.java, competitor.turn(firstTurn() + nextTurn(2)))
        val recovered = api.completions.last()
        assertEquals("session-3", recovered.session)
        assertEquals(1, recovered.sequence)
        assertTrue("|start" in recovered.lines && "|turn|1" in recovered.lines && "|turn|2" in recovered.lines)
        val request = recovered.lines.single { it.startsWith("|request|") }
        assertEquals(2, JsonParser.parseString(request.removePrefix("|request|")).asJsonObject["rqid"].asInt)
        assertFalse(recovered.body.toString().contains("hidden"))
        assertEquals(2L, metrics.snapshot().totalDecisions)
    }

    @Test
    fun `a refused session opening releases the half-open probe and a subsequent battle recovers`() {
        breaker.tripImmediately()
        breakerClock.advance(60)
        api.openReplies.add { Response("""{"code":"rate_limited"}""", 429) }
        val refused = controller()
        refused.eagerOpen()
        val failed = assertInstanceOf(TurnOutcome.Fallback::class.java, refused.turn())
        assertEquals(FallbackReason.HTTP_ERROR, failed.reason)
        assertEquals(1, api.sessions.size)
        assertTrue(api.completions.isEmpty())
        assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        val next = controller(battleId = "next")
        breakerClock.advance(60)
        next.eagerOpen()
        assertInstanceOf(TurnOutcome.Decided::class.java, next.turn())
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
        assertEquals(2, api.sessions.size)
        next.close().get(5, TimeUnit.SECONDS)
        assertEquals(listOf("session-2"), api.deleted)
        assertEquals(0, metrics.snapshot().activeSessions)
    }

    @Test
    fun `failed completion retries the next turn in a fresh session with normalized history`() {
        api.replies.add { Response("""{"code":"unavailable"}""", 503) }
        val session = controller(retries = 0)
        assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn())
        breakerClock.advance(60)
        assertInstanceOf(TurnOutcome.Decided::class.java, session.turn(firstTurn() + nextTurn(2)))
        val recovered = api.completions.last()
        assertEquals("session-2", recovered.session)
        assertEquals(1, recovered.sequence)
        val previous = api.completions.first().lines
        assertEquals(previous.dropLast(1) + "|turn|2", recovered.lines.dropLast(1))
        assertEquals(1, recovered.lines.count { it.startsWith("|request|") })
        assertEquals(1, metrics.snapshot().activeSessions)
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
    }

    @Test
    fun `closing a pending probe releases it and deletes a late session without sending a choice`() {
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        api.openReplies.add {
            received.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            Response("""{"session_id":"orphan","side":"SIDE_P2"}""")
        }
        breaker.tripImmediately()
        breakerClock.advance(60)
        val early = controller()
        val dispatch = early.requestDecision(firstTurn(), captureEnabled = false)
        try {
            assertTrue(received.await(5, TimeUnit.SECONDS))
            early.close().get(5, TimeUnit.SECONDS)
            assertTrue(dispatch.future.isCancelled)
            assertEquals(CircuitBreakerState.HALF_OPEN, breaker.currentState())
        } finally {
            release.countDown()
        }
        assertEquals("orphan", api.firstDeletion.get(5, TimeUnit.SECONDS))
        assertEquals(SessionPhase.CLOSED, early.currentPhase())
        assertEquals(0, metrics.snapshot().activeSessions)
        assertTrue(api.completions.isEmpty())
        val next = controller(battleId = "following")
        next.eagerOpen()
        assertInstanceOf(TurnOutcome.Decided::class.java, next.turn())
        assertEquals("session-2", api.completions.single().session)
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
    }

    @Test
    fun `a missing API key disables decisions before opening a remote session`() {
        val session = controller(http = api.client(SecretString.EMPTY))
        val failed = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn())
        assertTrue(failed.permanentForBattle)
        assertEquals(SessionPhase.FALLEN_BACK, session.currentPhase())
        assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        assertTrue(api.sessions.isEmpty())
        assertTrue(api.completions.isEmpty())
    }

    @Test
    fun `permanent API errors suppress later turns even after a breaker reset`() {
        api.replies.add { Response("""{"code":"quota_exhausted"}""", 429) }
        val session = controller()
        val failed = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn())
        assertTrue(failed.permanentForBattle)
        assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        breaker.reset()
        assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn(firstTurn() + nextTurn(2)))
        assertEquals(SessionPhase.FALLEN_BACK, session.currentPhase())
        assertEquals(1, api.completions.size)
    }

    @Test
    fun `invalid slots targets and absent decisions fall back without disabling the next valid turn`() {
        val session = controller()
        val history = firstTurn().toMutableList()
        val invalid = listOf("move 5 1", "switch 7", "move 1 3", "")
        for ((index, choice) in invalid.withIndex()) {
            api.replies.add { it.decision(choice, due = choice.isNotEmpty()) }
            val fallback = assertInstanceOf(TurnOutcome.Fallback::class.java, session.turn(history))
            assertEquals(FallbackReason.INVALID_CHOICE, fallback.reason)
            assertFalse(fallback.permanentForBattle)
            history += nextTurn(index + 2)
        }
        assertInstanceOf(TurnOutcome.Decided::class.java, session.turn(history))
        assertEquals(4L, metrics.snapshot().fallbacksByReason[FallbackReason.INVALID_CHOICE])
        assertEquals(1L, metrics.snapshot().totalDecisions)
        capture.close()
        assertFalse(Files.exists(captures.resolve("doubles-p2.jsonl")))
    }

    @Test
    fun `watchdog supplies a fallback while the server is still holding its reply`() {
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        api.replies.add {
            received.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            it.decision()
        }
        val session = controller(timeoutMs = 1_500)
        try {
            val dispatch = session.requestDecision(firstTurn(), captureEnabled = true)
            assertTrue(received.await(5, TimeUnit.SECONDS))
            val result = assertInstanceOf(TurnOutcome.Fallback::class.java, dispatch.future.get(5, TimeUnit.SECONDS))
            assertEquals(FallbackReason.TIMEOUT, result.reason)
            assertEquals(1L, metrics.snapshot().fallbacksByReason[FallbackReason.TIMEOUT])
            assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        } finally {
            release.countDown()
        }
        session.close().get(10, TimeUnit.SECONDS)
        assertEquals(listOf("session-1"), api.deleted)
        assertEquals(0L, metrics.snapshot().totalDecisions)
        assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        breakerClock.advance(60)
        val next = controller(battleId = "after-timeout")
        next.eagerOpen()
        assertInstanceOf(TurnOutcome.Decided::class.java, next.turn())
        assertEquals(1L, metrics.snapshot().totalDecisions)
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
        capture.close()
        assertFalse(Files.exists(captures.resolve("doubles-p2.jsonl")))
    }

    private fun firstTurn(): List<String> =
        listOf(
            """
            update
            |player|p1|GuestOne||
            |player|p2|GuideTwo||
            |c:|1|GuestOne|hidden chat
            |start
            |switch|p1a: $OPPONENT|Pikachu, $OPPONENT, L50, M|100/100
            |switch|p2a: $TRAINER|Incineroar, $TRAINER, L50, M|202/202
            |split|p1
            |-damage|p1a: $OPPONENT|92/131
            |-damage|p1a: $OPPONENT|70/100
            |split|p2
            |-damage|p2a: $TRAINER|154/202
            |-damage|p2a: $TRAINER|76/100
            |turn|1
            """.trimIndent(),
            "sideupdate\np1\n|request|{\"private\":\"hidden move\"}",
            "sideupdate\np2\n|error|hidden diagnostic",
            request(1)
        )

    private fun nextTurn(turn: Int) = listOf("update\n|turn|$turn", request(turn))

    private fun request(turn: Int): String {
        val side =
            """{"name":"GuideTwo","id":"p2","pokemon":[{"ident":"p2: $TRAINER","details":""" +
                """"Incineroar, $TRAINER, L50, M","condition":"154/202","baseTypes":["Fire","Dark"]}]}"""
        val moves = """{"moves":[{"move":"Fake Out","id":"fakeout","pp":16},{"move":"Protect","id":"protect"}]}"""
        return "sideupdate\np2\n|request|{\"rqid\":$turn,\"active\":[$moves,$moves],\"side\":$side}"
    }

    companion object {
        private const val OPPONENT = "af21fb45-c0a0-494a-8f6d-ccba428ccba9"
        private const val TRAINER = "d92410fc-8cc3-4177-8324-e64946b09569"
    }
}
