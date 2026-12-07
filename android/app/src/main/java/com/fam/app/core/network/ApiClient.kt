package com.fam.app.core.network

import com.fam.app.BuildConfig
import com.fam.app.core.util.Ids
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

/** Builds envelopes, calls the endpoint, and maps every outcome to [ApiResult]. Never throws (except cancellation). */
@Singleton
class ApiClient @Inject constructor(
    private val api: FamApi,
    private val json: Json,
    private val ids: Ids,
) {
    suspend fun <T> call(
        endpoint: String,
        action: String,
        out: KSerializer<T>,
        data: JsonObject = JsonObject(emptyMap()),
        auth: AuthDto? = null,
    ): ApiResult<T> {
        val url = endpoint.trim()
        if (!Endpoints.isValid(url)) {
            return ApiResult.Failure(FamError(ErrorCode.INVALID_ENDPOINT, "The URL must start with https://"))
        }
        val req = ApiRequest(
            v = API_VERSION,
            action = action,
            reqId = ids.reqId(),
            app = BuildConfig.VERSION_CODE,
            auth = auth,
            data = data,
        )
        return try {
            EnvelopeDecoder.decode(api.post(url, req), json, out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never log the request body, tokens, or coordinates; the action and reqId are enough.
            Timber.w("api %s (%s) failed: %s", action, req.reqId, e.javaClass.simpleName)
            ApiResult.Failure(ErrorMapper.fromThrowable(e))
        }
    }

    suspend fun health(endpoint: String): ApiResult<HealthData> =
        call(endpoint, "health", HealthData.serializer())

    companion object {
        const val API_VERSION = 1
    }
}

object Endpoints {
    fun isValid(url: String): Boolean =
        url.startsWith("https://") && url.length > "https://".length && url.none { it.isWhitespace() }
}
