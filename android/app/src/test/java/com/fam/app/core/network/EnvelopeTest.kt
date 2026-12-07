package com.fam.app.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses the exact JSON the backend's Main.js produces, so a contract drift fails here. */
class EnvelopeTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private fun decode(raw: String) =
        EnvelopeDecoder.decode(json.decodeFromString(Envelope.serializer(), raw), json, HealthData.serializer())

    @Test
    fun healthSuccess() {
        val r = decode("""{"ok":true,"v":1,"serverTime":1764230400000,"data":{"apiVersion":1,"appMinVersion":3}}""")
        assertEquals(ApiResult.Success(HealthData(1, 3), 1764230400000), r)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val r = decode("""{"ok":true,"v":2,"serverTime":1,"extra":true,"data":{"apiVersion":2,"appMinVersion":1,"new":"x"}}""")
        assertTrue(r is ApiResult.Success)
    }

    @Test
    fun errorEnvelopeMapsCode() {
        val r = decode("""{"ok":false,"v":1,"serverTime":1,"error":{"code":"UPGRADE_REQUIRED","message":"UPGRADE_REQUIRED"}}""")
        assertEquals(ApiResult.Failure(FamError(ErrorCode.UPGRADE_REQUIRED, "UPGRADE_REQUIRED")), r)
    }

    @Test
    fun successWithWrongDataShapeIsMalformed() {
        val r = decode("""{"ok":true,"v":1,"serverTime":1,"data":{"something":"else"}}""")
        assertTrue(r is ApiResult.Failure && r.error.code == ErrorCode.MALFORMED_RESPONSE)
    }

    @Test
    fun requestOmitsNullAuthAndAlwaysSendsData() {
        val req = ApiRequest(v = 1, action = "health", reqId = "r1", app = 7)
        val obj = json.encodeToJsonElement(ApiRequest.serializer(), req).jsonObject
        assertFalse("auth" in obj)
        assertEquals(JsonObject(emptyMap()), obj["data"])
        assertEquals(JsonPrimitive("health"), obj["action"])
    }

    @Test
    fun requestIncludesAuthWhenPresent() {
        val req = ApiRequest(v = 1, action = "x", reqId = "r", app = 1, auth = AuthDto("u_1", "t"))
        val obj = json.encodeToJsonElement(ApiRequest.serializer(), req).jsonObject
        assertEquals(JsonPrimitive("u_1"), obj["auth"]!!.jsonObject["uid"])
    }

    @Test
    fun endpointValidation() {
        assertTrue(Endpoints.isValid("https://script.google.com/macros/s/abc/exec"))
        assertFalse(Endpoints.isValid(""))
        assertFalse(Endpoints.isValid("https://"))
        assertFalse(Endpoints.isValid("http://script.google.com/macros/s/abc/exec"))
        assertFalse(Endpoints.isValid("https://script.google.com/macros/s/a bc/exec"))
    }
}
