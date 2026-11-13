package com.rk.betanalyst.data.remote

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Lenient JSON for provider responses. */
internal val ProviderJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/** Decodes each array element independently so one malformed item does not drop the whole list. */
internal fun <T> decodeList(el: JsonElement?, ser: KSerializer<T>): List<T> {
    if (el !is JsonArray) return emptyList()
    return el.mapNotNull { item -> runCatching { ProviderJson.decodeFromJsonElement(ser, item) }.getOrNull() }
}

internal fun <T> decodeOne(el: JsonElement?, ser: KSerializer<T>): T? {
    if (el == null || el is JsonNull) return null
    return runCatching { ProviderJson.decodeFromJsonElement(ser, el) }.getOrNull()
}

internal fun JsonElement?.textOrNull(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.content
}

/** Number from a JSON number or numeric string ("1.85", "45%"); null otherwise. */
internal fun JsonElement?.numberOrNull(): Double? =
    textOrNull()?.trim()?.removeSuffix("%")?.trim()?.toDoubleOrNull()
