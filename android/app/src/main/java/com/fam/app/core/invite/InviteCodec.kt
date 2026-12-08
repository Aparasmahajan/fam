package com.fam.app.core.invite

import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where to join: the backend endpoint + the 6-char invite code. */
data class Invite(val endpoint: String, val code: String)

/**
 * Invite strings (GRP-03, ARCHITECTURE §9.1): `FAM1.` + base64url(JSON {"e": endpoint, "c": code}).
 * The QR code holds the same string. A bare 6-char code means the default endpoint. Pure; unit-tested.
 */
object InviteCodec {
    private const val PREFIX = "FAM1."
    private val CODE_CHARS = Regex("^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$")
    private val EMBEDDED = Regex("FAM1\\.[A-Za-z0-9_-]+")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Payload(val e: String, val c: String)

    fun encode(invite: Invite): String {
        val body = json.encodeToString(Payload.serializer(), Payload(invite.endpoint, invite.code))
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray(Charsets.UTF_8))
    }

    /** Same normalization as the backend: case-insensitive, spaces and dashes ignored. "" if malformed. */
    fun normalizeCode(raw: String): String {
        val c = raw.uppercase().replace(Regex("[\\s-]"), "")
        return if (CODE_CHARS.matches(c)) c else ""
    }

    /**
     * Accepts an invite string (also inside a longer message, e.g. pasted from WhatsApp) or a bare code.
     * Returns null if nothing usable is found, or if a bare code is given without a default endpoint.
     */
    fun parse(input: String, defaultEndpoint: String): Invite? {
        EMBEDDED.find(input)?.let { return decode(it.value) }
        val code = normalizeCode(input.trim())
        return if (code.isNotEmpty() && defaultEndpoint.isNotBlank()) Invite(defaultEndpoint, code) else null
    }

    /** True if the text carries an invite string (used for clipboard detection). */
    fun containsInvite(text: String): Boolean = EMBEDDED.containsMatchIn(text)

    private fun decode(s: String): Invite? = runCatching {
        val body = String(Base64.getUrlDecoder().decode(s.removePrefix(PREFIX)), Charsets.UTF_8)
        val p = json.decodeFromString(Payload.serializer(), body)
        val code = normalizeCode(p.c)
        if (code.isEmpty() || !p.e.startsWith("https://")) null else Invite(p.e, code)
    }.getOrNull()
}
