package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.capture.CapturedTurn
import app.hexamon.cobblemon.core.capture.TranscriptCaptureQueue
import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.config.ResilienceConfig
import app.hexamon.cobblemon.core.domain.BattleDescriptor
import app.hexamon.cobblemon.core.domain.ResolvedSessionSpec
import app.hexamon.cobblemon.core.wire.CompleteRequestWire
import app.hexamon.cobblemon.core.wire.CompleteResponseWire
import app.hexamon.cobblemon.core.wire.DecisionKind
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * One controller follows one NPC through a battle. If a turn takes too long, [requestDecision]
 * completes with [TurnOutcome.Fallback] so Cobblemon can choose a move. A late reply can't change it.
 * If we try again next turn, [BattleHistory] lets us rebuild the model's view in a fresh session.
 */
class BattleSessionController(
    val battle: BattleDescriptor,
    val spec: ResolvedSessionSpec,
    private val resilience: ResilienceConfig,
    private val client: HexamonApiClient,
    private val circuitBreaker: CircuitBreaker,
    private val metrics: SessionMetrics,
    private val scheduler: ScheduledExecutorService,
    private val captureWriter: TranscriptCaptureQueue? = null,
    private val time: TimeSource = TimeSource.Monotonic
) {
    private val retries = CompletionRetryPolicy(resilience.maxRetries)
    private val history = BattleHistory(battle)
    private val lock = Any()

    private val remote = RemoteBattleSession(client, metrics, spec)
    private var terminalPhase: SessionPhase? = null
    private var active: Turn? = null
    private var needsReplay = false
    private var turnGeneration: Long = 0L
    private var closing: CompletableFuture<Unit>? = null

    fun currentPhase(): SessionPhase =
        synchronized(lock) {
            terminalPhase ?: if (active != null) SessionPhase.WAITING_FOR_DECISION else remote.phase()
        }

    /** The server compares this with [TurnDispatch.generation] before applying a queued result. */
    fun currentGeneration(): Long = synchronized(lock) { turnGeneration }

    /** Null until the service returns an ID and again while we replace or close the session. */
    fun currentSessionId(): String? = remote.currentId()

    /** Skip preloading during recovery. Only a request for a move can tell us whether decisions work again. */
    fun eagerOpen() {
        synchronized(lock) {
            if (currentPhase() == SessionPhase.IDLE &&
                remote.pendingDeletion().isDone &&
                circuitBreaker.currentState() == CircuitBreakerState.CLOSED
            ) {
                remote.open()
            }
        }
    }

    /** Pass the full battle log, including the current request. A new request cancels any pending choice. */
    fun requestDecision(
        allRawChunks: List<String>,
        captureEnabled: Boolean
    ): TurnDispatch {
        val started = time.markNow()
        val turn =
            synchronized(lock) {
                turnGeneration++
                active?.outcome?.cancel(false)
                terminalPhase?.let {
                    return fallback(
                        FallbackReason.HTTP_ERROR,
                        "Session already in terminal state $it"
                    )
                }
                val normalized = history.advance(allRawChunks)
                val permit = circuitBreaker.acquire() ?: return fallback(FallbackReason.CIRCUIT_OPEN, "Circuit is open")
                // After a timeout we don't know how many lines the old session has already read.
                val lines =
                    if (needsReplay) {
                        remote.retire()
                        history.replay(normalized)
                    } else {
                        normalized
                    }
                needsReplay = false

                Turn(turnGeneration, lines, started, permit, captureEnabled).also { next ->
                    next.outcome.whenComplete { _, _ ->
                        if (next.outcome.isCancelled) cancelTurn(next)
                    }
                    active = next
                }
            }
        try {
            val timeout =
                scheduler.schedule(
                    { finish(turn, null, TimeoutException("Turn deadline exceeded")) },
                    turn.remainingMs.coerceAtLeast(0),
                    TimeUnit.MILLISECONDS
                )
            turn.outcome.whenComplete { _, _ -> timeout.cancel(false) }
            startCompletion(turn, turn.lines, isReplay = false).whenComplete { response, error ->
                finish(turn, response, error)
            }
        } catch (ex: Exception) {
            finish(turn, null, ex)
        }
        return TurnDispatch(turn.generation, turn.outcome)
    }

    private fun fallback(
        reason: FallbackReason,
        detail: String
    ): TurnDispatch {
        needsReplay = true
        metrics.recordFallback(reason)
        return TurnDispatch(turnGeneration, CompletableFuture.completedFuture(TurnOutcome.Fallback(reason, detail)))
    }

    private fun cancelTurn(turn: Turn) {
        synchronized(lock) {
            if (active !== turn) return
            active = null
            remote.abandonOpen()
            turn.permit.cancel()
            needsReplay = true
        }
    }

    private fun finish(
        turn: Turn,
        response: CompleteResponseWire?,
        error: Throwable?
    ) {
        val outcome =
            synchronized(lock) {
                if (active !== turn || turn.outcome.isDone) return
                active = null
                val elapsedMs = turn.elapsedMs
                // A late HTTP reply can arrive before a delayed watchdog runs.
                val failure =
                    when {
                        elapsedMs >= resilience.turnTimeoutMs -> TimeoutException("Turn deadline exceeded")
                        error != null -> SessionFutures.cause(error)
                        response == null -> IllegalStateException("Missing completion")
                        else -> null
                    }
                val result =
                    if (failure != null) {
                        remote.abandonOpen()
                        needsReplay = true
                        TurnResolution.failure(failure, turn.permit)
                    } else {
                        turn.permit.success()
                        val accepted = checkNotNull(response)
                        val decision = TurnResolution.decision(accepted, elapsedMs)
                        recordTurn(turn, accepted, elapsedMs)
                        decision
                    }
                when (result) {
                    is TurnOutcome.Decided -> metrics.recordDecision(elapsedMs)
                    is TurnOutcome.Fallback -> {
                        metrics.recordFallback(result.reason)
                        if (result.permanentForBattle) terminalPhase = SessionPhase.FALLEN_BACK
                    }
                }
                result
            }
        // Completing the future can run game callbacks on this thread, so release the lock first.
        turn.outcome.complete(outcome)
    }

    /** Queue the frame before completing the future, since its callbacks may start the next turn immediately. */
    private fun recordTurn(
        turn: Turn,
        response: CompleteResponseWire,
        elapsedMs: Long
    ) {
        if (!turn.capture || captureWriter == null || response.decision == DecisionKind.BATTLE_ENDED) return
        captureWriter.submit(
            CapturedTurn(
                battleId = battle.battleId,
                seat = spec.side.showdownId,
                sequence = response.sequence,
                normalizedLines = turn.lines,
                returnedChoice = response.choice.ifBlank { response.command }.ifBlank { null },
                latencyMs = elapsedMs
            )
        )
    }

    /** Multiple battle-end callbacks share one close attempt. Each gets a copy it can cancel independently. */
    fun close(): CompletableFuture<Unit> =
        synchronized(lock) {
            closing?.let { return it.copy() }
            terminalPhase = SessionPhase.CLOSING
            turnGeneration++
            val done = CompletableFuture<Unit>()
            closing = done
            active?.outcome?.cancel(false)
            remote.retire().whenComplete { _, _ ->
                synchronized(lock) { terminalPhase = SessionPhase.CLOSED }
                done.complete(Unit)
            }
            done.copy()
        }

    /** Use this before replacing the HTTP client. A pending open can still return an ID we need to close. */
    fun closeAndDrain(): CompletableFuture<Void> = CompletableFuture.allOf(close(), remote.drained())

    /** Wait for the previous DELETE. The turn may have expired or been replaced while we waited. */
    private fun startCompletion(
        turn: Turn,
        lines: List<String>,
        isReplay: Boolean
    ): CompletableFuture<CompleteResponseWire> {
        return remote.pendingDeletion().thenCompose {
            val opening =
                synchronized(lock) {
                    if (active !== turn || !turn.permit.current()) return@thenCompose blocked()
                    val minimum = if (isReplay) MIN_REPLAY_BUDGET_MS else 0L
                    if (turn.remainingMs <= minimum) {
                        return@thenCompose CompletableFuture.failedFuture(TimeoutException("Turn deadline exceeded"))
                    }
                    if (isReplay) metrics.recordReplay()
                    remote.open()
                }
            opening.thenCompose { id -> completeInSession(turn, id, lines, isReplay) }
        }
    }

    /** If the replacement session also fails, return the error to [finish] instead of replaying again. */
    private fun completeInSession(
        turn: Turn,
        id: String,
        lines: List<String>,
        isReplay: Boolean
    ): CompletableFuture<CompleteResponseWire> {
        val chunks = PayloadChunker.chunk(lines).ifEmpty { listOf(emptyList()) }
        return sendChunksSequentially(id, chunks, 0, turn).exceptionallyCompose { failure ->
            val error = SessionFutures.cause(failure)
            val recovery =
                SessionRecovery.from(error) ?: return@exceptionallyCompose CompletableFuture.failedFuture(error)
            val replay =
                synchronized(lock) {
                    if (active !== turn || remote.currentId() != id) return@exceptionallyCompose blocked()
                    remote.retire(recovery)
                    if (isReplay ||
                        !turn.permit.current() ||
                        turn.remainingMs <= MIN_REPLAY_BUDGET_MS
                    ) {
                        return@exceptionallyCompose CompletableFuture.failedFuture(error)
                    }
                    history.replay(turn.lines)
                }
            startCompletion(turn, replay, isReplay = true)
        }
    }

    private fun sendChunksSequentially(
        sessionId: String,
        chunks: List<List<String>>,
        chunkIndex: Int,
        turn: Turn
    ): CompletableFuture<CompleteResponseWire> {
        val seq =
            synchronized(lock) {
                if (active !== turn) return blocked()
                remote.nextSequence(sessionId)
            }
        val request =
            CompleteRequestWire(
                sessionId = sessionId,
                sequence = seq,
                lines = chunks[chunkIndex],
                idempotencyKey = "${battle.battleId}-${spec.side.showdownId}-seq-$seq"
            )
        return sendSingleWithRetry(request, 0, turn).thenCompose { response ->
            if (response.sessionId != sessionId || response.sequence != seq) {
                CompletableFuture.failedFuture(IllegalStateException("Mismatched completion response"))
            } else if (chunkIndex + 1 < chunks.size) {
                sendChunksSequentially(sessionId, chunks, chunkIndex + 1, turn)
            } else {
                CompletableFuture.completedFuture(response)
            }
        }
    }

    private fun blocked(): CompletableFuture<CompleteResponseWire> =
        CompletableFuture.failedFuture(CircuitOpenException())

    /** Resend the same request so the service can return a cached decision without charging for it twice. */
    private fun sendSingleWithRetry(
        request: CompleteRequestWire,
        attempt: Int,
        turn: Turn
    ): CompletableFuture<CompleteResponseWire> {
        val call =
            synchronized(lock) {
                if (active !== turn || !turn.permit.current()) return blocked()
                if (turn.remainingMs <= 0) {
                    return CompletableFuture.failedFuture(TimeoutException("Turn deadline exceeded"))
                }
                SessionFutures.submit { client.complete(request) }
            }
        return call.exceptionallyCompose { failure ->
            val cause = SessionFutures.cause(failure)
            val delay = retries.delayMs(cause, attempt, turn.remainingMs)
            if (delay == null || !turn.permit.current()) {
                CompletableFuture.failedFuture(cause)
            } else {
                val ready = CompletableFuture<Unit>()
                val timer = scheduler.schedule({ ready.complete(Unit) }, delay, TimeUnit.MILLISECONDS)
                turn.outcome.whenComplete { _, _ ->
                    timer.cancel(false)
                    ready.cancel(false)
                }
                ready.thenCompose { sendSingleWithRetry(request, attempt + 1, turn) }
            }
        }
    }

    /** The deadline starts with the first request. A retry or replay doesn't restart the clock. */
    private inner class Turn(
        val generation: Long,
        val lines: List<String>,
        private val started: TimeMark,
        val permit: CircuitBreaker.Permit,
        val capture: Boolean
    ) {
        val elapsedMs: Long get() = started.elapsedNow().inWholeMilliseconds
        val remainingMs: Long get() = resilience.turnTimeoutMs - elapsedMs
        val outcome = CompletableFuture<TurnOutcome>()
    }

    private companion object {
        const val MIN_REPLAY_BUDGET_MS = 800L
    }
}
