package app.hexamon.cobblemon.core.config

import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.SecretString

data class HexamonConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val api: ApiConfig = ApiConfig(),
    val defaults: DefaultsConfig = DefaultsConfig(),
    val resilience: ResilienceConfig = ResilienceConfig(),
    val diagnostics: DiagnosticsConfig = DiagnosticsConfig()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
        const val ENV_API_KEY: String = "HEXAMON_API_KEY"
    }
}

data class ApiConfig(
    val apiKey: SecretString = SecretString.EMPTY,
    val connectTimeoutMs: Long = 2_000L,
    val requestTimeoutMs: Long = 4_000L,
    val compressRequests: Boolean = true,
    val catalogRefreshSeconds: Long = 300L
) {
    /** All requests, including those authenticated with the server's key, go to this host. */
    val origin: String
        get() = "https://hexamon.app"
}

data class DefaultsConfig(
    val model: String = "hexamon-base",
    val format: String = NpcBinding.AUTO_FORMAT,
    val search: SearchMode = SearchMode.OFF,
    val policy: PolicyMode = PolicyMode.Default,
    val raycastReachBlocks: Double = 12.0
)

data class ResilienceConfig(
    val turnTimeoutMs: Long = 6_000L,
    val maxRetries: Int = 2,
    val circuitBreakerFailureThreshold: Int = 5,
    val circuitBreakerOpenSeconds: Long = 30L,
    val eagerSessionOpen: Boolean = true,
    val ioThreads: Int = 4
)

data class DiagnosticsConfig(
    val logTurnDecisions: Boolean = false,
    val captureProtocolTranscripts: Boolean = false,
    val maxCaptureFiles: Int = 25
)

data class LoadedConfig(
    val config: HexamonConfig,
    val warnings: List<String>,
    val createdDefaultFile: Boolean
)
