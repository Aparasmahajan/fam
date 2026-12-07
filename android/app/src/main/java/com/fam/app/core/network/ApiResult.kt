package com.fam.app.core.network

/**
 * Error codes: the server's (ARCHITECTURE §5.1) plus client-side ones.
 * [fromServer] = the backend may send it; client-only codes are never accepted from the wire.
 */
enum class ErrorCode(val retryable: Boolean, val fromServer: Boolean = true) {
    BAD_REQUEST(false),
    AUTH_INVALID(false),
    NOT_MEMBER(false),
    FORBIDDEN(false),
    NOT_FOUND(false),
    INVITE_INVALID(false),
    INVITE_EXPIRED(false),
    GROUP_FULL(false),
    LIMIT_REACHED(false),
    RATE_LIMITED(true),
    LOCK_TIMEOUT(true),
    UPGRADE_REQUIRED(false),
    INTERNAL(true),

    /** No connection, timeout, DNS failure… */
    NETWORK(true, fromServer = false),

    /** The reply wasn't a Fam envelope, e.g. a Google sign-in HTML page. */
    MALFORMED_RESPONSE(false, fromServer = false),

    /** The endpoint URL itself is unusable. */
    INVALID_ENDPOINT(false, fromServer = false),

    /** A code this app version doesn't know. */
    UNKNOWN(false, fromServer = false),
}

data class FamError(val code: ErrorCode, val message: String? = null)

sealed interface ApiResult<out T> {
    data class Success<T>(val data: T, val serverTime: Long) : ApiResult<T>
    data class Failure(val error: FamError) : ApiResult<Nothing>
}
