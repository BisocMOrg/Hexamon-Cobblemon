package app.hexamon.cobblemon.common

import app.hexamon.cobblemon.common.battle.HexamonBattleCoordinator
import app.hexamon.cobblemon.common.binding.BindingManager
import app.hexamon.cobblemon.common.binding.BindingService
import app.hexamon.cobblemon.common.command.HexamonCommand
import app.hexamon.cobblemon.common.platform.HexamonPlatform
import app.hexamon.cobblemon.common.runtime.BattleRuntime
import app.hexamon.cobblemon.common.storage.BindingRepository
import app.hexamon.cobblemon.common.storage.BindingSavedData
import app.hexamon.cobblemon.core.capture.TranscriptCaptureQueue
import app.hexamon.cobblemon.core.capture.TranscriptCaptureWriter
import app.hexamon.cobblemon.core.catalog.CatalogCache
import app.hexamon.cobblemon.core.config.ConfigLoader
import app.hexamon.cobblemon.core.config.HexamonConfig
import app.hexamon.cobblemon.core.session.CircuitBreakerState
import app.hexamon.cobblemon.core.session.MetricsSnapshot
import app.hexamon.cobblemon.core.session.SessionMetrics
import app.hexamon.cobblemon.core.wire.RateLimitSnapshot
import com.cobblemon.mod.common.api.battles.model.actor.AIBattleActor
import com.cobblemon.mod.common.api.events.CobblemonEvents
import net.minecraft.server.MinecraftServer
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class HexamonStatusSummary(
    val modVersion: String,
    val loaderName: String,
    val origin: String,
    val apiKeyConfigured: Boolean,
    val breakerState: CircuitBreakerState,
    val captureEnabled: Boolean,
    val pendingCaptures: Int,
    val droppedCaptures: Long,
    val failedCaptures: Long,
    val metrics: MetricsSnapshot,
    val catalogModelCount: Int,
    val catalogFormatCount: Int,
    val catalogFetchedAt: Instant,
    val rateLimit: RateLimitSnapshot?
)

/** Returns null while a battle or its session cleanup still needs the current HTTP client. */
internal inline fun reloadIfIdle(
    activeSessions: Int,
    reload: () -> List<String>
): List<String>? = if (activeSessions == 0) reload() else null

/**
 * Sets up Hexamon when the loader starts. A single game client can start and stop several integrated servers
 * over its lifetime.
 */
object HexamonCobblemon {
    const val MOD_ID: String = "hexamon_cobblemon"

    private val LOGGER = LoggerFactory.getLogger(HexamonCobblemon::class.java)
    private val initialized = AtomicBoolean(false)
    private val captureEnabled = AtomicBoolean(false)

    private lateinit var platform: HexamonPlatform
    private val serverRef: AtomicReference<MinecraftServer?> = AtomicReference(null)
    private val runtimeRef = AtomicReference<BattleRuntime?>()

    private val serverCaptures = AtomicReference<ServerCaptures?>()
    private val metrics = SessionMetrics()

    internal val bindingManager = BindingManager { currentRepository() }
    private val coordinator =
        HexamonBattleCoordinator(
            bindingService = bindingManager,
            runtimeProvider = { requireRuntime().services },
            captureQueue = { serverCaptures.get()?.queue },
            captureFlag = captureEnabled
        )

    /** A slow write can finish after the player opens another world. It still uses the old server's file limit. */
    private class ServerCaptures(
        directory: Path,
        initialLimit: Int
    ) {
        val limit = AtomicInteger(initialLimit)
        val queue = TranscriptCaptureQueue(TranscriptCaptureWriter(directory, limit::get))
    }

    fun initialize(platform: HexamonPlatform) {
        if (!initialized.compareAndSet(false, true)) return
        this.platform = platform

        try {
            val runtime = installRuntime()
            HexamonCommand.install(platform)
            platform.registerServerLifecycle(onStarted = ::startServer, onStopping = ::stopServer)
            CobblemonEvents.BATTLE_STARTED_POST.subscribe { event ->
                if (serverRef.get() != null) coordinator.onBattleStarted(event.battle)
            }
            CobblemonEvents.BATTLE_ENDED.subscribe { event ->
                if (serverRef.get() != null) coordinator.onBattleEnded(event.battle)
            }

            LOGGER.info(
                "Hexamon for Cobblemon v{} initialized on {} (origin={})",
                platform.modVersion(),
                platform.loaderName,
                runtime.services.config.api.displayOrigin
            )
        } catch (failure: Throwable) {
            releaseResources(Duration.ZERO)
            throw failure
        }
    }

