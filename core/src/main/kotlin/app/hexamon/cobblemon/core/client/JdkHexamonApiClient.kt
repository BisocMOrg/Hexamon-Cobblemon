package app.hexamon.cobblemon.core.client

import app.hexamon.cobblemon.core.config.ApiConfig
import app.hexamon.cobblemon.core.config.OriginPolicyResult
import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.wire.CompleteRequestWire
import app.hexamon.cobblemon.core.wire.CompleteResponseWire
import app.hexamon.cobblemon.core.wire.CompletionSessionWire
import app.hexamon.cobblemon.core.wire.HexamonWireCodec
import app.hexamon.cobblemon.core.wire.OpenSessionRequestWire
import app.hexamon.cobblemon.core.wire.RateLimitSnapshot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpHeaders
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * When a key is configured, we include it even on catalog requests. Redirects are disabled so
 * a response can't send the key to a different host.
 */
class JdkHexamonApiClient(
    private val config: ApiConfig,
    private val userAgent: String,
    ioExecutor: Executor,
    private val clock: Clock = Clock.systemUTC()
) : HexamonApiClient {
    private val origin: String = config.normalizedOrigin
    private val requestTimeout: Duration = Duration.ofMillis(config.requestTimeoutMs)
    private val rateLimitRef: AtomicReference<RateLimitSnapshot?> = AtomicReference(null)
    private val httpClient: HttpClient

    init {
        when (val policy = config.validateOriginPolicy()) {
            is OriginPolicyResult.Invalid -> throw IllegalArgumentException(policy.reason)
            is OriginPolicyResult.Valid -> Unit
        }
        httpClient =
            HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofMillis(config.connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .executor(ioExecutor)
                .build()
    }

    override fun listModels(): CompletableFuture<List<ModelInfo>> =
        send(method = "GET", path = PATH_MODELS, jsonBody = null, requireApiKey = false)
            .thenApply { HexamonWireCodec.decodeModels(it) }

    override fun listFormats(): CompletableFuture<List<FormatInfo>> =
        send(method = "GET", path = PATH_FORMATS, jsonBody = null, requireApiKey = false)
            .thenApply { HexamonWireCodec.decodeFormats(it) }

    override fun openSession(request: OpenSessionRequestWire): CompletableFuture<CompletionSessionWire> {
        val body = HexamonWireCodec.encodeOpenSession(request)
        return send(method = "POST", path = PATH_SESSIONS, jsonBody = body, requireApiKey = true)
            .thenApply { HexamonWireCodec.decodeSession(it) }
    }

    override fun complete(request: CompleteRequestWire): CompletableFuture<CompleteResponseWire> {
        val body = HexamonWireCodec.encodeComplete(request)
        return send(method = "POST", path = PATH_COMPLETIONS, jsonBody = body, requireApiKey = true)
            .thenApply { HexamonWireCodec.decodeComplete(it) }
    }

    override fun closeSession(sessionId: String): CompletableFuture<Unit> {
        val encodedId = URLEncoder.encode(sessionId, StandardCharsets.UTF_8)
        return send(method = "DELETE", path = "$PATH_SESSIONS/$encodedId", jsonBody = null, requireApiKey = true)
            .thenApply { Unit }
    }

    /** Call after closing battle sessions, while the HTTP executor is still running. */
    fun shutdown() = httpClient.shutdownNow()

    override fun lastRateLimit(): RateLimitSnapshot? = rateLimitRef.get()

    private fun send(
        method: String,
        path: String,
        jsonBody: String?,
        requireApiKey: Boolean
    ): CompletableFuture<String> {
        if (requireApiKey && config.apiKey.isEmpty()) {
            val problem =
                HexamonWireCodec.decodeProblem(
                    httpStatus = 401,
                    body = """{"code":"unauthenticated","detail":"No Hexamon API key configured."}""",
                    retryAfterHeaderSeconds = null
                )
            return CompletableFuture.failedFuture(HexamonApiException(problem))
        }

        val builder =
            HttpRequest
                .newBuilder()
                .uri(URI.create("$origin$path"))
                .timeout(requestTimeout)
                .header("Accept", "application/json")
                .header("Accept-Encoding", "gzip")
                .header("User-Agent", userAgent)

        if (config.apiKey.isNotEmpty()) {
            builder.header("Authorization", "Bearer ${config.apiKey.exposeForAuthHeader()}")
        }

        if (jsonBody != null) {
            val rawBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
            builder.header("Content-Type", "application/json")
            if (config.compressRequests && rawBytes.size >= GZIP_MIN_BYTES) {
                builder.header("Content-Encoding", "gzip")
                builder.method(method, HttpRequest.BodyPublishers.ofByteArray(gzip(rawBytes)))
            } else {
                builder.method(method, HttpRequest.BodyPublishers.ofByteArray(rawBytes))
            }
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody())
        }

        return exchange(builder.build()).thenApply { response ->
            updateRateLimit(response.headers())
            val decodedBody = decodeBody(response.body(), response.headers())
            if (response.statusCode() !in 200..299) {
                val retryHeader = parseRetryAfterHeader(response.headers())
                val problem =
                    HexamonWireCodec.decodeProblem(
                        httpStatus = response.statusCode(),
                        body = decodedBody,
                        retryAfterHeaderSeconds = retryHeader
                    )
                throw HexamonApiException(problem)
            }
            decodedBody
        }
    }

    /**
     * On Java 21 the request timer can stop when the headers arrive. If the body stalls, the copy
     * times out and we can still cancel the original HTTP request.
     */
    private fun exchange(request: HttpRequest): CompletableFuture<HttpResponse<ByteArray>> {
        val transport = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray())
        return transport
            .copy()
            .orTimeout(requestTimeout.toMillis(), TimeUnit.MILLISECONDS)
            .whenComplete { _, failure ->
                if (failure is TimeoutException) transport.cancel(true)
            }
    }

    private fun updateRateLimit(headers: HttpHeaders) {
        val limit =
            headers
                .firstValue("ratelimit-limit")
                .orElse(null)
                ?.trim()
                ?.toIntOrNull()
        val remaining =
            headers
                .firstValue("ratelimit-remaining")
                .orElse(null)
                ?.trim()
                ?.toIntOrNull()
        val reset =
            headers
                .firstValue("ratelimit-reset")
                .orElse(null)
                ?.trim()
                ?.toLongOrNull()
        if (limit != null || remaining != null || reset != null) {
            rateLimitRef.set(
                RateLimitSnapshot(
                    limit = limit,
                    remaining = remaining,
                    resetSeconds = reset,
                    observedAtEpochMillis = clock.millis()
                )
            )
        }
    }

    private fun parseRetryAfterHeader(headers: HttpHeaders): Long? =
        headers
            .firstValue("retry-after")
            .orElse(null)
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { it > 0L }

    private fun decodeBody(
        bytes: ByteArray,
        headers: HttpHeaders
    ): String {
        if (bytes.isEmpty()) return ""
        val encoding = headers.firstValue("content-encoding").orElse("").lowercase(Locale.ROOT)
        val plain = if (encoding.contains("gzip")) gunzip(bytes) else bytes
        return String(plain, StandardCharsets.UTF_8)
    }

    private fun gzip(raw: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(raw.size)
        GZIPOutputStream(out).use { it.write(raw) }
        return out.toByteArray()
    }

    private fun gunzip(compressed: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(compressed)).use { it.readBytes() }

    companion object {
        const val PATH_MODELS: String = "/v1/models"
        const val PATH_FORMATS: String = "/v1/formats"
        const val PATH_SESSIONS: String = "/v1/battle/sessions"
        const val PATH_COMPLETIONS: String = "/v1/battle/completions"
        private const val GZIP_MIN_BYTES: Int = 512
    }
}
