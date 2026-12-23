package app.hexamon.cobblemon.core.e2e

import app.hexamon.cobblemon.core.client.HexamonApiClient
import app.hexamon.cobblemon.core.client.JdkHexamonApiClient
import app.hexamon.cobblemon.core.config.ApiConfig
import app.hexamon.cobblemon.core.domain.SecretString
import app.hexamon.cobblemon.core.wire.CompletionSessionWire
import app.hexamon.cobblemon.core.wire.OpenSessionRequestWire
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** The tests inspect the requests received here, after the real HTTP client has encoded them. */
internal class LoopbackBattleApi : AutoCloseable {
    data class Completion(
        val body: JsonObject,
        val compressed: Boolean,
        val receivedAt: Long = System.nanoTime()
    ) {
        val lines = body.getAsJsonArray("lines").map { it.asString }
        val session = body["session_id"].asString
        val sequence = body["sequence"].asInt

        fun decision(
            choice: String = "move 1 2, move 2 1",
            due: Boolean = true
        ): Response =
            Response(
                """
                {"session_id":"$session","sequence":$sequence,"decision":"DECISION_ACTION",
                 "decision_due":$due,"choice":"$choice","value_estimate":0.375,"latency_ms":12}
                """.trimIndent()
            )
    }

    data class Response(
        val body: String,
        val status: Int = 200,
        val retryAfter: Int? = null
    )

    val sessions = CopyOnWriteArrayList<JsonObject>()
    val completions = CopyOnWriteArrayList<Completion>()
    val deleted = CopyOnWriteArrayList<String>()
    val firstDeletion = CompletableFuture<String>()
    val openReplies = ConcurrentLinkedQueue<() -> Response>()
    val deleteReplies = ConcurrentLinkedQueue<() -> Response>()
    val replies = ConcurrentLinkedQueue<(Completion) -> Response>()

    /**
     * Our test server handles one request at a time. To tell whether the client actually waited
     * for DELETE to finish before opening another session, we record both events on the client.
     */
    class SessionTrace(
        private val http: HexamonApiClient
    ) : HexamonApiClient by http {
        val events = CopyOnWriteArrayList<String>()
        val firstDeleteHandled = CompletableFuture<Unit>()

        override fun openSession(request: OpenSessionRequestWire): CompletableFuture<CompletionSessionWire> {
            events.add("open")
            return http.openSession(request)
        }

        override fun closeSession(sessionId: String): CompletableFuture<Unit> {
            events.add("delete $sessionId")
            val result = CompletableFuture<Unit>()
            http.closeSession(sessionId).whenComplete { _, failure ->
                if (failure == null) {
                    events.add("deleted $sessionId")
                    result.complete(Unit)
                } else {
                    events.add("failed $sessionId")
                    result.completeExceptionally(failure)
                }
                // Complete after the controller's synchronous continuations had a chance to submit a replay.
                firstDeleteHandled.complete(Unit)
            }
            return result
        }
    }

    private val failures = AtomicReference<Exception?>()
    private val serverPool = Executors.newSingleThreadExecutor()
    private val clientPool = Executors.newFixedThreadPool(3)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val origin = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = serverPool
        server.createContext("/") { exchange ->
            exchange.use {
                try {
                    respond(it, dispatch(it))
                } catch (failure: Exception) {
                    failures.compareAndSet(null, failure)
                }
            }
        }
        server.start()
    }

    fun client(key: SecretString = SecretString.of(TEST_KEY)): JdkHexamonApiClient =
        JdkHexamonApiClient(
            ApiConfig(origin = origin, apiKey = key, requestTimeoutMs = 15_000, compressRequests = true),
            "hexamon-integration-test",
            clientPool
        )

    private fun dispatch(exchange: HttpExchange): Response {
        val method = exchange.requestMethod
        val path = exchange.requestURI.path
        if (path.startsWith("/v1/battle/")) {
            check(exchange.requestHeaders.getFirst("Authorization") == "Bearer $TEST_KEY") {
                "Missing or incorrect test authorization"
            }
        }
        return when {
            method == "GET" && path == "/v1/models" -> Response(MODELS)
            method == "GET" && path == "/v1/formats" -> Response(FORMATS)
            method == "POST" && path == "/v1/battle/sessions" -> {
                sessions.add(decode(exchange))
                openReplies.poll()?.invoke()
                    ?: Response("""{"session_id":"session-${sessions.size}","side":"SIDE_P2"}""")
            }
            method == "POST" && path == "/v1/battle/completions" -> {
                val call = Completion(decode(exchange), compressed(exchange))
                completions.add(call)
                replies.poll()?.invoke(call) ?: call.decision()
            }
            method == "DELETE" && path.startsWith("/v1/battle/sessions/") -> {
                val id = path.substringAfterLast('/')
                deleted.add(id)
                firstDeletion.complete(id)
                deleteReplies.poll()?.invoke() ?: Response("{}", 204)
            }
            else -> error("Unexpected request $method $path")
        }
    }

    private fun compressed(exchange: HttpExchange): Boolean =
        exchange.requestHeaders.getFirst("Content-Encoding") == "gzip"

    private fun decode(exchange: HttpExchange): JsonObject {
        val stream = if (compressed(exchange)) GZIPInputStream(exchange.requestBody) else exchange.requestBody
        return stream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
    }

    private fun respond(
        exchange: HttpExchange,
        reply: Response
    ) {
        if (reply.status == 204) {
            exchange.sendResponseHeaders(204, -1)
            return
        }
        val headers = exchange.responseHeaders
        headers.set("Content-Type", if (reply.status >= 400) "application/problem+json" else "application/json")
        headers.set("Content-Encoding", "gzip")
        headers.set("RateLimit-Limit", "60")
        headers.set("RateLimit-Remaining", "46")
        reply.retryAfter?.let { headers.set("Retry-After", it.toString()) }
        val buffer = ByteArrayOutputStream()
        GZIPOutputStream(buffer).use { it.write(reply.body.toByteArray()) }
        exchange.sendResponseHeaders(reply.status, buffer.size().toLong())
        buffer.writeTo(exchange.responseBody)
    }

    override fun close() {
        server.stop(0)
        serverPool.shutdownNow()
        clientPool.shutdownNow()
        failures.get()?.let { throw AssertionError("Loopback battle API failed", it) }
    }

    companion object {
        const val TEST_KEY = "loopback-only"
        private const val MODELS = """
            {"models":[
              {"id":"offline","status":"MODEL_STATUS_OFFLINE","format_ids":["gen9doublesou"]},
              {"id":"focus","status":"MODEL_STATUS_AVAILABLE","display_name":"Focus",
               "format_ids":["gen8doublesou","gen9doublesou"],
               "search_modes":["SEARCH_MODE_OFF","SEARCH_MODE_FULL"]}
            ]}
        """
        private const val FORMATS = """
            {"formats":[
              {"id":"gen8doublesou","generation":8,"bring":6},
              {"id":"gen9doublesou","generation":9,"bring":6},
              {"id":"gen9vgc-unavailable","generation":9,"bring":6}
            ]}
        """
    }
}
