package com.fam.app.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Request envelope, ARCHITECTURE §5.1. */
@Serializable
data class ApiRequest(
    val v: Int,
    val action: String,
    val reqId: String,
    val app: Int,
    val auth: AuthDto? = null,
    val data: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class AuthDto(val uid: String, val tok: String)

/** Response envelope. HTTP status is always 200; success/failure is in `ok`. */
@Serializable
data class Envelope(
    val ok: Boolean,
    val v: Int = 0,
    val serverTime: Long = 0,
    val data: JsonElement? = null,
    val error: ErrorBody? = null,
)

@Serializable
data class ErrorBody(val code: String, val message: String? = null)

/** `health` → data. */
@Serializable
data class HealthData(val apiVersion: Int, val appMinVersion: Int)
