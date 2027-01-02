package mihon.core.common.extensions

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class JsonObjectTest {
    @Test
    fun `empty memo encodings remain independent mutable arrays`() {
        val first = JsonObjectEmpty.toByteArray()
        val second = JsonObjectEmpty.toByteArray()
        assertNotSame(first, second)
        first[0] = 0
        assertArrayEquals(byteArrayOf(0x7B, 0x7D), second)
        assertArrayEquals(byteArrayOf(0x7B, 0x7D), JsonObjectEmpty.toByteArray())
        assertSame(JsonObjectEmpty, second.toJsonObject())
    }

    @Test
    fun `nonempty JSON still round trips`() {
        val input = JsonObject(mapOf("ep" to JsonPrimitive(1)))
        assertEquals(input, input.toByteArray().toJsonObject())
        assertEquals(JsonObjectEmpty, " { } ".encodeToByteArray().toJsonObject())
    }
}
