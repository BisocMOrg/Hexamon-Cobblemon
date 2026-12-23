package app.hexamon.cobblemon.core.wire

import app.hexamon.cobblemon.core.domain.FormatInfo
import app.hexamon.cobblemon.core.domain.ModelInfo
import app.hexamon.cobblemon.core.domain.ModelStatus
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import app.hexamon.cobblemon.core.domain.Side
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/** The REST API uses snake_case field names and accepts protobuf enum names for side and search mode. */
object HexamonWireCodec {
    private val GSON: Gson = Gson()

    fun encodeOpenSession(request: OpenSessionRequestWire): String {
        val root = JsonObject()
        root.addProperty("model", request.model)
        root.addProperty("format", request.format)
        root.addProperty("side", request.side.protoEnumName)
        encodePolicy(request.policy)?.let { root.add("policy", it) }
        root.addProperty("search", request.search.protoEnumName)
        if (request.targetElo > 0) {
            root.addProperty("target_elo", request.targetElo)
        }
        return GSON.toJson(root)
    }

    fun decodeSession(json: String): CompletionSessionWire {
        val root = parseJsonObject(json)
        val sessionId = root.reqString("session_id")
        val side = Side.fromProtoOrKey(root.optString("side")) ?: Side.P1
        val search = SearchMode.fromWireOrKey(root.optString("search")) ?: SearchMode.OFF
        return CompletionSessionWire(
            sessionId = sessionId,
            model = root.optString("model").orEmpty(),
            format = root.optString("format").orEmpty(),
            side = side,
            idleTimeoutSeconds = root.optInt("idle_timeout_seconds") ?: 600,
            expiresAt = root.optString("expires_at").orEmpty(),
            search = search,
            targetElo = root.optInt("target_elo") ?: 0,
            creditsPerDecision = root.optInt("credits_per_decision") ?: 1
        )
    }

    fun encodeComplete(request: CompleteRequestWire): String {
        val root = JsonObject()
        root.addProperty("session_id", request.sessionId)
        root.addProperty("sequence", request.sequence)
        val linesArr = JsonArray(request.lines.size)
        for (line in request.lines) {
            linesArr.add(line)
        }
        root.add("lines", linesArr)
        if (request.topK > 0) {
            root.addProperty("top_k", request.topK)
        }
        if (!request.idempotencyKey.isNullOrBlank()) {
            root.addProperty("idempotency_key", request.idempotencyKey)
        }
        return GSON.toJson(root)
    }

    fun decodeComplete(json: String): CompleteResponseWire {
        val root = parseJsonObject(json)
        val decision = DecisionKind.fromWire(root.optString("decision"))
        val decisionDue = root.optBoolean("decision_due") ?: decision.isPlayable
        val alternatives =
            root
                .optArray("alternatives")
                ?.mapNotNull { el ->
                    if (!el.isJsonObject) return@mapNotNull null
                    val obj = el.asJsonObject
                    AlternativeWire(
                        choice = obj.optString("choice").orEmpty(),
                        probability = obj.optDouble("probability") ?: 0.0
                    )
                }.orEmpty()
        val usageObj = root.optObject("usage")
        val usage =
            UsageWire(
                lines = usageObj?.optInt("lines") ?: 0,
                decisions = usageObj?.optInt("decisions") ?: 0,
                credits = usageObj?.optInt("credits") ?: 0
            )
        return CompleteResponseWire(
            id = root.optString("id").orEmpty(),
            sessionId = root.optString("session_id").orEmpty(),
            sequence = root.optInt("sequence") ?: 0,
            decision = decision,
            decisionDue = decisionDue,
            choice = root.optString("choice").orEmpty(),
            command = root.optString("command").orEmpty(),
            alternatives = alternatives,
            valueEstimate = root.optDouble("value_estimate") ?: 0.0,
            modelDigest = root.optString("model_digest").orEmpty(),
            latencyMs = root.optInt("latency_ms") ?: 0,
            replayed = root.optBoolean("replayed") ?: false,
            usage = usage
        )
    }

    fun decodeModels(json: String): List<ModelInfo> {
        val root = parseJsonObject(json)
        val array = root.optArray("models") ?: return emptyList()
        return array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val obj = el.asJsonObject
            val id = obj.optString("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val formats = obj.optArray("format_ids")?.mapNotNull { it.asNonBlankString() }.orEmpty()
            val searchModes =
                obj
                    .optArray("search_modes")
                    ?.mapNotNull { SearchMode.fromWireOrKey(it.asNonBlankString()) }
                    ?.ifEmpty { listOf(SearchMode.OFF) }
                    ?: listOf(SearchMode.OFF)
            ModelInfo(
                id = id,
                displayName = obj.optString("display_name").orEmpty().ifBlank { id },
                descriptor = obj.optString("descriptor").orEmpty(),
                summary = obj.optString("summary").orEmpty(),
                status = ModelStatus.fromWire(obj.optString("status")),
                tier = obj.optString("tier").orEmpty(),
                formatIds = formats,
                searchModes = searchModes,
                defaultPolicy = decodePolicy(obj.optObject("default_policy")),
                portrait = obj.optString("portrait").orEmpty()
            )
        }
    }

