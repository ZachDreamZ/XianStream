package mihon.core.common.extensions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

val JsonObjectEmpty = JsonObject(emptyMap())

val JsonObjectEmptyBytes = byteArrayOf(0x7B, 0x7D)

val JsonObject.Companion.EMPTY: JsonObject
    inline get() = JsonObjectEmpty

fun JsonObject.toByteArray(): ByteArray =
    if (isEmpty()) byteArrayOf(0x7B, 0x7D) else toString().encodeToByteArray()

fun ByteArray.toJsonObject(): JsonObject =
    if (size == 2 && this[0] == 0x7B.toByte() && this[1] == 0x7D.toByte()) {
        JsonObjectEmpty
    } else {
        Json.decodeFromString<JsonObject>(decodeToString())
    }
