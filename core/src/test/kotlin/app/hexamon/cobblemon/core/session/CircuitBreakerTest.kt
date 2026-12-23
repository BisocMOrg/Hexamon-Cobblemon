package app.hexamon.cobblemon.core.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal class BreakerClock : Clock() {
    @Volatile
    private var now = Instant.EPOCH

    fun advance(seconds: Long) {
        now = now.plusSeconds(seconds)
    }

    override fun instant(): Instant = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
}

class CircuitBreakerTest {
    private val clock = BreakerClock()
    private val breaker = CircuitBreaker(2, Duration.ofSeconds(30), clock)

    @Test
    fun `only consecutive failures trip the breaker and an unsuccessful probe restarts the cooldown`() {
        requireNotNull(breaker.acquire()).failure()
        requireNotNull(breaker.acquire()).success()
        assertEquals(0, breaker.consecutiveFailureCount())
        requireNotNull(breaker.acquire()).failure()
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
        requireNotNull(breaker.acquire()).failure()
        clock.advance(29)
        assertNull(breaker.acquire())
        clock.advance(1)
        val probe = requireNotNull(breaker.acquire())
        assertNull(breaker.acquire())
        probe.failure()
        clock.advance(29)
        assertNull(breaker.acquire())
        clock.advance(1)
        requireNotNull(breaker.acquire()).success()
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
        assertEquals(0, breaker.consecutiveFailureCount())
    }

    @Test
    fun `late successes cannot override quota exhaustion and late failures cannot poison recovery`() {
        val oldSuccess = requireNotNull(breaker.acquire())
        val oldFailure = requireNotNull(breaker.acquire())
        val oldQuota = requireNotNull(breaker.acquire())
        requireNotNull(breaker.acquire()).trip()
        oldSuccess.success()
        assertEquals(CircuitBreakerState.OPEN, breaker.currentState())
        clock.advance(30)
        val probe = requireNotNull(breaker.acquire())
        oldFailure.failure()
        assertEquals(CircuitBreakerState.HALF_OPEN, breaker.currentState())
        probe.success()
        oldQuota.trip()
        assertEquals(CircuitBreakerState.CLOSED, breaker.currentState())
        assertFalse(oldSuccess.current())
    }

    @Test
    fun `cancellation frees a single probe without letting it affect the replacement`() {
        breaker.tripImmediately()
        clock.advance(30)
        val first = requireNotNull(breaker.acquire())
        first.cancel()
        val second = requireNotNull(breaker.acquire())
        first.success()
        assertNull(breaker.acquire())
        second.rejected()
        assertNull(breaker.acquire())
        clock.advance(30)
        assertNotNull(breaker.acquire())
    }
}