    fun decodeFormats(json: String): List<FormatInfo> {
        val root = parseJsonObject(json)
        val array = root.optArray("formats") ?: return emptyList()
        return array.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val obj = el.asJsonObject
            val id = obj.optString("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            FormatInfo(
                id = id,
                displayName = obj.optString("display_name").orEmpty().ifBlank { id },
                generation = obj.optInt("generation") ?: 0,
                openTeamSheets = obj.optBoolean("open_team_sheets") ?: false,
                bring = obj.optInt("bring") ?: 0
            )
        }
    }

    /** Preserve the HTTP status and retry hint even when the service sends an incomplete error document. */
    fun decodeProblem(
        httpStatus: Int,
        body: String,
        retryAfterHeaderSeconds: Long?
    ): ApiProblem {
        val obj =
            try {
                if (body.isBlank()) null else parseJsonObject(body)
            } catch (_: Exception) {
                null
            }
        if (obj == null) {
            return ApiProblem(
                httpStatus = httpStatus,
                code = statusToFallbackErrorCode(httpStatus),
                title = "HTTP $httpStatus",
                detail = body.take(256).trim(),
                correlationId = "",
                retryAfterSeconds = retryAfterHeaderSeconds,
                violations = emptyList(),
                problems = emptyList()
            )
        }
        val code = problemCode(httpStatus, obj)
        val retryAfter = obj.optLong("retry_after_seconds")?.takeIf { it > 0L } ?: retryAfterHeaderSeconds
        val violations =
            obj
                .optArray("violations")
                ?.mapNotNull { el ->
                    if (!el.isJsonObject) return@mapNotNull null
                    val v = el.asJsonObject
                    FieldViolationWire(
                        field = v.optString("field").orEmpty(),
                        description = v.optString("description").orEmpty()
                    )
                }.orEmpty()
        val problems = obj.optArray("problems")?.mapNotNull { it.asNonBlankString() }.orEmpty()
        return ApiProblem(
            httpStatus = httpStatus,
            code = code,
            title = obj.optString("title").orEmpty().ifBlank { "HTTP $httpStatus" },
            detail = obj.optString("detail").orEmpty(),
            correlationId = obj.optString("correlation_id").orEmpty(),
            retryAfterSeconds = retryAfter,
            violations = violations,
            problems = problems
        )
    }

    private fun encodePolicy(policy: PolicyMode): JsonObject? =
        when (policy) {
            PolicyMode.Default -> null
            PolicyMode.Greedy -> JsonObject().apply { add("greedy", JsonObject()) }
            is PolicyMode.Sampled ->
                JsonObject().apply {
                    add("sampled", JsonObject().apply { addProperty("temperature", policy.temperature) })
                }
        }

    private fun decodePolicy(obj: JsonObject?): PolicyMode {
        if (obj == null) return PolicyMode.Default
        if (obj.has("greedy")) return PolicyMode.Greedy
        val sampled = obj.optObject("sampled")
        if (sampled != null) {
            val temp = sampled.optDouble("temperature")
            if (temp != null && temp > 0.0 && temp <= PolicyMode.MAX_TEMPERATURE) {
                return PolicyMode.Sampled(temp)
            }
        }
        return PolicyMode.Default
    }

    /** A 404 or 409 can mean several things. Only reopen a session when the error code and status agree. */
    private fun problemCode(
        httpStatus: Int,
        document: JsonObject
    ): HexamonErrorCode {
        val code = HexamonErrorCode.fromWireKey(document.optString("code"))
        val expected =
            when (code) {
                HexamonErrorCode.SESSION_NOT_FOUND -> 404
                HexamonErrorCode.SEQUENCE_MISMATCH -> 409
                HexamonErrorCode.UNKNOWN -> return statusToFallbackErrorCode(httpStatus)
                else -> return code
            }
        val reported = document.get("status")
        val matches = httpStatus == expected && (reported == null || reported == JsonPrimitive(expected))
        return if (matches) code else statusToFallbackErrorCode(httpStatus)
    }

    private fun statusToFallbackErrorCode(status: Int): HexamonErrorCode =
        when (status) {
            400 -> HexamonErrorCode.INVALID_ARGUMENT
            401 -> HexamonErrorCode.UNAUTHENTICATED
            403 -> HexamonErrorCode.PERMISSION_DENIED
            404 -> HexamonErrorCode.NOT_FOUND
            412 -> HexamonErrorCode.PRECONDITION_FAILED
            429 -> HexamonErrorCode.RATE_LIMITED
            503 -> HexamonErrorCode.UNAVAILABLE
            in 500..599 -> HexamonErrorCode.INTERNAL
            else -> HexamonErrorCode.UNKNOWN
        }
}
