package mihon.core.common.extensions

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class JsonObjectTest {

    @Test
    fun `empty JsonObject conversions reuse shared empty constants`() {
        val decoded = byteArrayOf(0x7B, 0x7D).toJsonObject()
        assertSame(JsonObjectEmpty, decoded)
        assertSame(JsonObjectEmptyBytes, JsonObjectEmpty.toByteArray())

        val nonEmpty = JsonObject(mapOf("ep" to JsonPrimitive(1)))
        val encoded = nonEmpty.toByteArray()
        assertArrayEquals("""{"ep":1}""".encodeToByteArray(), encoded)
        assertEquals(nonEmpty, encoded.toJsonObject())
    }
}
