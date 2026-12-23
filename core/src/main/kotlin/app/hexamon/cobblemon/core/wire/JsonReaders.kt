package app.hexamon.cobblemon.core.wire

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal fun parseJsonObject(json: String): JsonObject {
    val parsed = JsonParser.parseString(json)
    require(parsed.isJsonObject) { "Expected JSON object in API response" }
    return parsed.asJsonObject
}

internal fun JsonObject.reqString(key: String): String {
    val value = optString(key)
    require(!value.isNullOrBlank()) { "Missing required field '$key' in API response" }
    return value
}

internal fun JsonObject.optString(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString

internal fun JsonObject.optInt(key: String): Int? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

internal fun JsonObject.optLong(key: String): Long? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong

internal fun JsonObject.optDouble(key: String): Double? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

internal fun JsonObject.optBoolean(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

internal fun JsonObject.optObject(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

internal fun JsonObject.optArray(key: String): JsonArray? = get(key)?.takeIf { it.isJsonArray }?.asJsonArray

internal fun JsonElement.asNonBlankString(): String? = takeIf { isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
