package app.hexamon.cobblemon.core.session

import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.domain.ResolvedSessionSpec
import app.hexamon.cobblemon.core.wire.OpenSessionRequestWire
import org.slf4j.LoggerFactory
import java.util.concurrent.CompletableFuture

/**
 * Tracks the session ID and sequence for one NPC. Several battles can share the same account,
 * so we only close IDs returned by our own calls to open a session.
 */
internal class RemoteBattleSession(
    private val client: HexamonApiClient,
    private val metrics: SessionMetrics,
    spec: ResolvedSessionSpec
) {
    private val request =
        OpenSessionRequestWire(
            model = spec.modelId,
            format = spec.formatId,
            side = spec.side,
            policy = spec.policy,
            search = spec.search,
            targetElo = spec.targetElo
        )
    private var id: String? = null
    private var sequence = 0
    private var opening: CompletableFuture<String>? = null
    private var retirement: CompletableFuture<Unit> = CompletableFuture.completedFuture(Unit)
    private val pendingOpens = mutableSetOf<CompletableFuture<Unit>>()

    @Synchronized
    fun currentId(): String? = id

    @Synchronized
    fun phase(): SessionPhase =
        when {
            id != null -> SessionPhase.READY
            opening != null -> SessionPhase.OPENING
            else -> SessionPhase.IDLE
        }

    @Synchronized
    fun nextSequence(sessionId: String): Int {
        check(id == sessionId) { "Cannot submit a turn to a retired session" }
        return ++sequence
    }

    /**
     * The first turn can arrive while the session is still opening. Both callers wait for the same ID.
     * We track cleanup separately because the turn can time out before that ID arrives.
     */
    @Synchronized
    fun open(): CompletableFuture<String> {
        id?.let { return CompletableFuture.completedFuture(it) }
        opening?.let { return it }
        check(retirement.isDone) { "Previous session is still closing" }
        val pending = CompletableFuture<String>()
        val settled = CompletableFuture<Unit>()
        opening = pending
        pendingOpens.add(settled)
        settled.whenComplete { _, _ -> synchronized(this) { pendingOpens.remove(settled) } }
        val call = SessionFutures.submit { client.openSession(request) }
        call.whenComplete { opened, error ->
            finishOpen(pending, settled, opened?.sessionId, error)
        }
        return pending
    }

    private fun finishOpen(
        pending: CompletableFuture<String>,
        settled: CompletableFuture<Unit>,
        openedId: String?,
        failure: Throwable?
    ) {
        val accepted =
            synchronized(this) {
                if (opening !== pending) {
                    false
                } else {
                    opening = null
                    id = openedId
                    sequence = 0
                    if (openedId != null) metrics.onSessionOpened()
                    true
                }
            }
        // The turn was cancelled or timed out. Close the late ID without replacing the current one.
        if (!accepted) {
            if (openedId == null) {
                settled.complete(Unit)
            } else {
                delete(openedId).whenComplete { _, _ -> settled.complete(Unit) }
            }
            pending.cancel(false)
            return
        }
        settled.complete(Unit)
        if (openedId == null) {
            pending.completeExceptionally(failure ?: IllegalStateException("Missing session ID"))
        } else {
            pending.complete(openedId)
        }
    }

    @Synchronized
    fun abandonOpen() {
        opening = null
    }

    /** A sequence mismatch leaves the session open. Try to free its slot before requesting another one. */
    @Synchronized
    fun retire(reason: SessionRecovery = SessionRecovery.CLOSE_BEFORE_REPLAY): CompletableFuture<Unit> {
        opening = null
        val ownedId = id ?: return retirement
        id = null
        metrics.onSessionClosed()
        retirement =
            when (reason) {
                SessionRecovery.ALREADY_GONE -> CompletableFuture.completedFuture(Unit)
                SessionRecovery.CLOSE_BEFORE_REPLAY -> delete(ownedId)
            }
        return retirement
    }

    @Synchronized
    fun pendingDeletion(): CompletableFuture<Unit> = retirement

    /** Call after [retire] to wait for all outstanding opens and their cleanup, including abandoned attempts. */
    @Synchronized
    fun drained(): CompletableFuture<Void> = SessionFutures.allOf(pendingOpens + retirement)

    private fun delete(ownedId: String): CompletableFuture<Unit> {
        val deletion = SessionFutures.submit { client.closeSession(ownedId) }
        return deletion.exceptionally { error ->
            val cause = SessionFutures.cause(error)
            if (SessionRecovery.from(cause) != SessionRecovery.ALREADY_GONE) {
                LOGGER.warn("Session cleanup failed ({})", cause.javaClass.simpleName)
            }
            Unit
        }
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(RemoteBattleSession::class.java)
    }
}
