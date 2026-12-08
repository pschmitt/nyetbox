package dev.pschmitt.nyetbox.data.repository

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class PendingEditSupportTest {
    private fun obj(raw: String) = Json.decodeFromString(JsonObject.serializer(), raw)

    @Test
    fun `local id references are the negative numbers, not strings or positives`() {
        val body = obj("""{"device":-5,"name":"-7","ports":[-9,3],"nested":{"rack":{"id":-11}}}""")
        assertEquals(setOf(-5, -9, -11), localIdReferences(body))
    }

    @Test
    fun `remapping rewrites only the matching numeric references`() {
        val body = obj("""{"device":-5,"name":"-5","ports":[-5,3],"nested":{"id":-5},"other":-6}""")
        val remapped = remapLocalId(body, -5, 42)
        assertEquals(
            obj("""{"device":42,"name":"-5","ports":[42,3],"nested":{"id":42},"other":-6}"""),
            remapped,
        )
    }

    @Test
    fun `a patch is applied when relations, choices and numbers match the server copy`() {
        val server =
            obj(
                """{"name":"x","site":{"id":3,"name":"hq"},"status":{"value":"active","label":"Active"},
                   "u_height":"2.00","tags":[{"id":1},{"id":2}],"custom_fields":{"a":"b","c":null}}"""
            )
        val patch =
            obj(
                """{"name":"x","site":3,"status":"active","u_height":2,"tags":[2,1],
                   "custom_fields":{"a":"b"}}"""
            )
        assertTrue(patchApplied(patch, server))
        assertFalse(patchApplied(obj("""{"site":4}"""), server))
        assertFalse(patchApplied(obj("""{"status":"offline"}"""), server))
        assertFalse(patchApplied(obj("""{"tags":[1]}"""), server))
    }

    @Test
    fun `an empty patch is never considered applied`() {
        assertFalse(patchApplied(JsonObject(emptyMap()), obj("""{"name":"x"}""")))
    }

    @Test
    fun `create identity needs an identifying text field and verifies candidates`() {
        assertNull(createIdentity(obj("""{"device":4}""")))
        val identity = createIdentity(obj("""{"name":"eth0","device":4,"description":"d"}"""))!!
        assertEquals(mapOf("name" to "eth0"), identity.fields)
        assertEquals(mapOf("device" to 4), identity.relations)
        assertEquals("4", identity.queryParams()["device_id"])
        assertEquals("eth0", identity.queryParams()["name"])

        val match = obj("""{"id":9,"name":"eth0","device":{"id":4}}""")
        val otherDevice = obj("""{"id":8,"name":"eth0","device":{"id":5}}""")
        val otherName = obj("""{"id":7,"name":"eth1","device":{"id":4}}""")
        assertEquals(match, findCreateMatch(identity, listOf(otherName, otherDevice, match)))
        // Ambiguous or empty results never pick a winner.
        assertNull(findCreateMatch(identity, listOf(match, match)))
        assertNull(findCreateMatch(identity, listOf(otherName, otherDevice)))
    }

    @Test
    fun `http errors describe status and a bounded body excerpt`() {
        val long = "x".repeat(1000)
        val error =
            HttpException(
                Response.error<JsonObject>(
                    400,
                    """{"name":
                    ["$long"]}"""
                        .toResponseBody("application/json".toMediaType()),
                )
            )
        val message = error.describe()
        assertTrue(message.startsWith("HTTP 400: {\"name\": [\"xxx"))
        assertTrue(message.length < 330)
    }
}