    private fun startServer(server: MinecraftServer) {
        if (serverRef.get() === server) return
        serverRef.get()?.let(::stopServer)
        val runtime = runtimeRef.get() ?: installRuntime()
        try {
            val directory =
                platform
                    .gameDirectory()
                    .resolve("logs")
                    .resolve(MOD_ID)
                    .resolve("captures")
            serverCaptures.set(ServerCaptures(directory, runtime.services.config.diagnostics.maxCaptureFiles))
            serverRef.set(server)
            BindingSavedData.forServerOrNull(server)
            runtime.services.catalog.triggerRefreshAsync()
        } catch (failure: Throwable) {
            releaseResources(Duration.ZERO)
            throw failure
        }
    }

    private fun stopServer(server: MinecraftServer) {
        if (!serverRef.compareAndSet(server, null)) return
        val start = System.nanoTime()
        val budget = Duration.ofSeconds(2)
        try {
            coordinator.shutdownAll(budget.toMillis())
        } finally {
            // Waiting for HTTP session cleanup and draining the capture queue share one deadline.
            val remaining = (budget.toNanos() - (System.nanoTime() - start)).coerceAtLeast(0L)
            releaseResources(Duration.ofNanos(remaining))
        }
    }

    private fun releaseResources(remaining: Duration) {
        serverRef.set(null)
        val runtime = runtimeRef.getAndSet(null)
        try {
            serverCaptures.getAndSet(null)?.queue?.shutdown(remaining)
        } finally {
            runtime?.close()
        }
    }

    @JvmStatic
    fun interceptChoiceRequest(actor: AIBattleActor): Boolean {
        if (serverRef.get() == null || runtimeRef.get() == null) return false
        return coordinator.interceptChoiceRequest(actor)
    }

    fun currentConfig(): HexamonConfig = requireRuntime().services.config

    fun catalogCache(): CatalogCache = requireRuntime().services.catalog

    fun bindingService(): BindingService = bindingManager

    fun setCaptureEnabled(enabled: Boolean) {
        captureEnabled.set(enabled)
    }

    /** Returns the new config's warnings, or null if the operator needs to wait for a battle to finish. */
    fun reload(): List<String>? =
        reloadIfIdle(coordinator.activeSessionCount()) {
            val configPath = platform.configDirectory().resolve(ConfigLoader.CONFIG_FILE_NAME)
            val loaded = ConfigLoader.loadOrCreate(configPath)
            val next = newRuntime(loaded.config)
            try {
                next.services.catalog.triggerRefreshAsync()
            } catch (failure: Throwable) {
                next.close()
                throw failure
            }
            publish(next)
            loaded.warnings
        }

    fun statusSummary(): HexamonStatusSummary {
        val rt = requireRuntime().services
        val snap = rt.catalog.current()
        val captures = serverCaptures.get()?.queue
        return HexamonStatusSummary(
            modVersion = platform.modVersion(),
            loaderName = platform.loaderName,
            origin = rt.config.api.displayOrigin,
            apiKeyConfigured =
                rt.config.api.apiKey
                    .isNotEmpty(),
            breakerState = rt.circuitBreaker.currentState(),
            captureEnabled = captureEnabled.get(),
            pendingCaptures = captures?.pendingCount ?: 0,
            droppedCaptures = captures?.droppedCount ?: 0,
            failedCaptures = captures?.failedCount ?: 0,
            metrics = rt.metrics.snapshot(),
            catalogModelCount = snap.models.size,
            catalogFormatCount = snap.formats.size,
            catalogFetchedAt = snap.fetchedAt,
            rateLimit = rt.client.lastRateLimit()
        )
    }

    private fun currentRepository(): BindingRepository? = serverRef.get()?.let { BindingSavedData.forServerOrNull(it) }

    private fun requireRuntime(): BattleRuntime =
        checkNotNull(runtimeRef.get()) { "HexamonCobblemon has not been initialized" }

    /**
     * If the config is invalid at startup we can still start the game with Hexamon disabled. A reload keeps
     * the previous settings on failure.
     */
    private fun installRuntime(): BattleRuntime {
        val configPath = platform.configDirectory().resolve(ConfigLoader.CONFIG_FILE_NAME)
        val runtime =
            try {
                val loaded = ConfigLoader.loadOrCreate(configPath)
                loaded.warnings.forEach { LOGGER.warn("[Hexamon] {}", it) }
                newRuntime(loaded.config)
            } catch (failure: Exception) {
                LOGGER.error(
                    "Hexamon could not load {} ({}). Starting with safe defaults and the API disabled.",
                    configPath.fileName,
                    failure.javaClass.simpleName
                )
                newRuntime(HexamonConfig())
            }
        publish(runtime)
        return runtime
    }

    private fun newRuntime(config: HexamonConfig): BattleRuntime =
        BattleRuntime(config, "hexamon-cobblemon/${platform.modVersion()} (${platform.loaderName})", metrics)

    private fun publish(next: BattleRuntime) {
        val previous = runtimeRef.getAndSet(next)
        val diagnostics = next.services.config.diagnostics
        captureEnabled.set(diagnostics.captureProtocolTranscripts)
        serverCaptures.get()?.limit?.set(diagnostics.maxCaptureFiles)
        previous?.close()
    }
}
