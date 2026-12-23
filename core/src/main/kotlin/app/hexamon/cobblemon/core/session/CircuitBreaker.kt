package app.hexamon.cobblemon.core.session

import java.time.Clock
import java.time.Duration

enum class CircuitBreakerState {
    CLOSED,
    OPEN,
    HALF_OPEN
}

/**
 * Battles on the same server share this breaker. After repeated failures they use local AI
 * for [openDuration]. One turn then tries the service again while the others keep playing locally.
 */
class CircuitBreaker(
    private val failureThreshold: Int,
    private val openDuration: Duration,
    private val clock: Clock = Clock.systemUTC()
) {
    private var state: CircuitBreakerState = CircuitBreakerState.CLOSED
    private var consecutiveFailures: Int = 0
    private var openedAtMillis: Long = 0L
    private var halfOpenProbeInFlight: Boolean = false
    private var epoch = 0L

    /** A request that started before the breaker opened can't tell us whether the service has recovered. */
    internal inner class Permit(
        private val issued: Long
    ) {
        private var settled = false

        fun current(): Boolean = synchronized(this@CircuitBreaker) { !settled && issued == epoch }

        fun success() = finish { recordSuccess() }

        fun failure() = finish { recordFailure() }

        fun trip() = finish { tripImmediately() }

        // A refusal affects just this battle unless it was our one attempt to resume remote play.
        fun rejected() =
            finish {
                if (state == CircuitBreakerState.HALF_OPEN) recordFailure()
            }

        fun cancel() =
            finish {
                if (state == CircuitBreakerState.HALF_OPEN) halfOpenProbeInFlight = false
            }

        private inline fun finish(action: () -> Unit) {
            synchronized(this@CircuitBreaker) {
                if (settled || issued != epoch) return
                settled = true
                action()
            }
        }
    }

    @Synchronized
    internal fun acquire(): Permit? = if (allowRequest()) Permit(epoch) else null

    @Synchronized
    fun allowRequest(): Boolean {
        val now = clock.millis()
        return when (state) {
            CircuitBreakerState.CLOSED -> true
            CircuitBreakerState.OPEN -> {
                if (now - openedAtMillis >= openDuration.toMillis()) {
                    state = CircuitBreakerState.HALF_OPEN
                    halfOpenProbeInFlight = true
                    true
                } else {
                    false
                }
            }
            CircuitBreakerState.HALF_OPEN -> {
                if (!halfOpenProbeInFlight) {
                    halfOpenProbeInFlight = true
                    true
                } else {
                    false
                }
            }
        }
    }

    @Synchronized
    fun recordSuccess() {
        if (state != CircuitBreakerState.CLOSED) epoch++
        state = CircuitBreakerState.CLOSED
        consecutiveFailures = 0
        openedAtMillis = 0L
        halfOpenProbeInFlight = false
    }

    @Synchronized
    fun recordFailure() {
        if (state == CircuitBreakerState.OPEN) return
        consecutiveFailures++
        if (state == CircuitBreakerState.HALF_OPEN || consecutiveFailures >= failureThreshold) tripImmediately()
    }

    @Synchronized
    fun tripImmediately() {
        epoch++
        state = CircuitBreakerState.OPEN
        consecutiveFailures = failureThreshold
        openedAtMillis = clock.millis()
        halfOpenProbeInFlight = false
    }

    @Synchronized
    fun reset() {
        epoch++
        state = CircuitBreakerState.CLOSED
        consecutiveFailures = 0
        openedAtMillis = 0L
        halfOpenProbeInFlight = false
    }

    @Synchronized
    fun currentState(): CircuitBreakerState {
        if (state == CircuitBreakerState.OPEN && clock.millis() - openedAtMillis >= openDuration.toMillis()) {
            return CircuitBreakerState.HALF_OPEN
        }
        return state
    }

    @Synchronized
    fun consecutiveFailureCount(): Int = consecutiveFailures
}
