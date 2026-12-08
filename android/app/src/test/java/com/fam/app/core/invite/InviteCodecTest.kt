package com.fam.app.core.invite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteCodecTest {
    private val endpoint = "https://script.google.com/macros/s/abc/exec"
    private val def = "https://default.example/exec"

    @Test
    fun roundTrip() {
        val s = InviteCodec.encode(Invite(endpoint, "AB3K7Q"))
        assertTrue(s.startsWith("FAM1."))
        assertFalse(s.contains('=') || s.contains('+') || s.contains('/'))
        assertEquals(Invite(endpoint, "AB3K7Q"), InviteCodec.parse(s, def))
    }

    @Test
    fun findsTheInviteInsideAMessage() {
        val s = InviteCodec.encode(Invite(endpoint, "AB3K7Q"))
        val msg = "Join \"Family\" on Fam: enter AB3K7Q (or paste this whole message).\n\n$s"
        assertTrue(InviteCodec.containsInvite(msg))
        assertEquals(Invite(endpoint, "AB3K7Q"), InviteCodec.parse(msg, def))
    }

    @Test
    fun bareCodeUsesTheDefaultEndpoint() {
        assertEquals(Invite(def, "AB3K7Q"), InviteCodec.parse(" ab3-k7q ", def))
        assertNull(InviteCodec.parse("AB3K7Q", ""))
    }

    @Test
    fun normalizeMatchesTheBackend() {
        assertEquals("AB3K7Q", InviteCodec.normalizeCode("ab3 k7q"))
        assertEquals("", InviteCodec.normalizeCode("AB3K7O")) // O is ambiguous
        assertEquals("", InviteCodec.normalizeCode("AB3K71")) // 1 is ambiguous
        assertEquals("", InviteCodec.normalizeCode("ABC"))
    }

    @Test
    fun rejectsGarbageAndNonHttps() {
        assertNull(InviteCodec.parse("FAM1.%%%", def))
        assertNull(InviteCodec.parse("hello", def))
        val http = InviteCodec.encode(Invite("http://evil.example/exec", "AB3K7Q"))
        assertNull(InviteCodec.parse(http, def))
    }
}
