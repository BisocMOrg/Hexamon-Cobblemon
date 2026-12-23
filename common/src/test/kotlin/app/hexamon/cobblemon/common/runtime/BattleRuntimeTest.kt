package app.hexamon.cobblemon.common.runtime

import app.hexamon.cobblemon.core.config.ApiConfig
import app.hexamon.cobblemon.core.config.HexamonConfig
import app.hexamon.cobblemon.core.session.SessionMetrics
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

class BattleRuntimeTest {
    private val config = HexamonConfig(api = ApiConfig(origin = "http://127.0.0.1:1"))
    private val metrics = SessionMetrics()

    @Test
    fun `cancelling a turn deadline releases the queued task immediately`() {
        BattleRuntime(config, "test", metrics).use { runtime ->
            val watchdog = assertInstanceOf(ScheduledThreadPoolExecutor::class.java, runtime.services.scheduler)
            val deadline = watchdog.schedule(Runnable {}, 1, TimeUnit.DAYS)
            assertEquals(1, watchdog.queue.size)
            assertTrue(deadline.cancel(false))
            assertTrue(watchdog.queue.isEmpty())
        }
    }

    @Test
    fun `closing the old configuration twice leaves a replacement independent and preserves metrics`() {
        BattleRuntime(config, "test", metrics).use { old ->
            val previous = old.services
            val daemon = previous.scheduler.submit(Callable { Thread.currentThread().isDaemon })
            assertTrue(daemon.get(5, TimeUnit.SECONDS))
            previous.metrics.recordDecision(23)
            BattleRuntime(config, "test", metrics).use { next ->
                old.close()
                old.close()
                assertTrue(previous.scheduler.awaitTermination(5, TimeUnit.SECONDS))
                assertThrows(RejectedExecutionException::class.java) { previous.scheduler.execute {} }
                assertNotSame(previous.client, next.services.client)
                assertNotSame(previous.catalog, next.services.catalog)
                assertNotSame(previous.circuitBreaker, next.services.circuitBreaker)
                assertSame(metrics, next.services.metrics)
                assertEquals(
                    1L,
                    next.services.metrics
                        .snapshot()
                        .totalDecisions
                )
                val result = next.services.scheduler.submit(Callable { 42 })
                assertEquals(42, result.get(5, TimeUnit.SECONDS))
            }
        }
    }

    @Test
    fun `invalid replacement settings leave the installed watchdog usable`() {
        BattleRuntime(config, "test", metrics).use { installed ->
            val invalid = config.copy(api = ApiConfig(origin = "missing-scheme"))
            assertThrows(IllegalArgumentException::class.java) { BattleRuntime(invalid, "test", metrics).close() }
            assertFalse(installed.services.scheduler.isShutdown)
            val task = installed.services.scheduler.submit(Callable { true })
            assertTrue(task.get(5, TimeUnit.SECONDS))
        }
    }
}
