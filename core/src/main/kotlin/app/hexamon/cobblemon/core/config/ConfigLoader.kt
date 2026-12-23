package app.hexamon.cobblemon.core.config

import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.SecretString
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.stream.JsonReader
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale

class ConfigValidationException(
    message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

/** Nonblank HEXAMON_ORIGIN and HEXAMON_API_KEY values override the file without being written back to it. */
object ConfigLoader {
    const val CONFIG_FILE_NAME: String = "hexamon_cobblemon.json"

    private const val MIN_TIMEOUT_MS: Long = 200L
    private const val MAX_TIMEOUT_MS: Long = 120_000L
    private const val MIN_IO_THREADS: Int = 1
    private const val MAX_IO_THREADS: Int = 32
    private const val MIN_RAYCAST_REACH: Double = 1.0
    private const val MAX_RAYCAST_REACH: Double = 64.0
    private const val MIN_CATALOG_REFRESH_S: Long = 15L
    private const val MAX_CAPTURE_FILES_LIMIT: Int = 500

    fun loadOrCreate(
        configPath: Path,
        env: Map<String, String> = System.getenv()
    ): LoadedConfig {
        var created = false
        if (Files.notExists(configPath)) {
            writeDefaultTemplate(configPath)
            created = true
        }
        val content = Files.readString(configPath, StandardCharsets.UTF_8)
        val parsed = parseJsonc(content, env)
        return parsed.copy(createdDefaultFile = created)
    }

    fun parseJsonc(
        content: String,
        env: Map<String, String> = emptyMap()
    ): LoadedConfig {
        val root = parseRootObject(content)
        val warnings = mutableListOf<String>()
        val schemaVersion = root.optionalInt("schema_version") ?: HexamonConfig.CURRENT_SCHEMA_VERSION
        validateCondition(
            schemaVersion == HexamonConfig.CURRENT_SCHEMA_VERSION,
            "Unsupported schema_version=$schemaVersion (expected ${HexamonConfig.CURRENT_SCHEMA_VERSION})"
        )

        val config =
            HexamonConfig(
                schemaVersion = schemaVersion,
                api = parseApi(root.optionalObject("api"), env, warnings),
                defaults = parseDefaults(root.optionalObject("defaults")),
                resilience = parseResilience(root.optionalObject("resilience")),
                diagnostics = parseDiagnostics(root.optionalObject("diagnostics"))
            )
        return LoadedConfig(config = config, warnings = warnings, createdDefaultFile = false)
    }

    private fun parseRootObject(content: String): JsonObject {
        val elem =
            try {
                val reader = JsonReader(StringReader(content)).apply { isLenient = true }
                JsonParser.parseReader(reader)
            } catch (ex: Exception) {
                throw ConfigValidationException("Failed to parse configuration JSON: ${ex.message}", ex)
            }
        validateCondition(elem.isJsonObject, "Top-level configuration must be a JSON object")
        return elem.asJsonObject
    }

    private fun parseApi(
        obj: JsonObject?,
        env: Map<String, String>,
        warnings: MutableList<String>
    ): ApiConfig {
        val base = ApiConfig()
        val envOrigin = env[HexamonConfig.ENV_ORIGIN]?.trim().orEmpty()
        val origin =
            envOrigin.ifEmpty {
                obj
                    ?.optionalString("origin")
                    ?.trim()
                    .orEmpty()
                    .ifEmpty { base.origin }
            }
        val envKey = env[HexamonConfig.ENV_API_KEY]?.trim().orEmpty()
        val rawKey = envKey.ifEmpty { obj?.optionalString("api_key")?.trim().orEmpty() }
        val apiKey = SecretString.of(rawKey)
        val allowInsecure = obj?.optionalBoolean("allow_insecure_http") ?: base.allowInsecureHttp
        val connectTimeout = obj?.optionalLong("connect_timeout_ms") ?: base.connectTimeoutMs
        val requestTimeout = obj?.optionalLong("request_timeout_ms") ?: base.requestTimeoutMs
        val compressRequests = obj?.optionalBoolean("compress_requests") ?: base.compressRequests
        val catalogRefresh = obj?.optionalLong("catalog_refresh_seconds") ?: base.catalogRefreshSeconds

        validateRange("api.connect_timeout_ms", connectTimeout, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        validateRange("api.request_timeout_ms", requestTimeout, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        validateRange("api.catalog_refresh_seconds", catalogRefresh, MIN_CATALOG_REFRESH_S, 86_400L)

        val apiConfig =
            ApiConfig(
                origin = origin,
                apiKey = apiKey,
                allowInsecureHttp = allowInsecure,
                connectTimeoutMs = connectTimeout,
                requestTimeoutMs = requestTimeout,
                compressRequests = compressRequests,
                catalogRefreshSeconds = catalogRefresh
            )

        when (val policy = apiConfig.validateOriginPolicy()) {
            is OriginPolicyResult.Invalid -> throw ConfigValidationException(policy.reason)
            is OriginPolicyResult.Valid ->
                if (policy.isInsecure) {
                    warnings +=
                        "api.allow_insecure_http is enabled for non-loopback origin '${apiConfig.displayOrigin}'"
                }
        }

        if (apiKey.isEmpty()) {
            warnings +=
                "No Hexamon API key configured (set ${HexamonConfig.ENV_API_KEY} or api.api_key). " +
                "Bound NPCs will fall back to vanilla Cobblemon AI until configured."
        } else if (!apiKey.hasExpectedKeyPrefix()) {
            warnings +=
                "Configured Hexamon API key does not start with '${SecretString.EXPECTED_API_KEY_PREFIX}'."
        }

        return apiConfig
    }

    private fun parseDefaults(obj: JsonObject?): DefaultsConfig {
        val base = DefaultsConfig()
        val model = obj?.optionalString("model")?.trim() ?: base.model
        val format = obj?.optionalString("format")?.trim()?.ifEmpty { NpcBinding.AUTO_FORMAT } ?: base.format
        val search = parseSearchMode(obj?.optionalString("search"), base.search)
        val policy = parsePolicyMode(obj?.optionalString("policy"), obj?.optionalDouble("temperature") ?: 1.0)

        val raycastReach = obj?.optionalDouble("raycast_reach_blocks") ?: base.raycastReachBlocks
        validateCondition(
            raycastReach.isFinite() && raycastReach in MIN_RAYCAST_REACH..MAX_RAYCAST_REACH,
            "defaults.raycast_reach_blocks must be in $MIN_RAYCAST_REACH..$MAX_RAYCAST_REACH"
        )

        return DefaultsConfig(
            model = model,
            format = format,
            search = search,
            policy = policy,
            raycastReachBlocks = raycastReach
        )
    }

    private fun parseSearchMode(
        raw: String?,
        fallback: SearchMode
    ): SearchMode {
        if (raw == null) return fallback
        return SearchMode.fromWireOrKey(raw)
            ?: throw ConfigValidationException("Invalid defaults.search '$raw' (expected off, light, or full)")
    }

    private fun parsePolicyMode(
        raw: String?,
        temperature: Double
    ): PolicyMode =
        when (raw?.trim()?.lowercase(Locale.ROOT) ?: "default") {
            "default", "" -> PolicyMode.Default
            "greedy" -> PolicyMode.Greedy
            "sampled" -> {
                validateCondition(
                    temperature.isFinite() && temperature > 0.0 && temperature <= PolicyMode.MAX_TEMPERATURE,
                    "defaults.temperature must be in (0.0, ${PolicyMode.MAX_TEMPERATURE}], got $temperature"
                )
                PolicyMode.Sampled(temperature)
            }
            else -> throw ConfigValidationException(
                "Invalid defaults.policy '$raw' (expected default, greedy, or sampled)"
            )
        }

    private fun parseResilience(obj: JsonObject?): ResilienceConfig {
        val base = ResilienceConfig()
        val turnTimeout = obj?.optionalLong("turn_timeout_ms") ?: base.turnTimeoutMs
        val maxRetries = obj?.optionalInt("max_retries") ?: base.maxRetries
        val cbThreshold = obj?.optionalInt("circuit_breaker_failure_threshold") ?: base.circuitBreakerFailureThreshold
        val cbOpenSeconds = obj?.optionalLong("circuit_breaker_open_seconds") ?: base.circuitBreakerOpenSeconds
        val eagerOpen = obj?.optionalBoolean("eager_session_open") ?: base.eagerSessionOpen
        val ioThreads = obj?.optionalInt("io_threads") ?: base.ioThreads

        validateRange("resilience.turn_timeout_ms", turnTimeout, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        validateRange("resilience.max_retries", maxRetries.toLong(), 0L, 5L)
        validateRange("resilience.circuit_breaker_failure_threshold", cbThreshold.toLong(), 1L, 100L)
        validateRange("resilience.circuit_breaker_open_seconds", cbOpenSeconds, 1L, 600L)
        validateRange("resilience.io_threads", ioThreads.toLong(), MIN_IO_THREADS.toLong(), MAX_IO_THREADS.toLong())

        return ResilienceConfig(
            turnTimeoutMs = turnTimeout,
            maxRetries = maxRetries,
            circuitBreakerFailureThreshold = cbThreshold,
            circuitBreakerOpenSeconds = cbOpenSeconds,
            eagerSessionOpen = eagerOpen,
            ioThreads = ioThreads
        )
    }

    private fun parseDiagnostics(obj: JsonObject?): DiagnosticsConfig {
        val base = DiagnosticsConfig()
        val logTurns = obj?.optionalBoolean("log_turn_decisions") ?: base.logTurnDecisions
        val capture = obj?.optionalBoolean("capture_protocol_transcripts") ?: base.captureProtocolTranscripts
        val maxFiles = obj?.optionalInt("max_capture_files") ?: base.maxCaptureFiles
        validateRange("diagnostics.max_capture_files", maxFiles.toLong(), 1L, MAX_CAPTURE_FILES_LIMIT.toLong())
        return DiagnosticsConfig(
            logTurnDecisions = logTurns,
            captureProtocolTranscripts = capture,
            maxCaptureFiles = maxFiles
        )
    }

    private fun writeDefaultTemplate(path: Path) {
        val parent = path.parent
        if (parent != null) {
            Files.createDirectories(parent)
        }
        val tmp = path.resolveSibling("${path.fileName}.tmp")
        Files.writeString(tmp, DEFAULT_TEMPLATE, StandardCharsets.UTF_8)
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun validateCondition(
        condition: Boolean,
        message: String
    ) {
        if (!condition) throw ConfigValidationException(message)
    }

    private fun validateRange(
        name: String,
        value: Long,
        min: Long,
        max: Long
    ) {
        validateCondition(value in min..max, "$name must be in $min..$max, got $value")
    }

    private fun JsonObject.optionalObject(key: String): JsonObject? {
        val el = get(key) ?: return null
        if (el.isJsonNull) return null
        validateCondition(el.isJsonObject, "Expected object for '$key'")
        return el.asJsonObject
    }

    private fun JsonObject.optionalString(key: String): String? = optionalPrimitive(key)?.asString

    private fun JsonObject.optionalBoolean(key: String): Boolean? {
        val el = optionalPrimitive(key) ?: return null
        validateCondition(el.isBoolean, "Expected boolean for '$key'")
        return el.asBoolean
    }

    private fun JsonObject.optionalInt(key: String): Int? {
        val el = optionalPrimitive(key) ?: return null
        validateCondition(el.isNumber, "Expected integer for '$key'")
        return el.asInt
    }

    private fun JsonObject.optionalLong(key: String): Long? {
        val el = optionalPrimitive(key) ?: return null
        validateCondition(el.isNumber, "Expected integer for '$key'")
        return el.asLong
    }

    private fun JsonObject.optionalDouble(key: String): Double? {
        val el = optionalPrimitive(key) ?: return null
        validateCondition(el.isNumber, "Expected number for '$key'")
        return el.asDouble
    }

    private fun JsonObject.optionalPrimitive(key: String): JsonPrimitive? {
        val el: JsonElement = get(key) ?: return null
        if (el.isJsonNull) return null
        validateCondition(el.isJsonPrimitive, "Expected primitive value for '$key'")
        return el.asJsonPrimitive
    }

    val DEFAULT_TEMPLATE: String =
        """
        {
          // Hexamon for Cobblemon configuration (schema v1).
          "schema_version": 1,
          "api": {
            // Base URL of the Hexamon Web server. Overridden by HEXAMON_ORIGIN env var.
            "origin": "https://hexamon.app",
            // API key (hxm_live_...). Prefer setting HEXAMON_API_KEY env var instead of storing here.
            "api_key": "",
            // Permit plain http:// for non-loopback hosts (trusted LAN/dev only).
            "allow_insecure_http": false,
            "connect_timeout_ms": 2000,
            "request_timeout_ms": 4000,
            "compress_requests": true,
            "catalog_refresh_seconds": 300
          },
          "defaults": {
            // Default model id from GET /v1/models (empty = first available model).
            "model": "hexamon-base",
            // "auto" needs exactly one matching format. If several match, set the ID here or on the trainer.
            "format": "auto",
            // Only use search modes advertised by this model. Standard play is "off".
            "search": "off",
            // Policy: "default", "greedy", or "sampled".
            "policy": "default",
            // Sampling temperature when policy = "sampled", in (0.0, 2.0].
            "temperature": 1.0,
            // Crosshair raycast reach in blocks for `/hexamon bind` without explicit selector.
            "raycast_reach_blocks": 12.0
          },
          "resilience": {
            // Hard wall-clock budget per turn before falling back to vanilla StrongBattleAI.
            "turn_timeout_ms": 6000,
            "max_retries": 2,
            "circuit_breaker_failure_threshold": 5,
            "circuit_breaker_open_seconds": 30,
            "eager_session_open": true,
            "io_threads": 4
          },
          "diagnostics": {
            "log_turn_decisions": false,
            "capture_protocol_transcripts": false,
            "max_capture_files": 25
          }
        }
        """.trimIndent() + "\n"
}
