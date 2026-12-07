package com.fam.app.core.network

import java.io.IOException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import retrofit2.HttpException

object ErrorMapper {

    /** Server error code string → typed error. Unknown or client-only codes → UNKNOWN. */
    fun fromCode(code: String?, message: String?): FamError {
        val known = ErrorCode.entries.firstOrNull { it.fromServer && it.name == code }
        return if (known != null) FamError(known, message) else FamError(ErrorCode.UNKNOWN, message ?: code)
    }

    /** Exception thrown during the HTTP call → typed error. */
    fun fromThrowable(t: Throwable): FamError = when (t) {
        is SerializationException -> FamError(ErrorCode.MALFORMED_RESPONSE, MALFORMED_HINT)
        is HttpException -> when (t.code()) {
            429 -> FamError(ErrorCode.RATE_LIMITED, "HTTP 429")
            in 500..599 -> FamError(ErrorCode.INTERNAL, "HTTP ${t.code()}")
            else -> FamError(ErrorCode.UNKNOWN, "HTTP ${t.code()}")
        }
        is IOException -> FamError(ErrorCode.NETWORK, t.message ?: t.javaClass.simpleName)
        else -> FamError(ErrorCode.UNKNOWN, t.javaClass.simpleName)
    }

    /** The usual cause when Apps Script returns HTML instead of JSON. */
    const val MALFORMED_HINT =
        "The server did not return Fam JSON. Check that the web app is deployed with access \"Anyone\" and the URL ends in /exec."
}

object EnvelopeDecoder {
    /** Envelope → ApiResult, decoding `data` with [serializer]. Pure; unit-tested. */
    fun <T> decode(env: Envelope, json: Json, serializer: KSerializer<T>): ApiResult<T> {
        if (!env.ok) {
            return ApiResult.Failure(ErrorMapper.fromCode(env.error?.code, env.error?.message))
        }
        return try {
            ApiResult.Success(json.decodeFromJsonElement(serializer, env.data ?: JsonObject(emptyMap())), env.serverTime)
        } catch (e: SerializationException) {
            ApiResult.Failure(FamError(ErrorCode.MALFORMED_RESPONSE, e.message))
        }
    }
}
