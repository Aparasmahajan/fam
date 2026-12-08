package com.fam.app.core.network

import com.fam.app.data.toEntity
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Responses captured from the real backend code (run in backend/apps-script/test/gas.js), tokens shortened.
 * If the backend changes a field, re-capture and these tests show what the client must follow.
 */
class ContractTest {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private fun <T> ok(raw: String, ser: KSerializer<T>): T {
        val r = EnvelopeDecoder.decode(json.decodeFromString(Envelope.serializer(), raw), json, ser)
        assertTrue("expected success, got $r", r is ApiResult.Success)
        return (r as ApiResult.Success).data
    }

    @Test
    fun createGroup() {
        val d = ok(CREATE, CreateGroupRes.serializer())
        assertEquals("u_as9nxkaokz5h", d.user!!.uid)
        assertEquals("admin", d.group.myRole)
        assertEquals("G2KGJP", d.inviteCode)
        assertEquals(1796810400000, d.inviteExpires)
        assertFalse(d.group.settings.placesAdminOnly)
    }

    @Test
    fun joinGroup() {
        val d = ok(JOIN, JoinGroupRes.serializer())
        assertEquals(2, d.members.size)
        assertEquals("+91 98765 43210", d.members[0].phone)
        assertEquals("#1E88E5", d.members[1].color)
        assertTrue(d.latest.isEmpty())
    }

    @Test
    fun pushLocations() {
        val d = ok(PUSH, PushLocationsRes.serializer())
        assertEquals(1, d.accepted)
        assertEquals(1, d.dropped)
        assertEquals(1796637599000, d.latestTs)
        assertFalse(d.paused)
        assertNull(d.boostUntil)
    }

    @Test
    fun groupStateAndMapping() {
        val d = ok(STATE, GroupStateRes.serializer())
        val l = d.latest.single()
        assertEquals(28.6139, l.lat!!, 0.0)
        assertNull(l.alt)
        assertEquals(80, l.bat)
        assertEquals("WALKING", l.act)
        assertEquals("JOIN", d.events.single().type)
        assertEquals("Bala", d.events.single().payload["name"]!!.jsonPrimitive.content)
        assertTrue(d.places!!.isEmpty())
        assertNull(d.avatars)

        val e = l.toEntity("g_ffwqd6balz")!!
        assertEquals("u_as9nxkaokz5h", e.userId)
        assertTrue(e.chg)
        assertNull(l.copy(lat = null).toEntity("g")) // no plaintext coordinates → not on the map

        val g = d.group.toEntity("https://x/exec", previous = null, mySharing = true, joinedAt = 5)
        assertEquals("member", g.myRole)
        assertEquals(5, g.joinedAt)
    }

    @Test
    fun errorEnvelope() {
        val r = EnvelopeDecoder.decode(json.decodeFromString(Envelope.serializer(), ERROR), json, JoinGroupRes.serializer())
        assertEquals(ErrorCode.INVITE_INVALID, (r as ApiResult.Failure).error.code)
    }

    @Test
    fun requestsOmitUnsetOptionalFields() {
        val state = json.encodeToJsonElement(GroupStateReq.serializer(), GroupStateReq("g_1")).jsonObject
        assertFalse("placesVersion" in state) // absent → the server sends places
        assertEquals("0", state["sinceEvent"]!!.jsonPrimitive.content)

        val create = json.encodeToJsonElement(CreateGroupReq.serializer(), CreateGroupReq("Family")).jsonObject
        assertEquals(setOf("name"), create.keys)

        val sharing = json.encodeToJsonElement(SetSharingReq.serializer(), SetSharingReq(pausedUntil = 0)).jsonObject
        assertEquals(setOf("pausedUntil"), sharing.keys)

        val point = json.encodeToJsonElement(PointDto.serializer(), PointDto(1, 2.0, 3.0, 4.0, h = true)).jsonObject
        assertFalse("spd" in point)
        assertEquals("true", point["h"]!!.jsonPrimitive.content)
    }

    private companion object {
        const val CREATE = """{"ok":true,"v":1,"serverTime":1796637600000,"data":{"user":{"uid":"u_as9nxkaokz5h","tok":"tok-a"},"group":{"groupId":"g_ffwqd6balz","name":"Family","inviteCode":"G2KGJP","inviteExpires":1796810400000,"placesVersion":0,"settings":{"placesAdminOnly":false,"e2e":false},"createdAt":1796637600000,"myRole":"admin"},"inviteCode":"G2KGJP","inviteExpires":1796810400000}}"""
        const val JOIN = """{"ok":true,"v":1,"serverTime":1796637600000,"data":{"user":{"uid":"u_bto1ht53b1qk","tok":"tok-b"},"group":{"groupId":"g_ffwqd6balz","name":"Family","inviteCode":"G2KGJP","inviteExpires":1796810400000,"placesVersion":0,"settings":{"placesAdminOnly":false,"e2e":false},"createdAt":1796637600000,"myRole":"member"},"members":[{"userId":"u_as9nxkaokz5h","name":"Asha","role":"admin","color":"#E53935","sharing":true,"paused":false,"avatarHash":"","phone":"+91 98765 43210","joinedAt":1796637600000,"lastSeen":1796637600000},{"userId":"u_bto1ht53b1qk","name":"Bala","role":"member","color":"#1E88E5","sharing":true,"paused":false,"avatarHash":"","phone":"","joinedAt":1796637600000,"lastSeen":1796637600000}],"latest":[],"places":[],"placesVersion":0}}"""
        const val PUSH = """{"ok":true,"v":1,"serverTime":1796637600000,"data":{"accepted":1,"dropped":1,"latestTs":1796637599000}}"""
        const val STATE = """{"ok":true,"v":1,"serverTime":1796637600000,"data":{"group":{"groupId":"g_ffwqd6balz","name":"Family","inviteCode":"G2KGJP","inviteExpires":1796810400000,"placesVersion":0,"settings":{"placesAdminOnly":false,"e2e":false},"createdAt":1796637600000,"myRole":"member"},"members":[{"userId":"u_as9nxkaokz5h","name":"Asha","role":"admin","color":"#E53935","sharing":true,"paused":false,"avatarHash":"","phone":"+91 98765 43210","joinedAt":1796637600000,"lastSeen":1796637600000},{"userId":"u_bto1ht53b1qk","name":"Bala","role":"member","color":"#1E88E5","sharing":true,"paused":false,"avatarHash":"","phone":"","joinedAt":1796637600000,"lastSeen":1796637600000}],"latest":[{"userId":"u_as9nxkaokz5h","ts":1796637599000,"lat":28.6139,"lng":77.209,"acc":12,"spd":1.2,"brg":90,"alt":null,"bat":80,"chg":true,"act":"WALKING","net":"CELL","updatedAt":1796637600000}],"events":[{"eventId":"e_nvxxzs777t","userId":"u_bto1ht53b1qk","type":"JOIN","placeId":null,"ts":1796637600000,"serverTs":1796637600000,"payload":{"name":"Bala"}}],"places":[],"placesVersion":0}}"""
        const val ERROR = """{"ok":false,"v":1,"serverTime":1796637600000,"error":{"code":"INVITE_INVALID","message":"INVITE_INVALID"}}"""
    }
}
