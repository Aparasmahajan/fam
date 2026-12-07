package com.fam.app.core.util

import java.security.SecureRandom
import java.util.UUID
import javax.inject.Inject

/** All time comes from here so tests can control it (ARCHITECTURE §6.3). UTC epoch ms. */
interface Clock {
    fun now(): Long
}

class SystemClock @Inject constructor() : Clock {
    override fun now(): Long = System.currentTimeMillis()
}

/** All IDs come from here so tests can control them. */
interface Ids {
    /** UUID for request logging/idempotency. */
    fun reqId(): String

    /** Client-generated event id: `e_` + 10 chars (used for dedupe, Phase 2). */
    fun eventId(): String
}

class RandomIds @Inject constructor() : Ids {
    private val random = SecureRandom()

    override fun reqId(): String = UUID.randomUUID().toString()

    override fun eventId(): String = "e_" + (1..10).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

    private companion object {
        const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
    }
}
