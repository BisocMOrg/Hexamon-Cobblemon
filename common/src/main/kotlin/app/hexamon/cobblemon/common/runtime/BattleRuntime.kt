package app.hexamon.cobblemon.common.runtime

import app.hexamon.cobblemon.common.battle.HexamonBattleCoordinator
import app.hexamon.cobblemon.core.catalog.CatalogCache
import app.hexamon.cobblemon.core.client.JdkHexamonApiClient
import app.hexamon.cobblemon.core.config.HexamonConfig
import app.hexamon.cobblemon.core.session.CircuitBreaker
import app.hexamon.cobblemon.core.session.SessionMetrics
import org.slf4j.LoggerFactory
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor

/**
 * A reload replaces the HTTP client and watchdog together. The new runtime keeps the server's counters and
 * the same transcript queue continues writing pending turns.
 */
internal class BattleRuntime(
    config: HexamonConfig,
    userAgent: String,
    metrics: SessionMetrics
) : AutoCloseable {
    private val shutdown = ArrayDeque<() -> Unit>()
    val services: HexamonBattleCoordinator.RuntimeServices

    init {
        // If a later step fails, close whatever we've already started, in reverse order.
        try {
            val io =
                Executors.newFixedThreadPool(
                    config.resilience.ioThreads,
                    Thread
                        .ofPlatform()
                        .daemon()
                        .name("hexamon-io-", 1)
                        .factory()
                )
            shutdown.addFirst { io.shutdownNow() }

            val client = JdkHexamonApiClient(config.api, userAgent, io)
            shutdown.addFirst(client::shutdown)

            val watchdog =
                ScheduledThreadPoolExecutor(
                    1,
                    Thread
                        .ofPlatform()
                        .daemon()
                        .name("hexamon-watchdog-", 1)
                        .factory()
                )
            shutdown.addFirst { watchdog.shutdownNow() }
            // By default, cancelled tasks stay in the scheduler's queue until their deadline.
            watchdog.removeOnCancelPolicy = true

            services =
                HexamonBattleCoordinator.RuntimeServices(
                    config = config,
                    client = client,
                    catalog = CatalogCache(client, Duration.ofSeconds(config.api.catalogRefreshSeconds)),
                    circuitBreaker =
                        CircuitBreaker(
                            failureThreshold = config.resilience.circuitBreakerFailureThreshold,
                            openDuration = Duration.ofSeconds(config.resilience.circuitBreakerOpenSeconds)
                        ),
                    metrics = metrics,
                    scheduler = watchdog
                )
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    /** Safe to call again after a failed startup or reload. */
    @Synchronized
    override fun close() {
        while (shutdown.isNotEmpty()) {
            val release = shutdown.removeFirst()
            try {
                release()
            } catch (failure: Exception) {
                LOGGER.warn("Battle runtime cleanup failed ({})", failure.javaClass.simpleName)
            }
        }
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(BattleRuntime::class.java)
    }
}
