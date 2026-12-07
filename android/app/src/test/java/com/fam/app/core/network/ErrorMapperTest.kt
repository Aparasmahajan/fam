package com.fam.app.core.network

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.serialization.SerializationException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class ErrorMapperTest {

    @Test
    fun everyServerCodeMapsToItself() {
        ErrorCode.entries.filter { it.fromServer }.forEach {
            assertEquals(it, ErrorMapper.fromCode(it.name, null).code)
        }
    }

    @Test
    fun clientOnlyCodesAreNotAcceptedFromTheServer() {
        assertEquals(ErrorCode.UNKNOWN, ErrorMapper.fromCode("NETWORK", null).code)
        assertEquals(ErrorCode.UNKNOWN, ErrorMapper.fromCode("SOMETHING_NEW", null).code)
        assertEquals(ErrorCode.UNKNOWN, ErrorMapper.fromCode(null, null).code)
    }

    @Test
    fun unknownCodeKeepsTheCodeAsMessage() {
        assertEquals("SOMETHING_NEW", ErrorMapper.fromCode("SOMETHING_NEW", null).message)
    }

    @Test
    fun retryableMatchesArchitecture() {
        // §5.1: LOCK_TIMEOUT and INTERNAL are retryable; RATE_LIMITED retries after a delay.
        assertTrue(ErrorCode.LOCK_TIMEOUT.retryable)
        assertTrue(ErrorCode.INTERNAL.retryable)
        assertTrue(ErrorCode.NETWORK.retryable)
        assertFalse(ErrorCode.AUTH_INVALID.retryable)
        assertFalse(ErrorCode.UPGRADE_REQUIRED.retryable)
    }

    @Test
    fun throwables() {
        assertEquals(ErrorCode.NETWORK, ErrorMapper.fromThrowable(IOException("offline")).code)
        assertEquals(ErrorCode.NETWORK, ErrorMapper.fromThrowable(SocketTimeoutException()).code)
        assertEquals(ErrorCode.MALFORMED_RESPONSE, ErrorMapper.fromThrowable(SerializationException("html")).code)
        assertEquals(ErrorCode.UNKNOWN, ErrorMapper.fromThrowable(IllegalStateException()).code)
    }

    @Test
    fun httpStatuses() {
        fun http(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody(null)))
        assertEquals(ErrorCode.RATE_LIMITED, ErrorMapper.fromThrowable(http(429)).code)
        assertEquals(ErrorCode.INTERNAL, ErrorMapper.fromThrowable(http(503)).code)
        assertEquals(ErrorCode.UNKNOWN, ErrorMapper.fromThrowable(http(404)).code)
    }
}
