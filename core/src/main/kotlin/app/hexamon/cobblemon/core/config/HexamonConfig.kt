package app.hexamon.cobblemon.core.config

import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.SecretString
import java.net.URI
import java.util.Locale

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
        const val ENV_ORIGIN: String = "HEXAMON_ORIGIN"
    }
}

data class ApiConfig(
    val origin: String = "https://hexamon.app",
    val apiKey: SecretString = SecretString.EMPTY,
    val allowInsecureHttp: Boolean = false,
    val connectTimeoutMs: Long = 2_000L,
    val requestTimeoutMs: Long = 4_000L,
    val compressRequests: Boolean = true,
    val catalogRefreshSeconds: Long = 300L
) {
    val normalizedOrigin: String
        get() = origin.trim().trimEnd('/')

    /** For chat and logs, show only the scheme, host and optional port of the validated origin. */
    val displayOrigin: String
        get() {
            val uri = URI.create(normalizedOrigin)
            return URI(uri.scheme, null, uri.host, uri.port, null, null, null).toString()
        }

    fun validateOriginPolicy(): OriginPolicyResult {
        val uri =
            try {
                URI.create(normalizedOrigin)
            } catch (_: IllegalArgumentException) {
                return OriginPolicyResult.Invalid("Invalid API origin URI")
            }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        if (scheme.isNullOrBlank() || host.isNullOrBlank()) {
            return OriginPolicyResult.Invalid("API origin must include scheme and host (e.g. https://hexamon.app)")
        }
        return when (scheme) {
            "https" -> OriginPolicyResult.Valid(isInsecure = false)
            "http" -> {
                if (isLoopbackHost(host)) {
                    OriginPolicyResult.Valid(isInsecure = false)
                } else if (allowInsecureHttp) {
                    OriginPolicyResult.Valid(isInsecure = true)
                } else {
                    OriginPolicyResult.Invalid(
                        "Plain HTTP is refused for non-loopback host '$host'. " +
                            "Use https:// or set api.allow_insecure_http = true for trusted LAN development."
                    )
                }
            }
            else -> OriginPolicyResult.Invalid("Unsupported API origin scheme '$scheme'; expected https or http")
        }
    }

    companion object {
        fun isLoopbackHost(host: String): Boolean {
            val normalized =
                host
                    .trim()
                    .lowercase(Locale.ROOT)
                    .removePrefix("[")
                    .removeSuffix("]")
            return normalized == "localhost" || normalized == "127.0.0.1" || normalized == "::1"
        }
    }
}

sealed interface OriginPolicyResult {
    data class Valid(
        val isInsecure: Boolean
    ) : OriginPolicyResult

    data class Invalid(
        val reason: String
    ) : OriginPolicyResult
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
