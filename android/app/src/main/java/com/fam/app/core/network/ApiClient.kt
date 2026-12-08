package com.fam.app.core.network

import com.fam.app.BuildConfig
import com.fam.app.core.util.Ids
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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

    /** Typed variant: encodes [body] with [inSer] as the envelope's `data`. */
    suspend fun <I, T> call(
        endpoint: String,
        action: String,
        inSer: KSerializer<I>,
        body: I,
        out: KSerializer<T>,
        auth: AuthDto? = null,
    ): ApiResult<T> = call(endpoint, action, out, json.encodeToJsonElement(inSer, body).jsonObject, auth)

    suspend fun health(endpoint: String): ApiResult<HealthData> =
        call(endpoint, "health", HealthData.serializer())

    suspend fun createGroup(endpoint: String, req: CreateGroupReq, auth: AuthDto?) =
        call(endpoint, "createGroup", CreateGroupReq.serializer(), req, CreateGroupRes.serializer(), auth)

    suspend fun joinGroup(endpoint: String, req: JoinGroupReq, auth: AuthDto?) =
        call(endpoint, "joinGroup", JoinGroupReq.serializer(), req, JoinGroupRes.serializer(), auth)

    suspend fun leaveGroup(endpoint: String, groupId: String, auth: AuthDto) =
        call(endpoint, "leaveGroup", GroupIdReq.serializer(), GroupIdReq(groupId), EmptyDto.serializer(), auth)

    suspend fun updateGroup(endpoint: String, req: UpdateGroupReq, auth: AuthDto) =
        call(endpoint, "updateGroup", UpdateGroupReq.serializer(), req, UpdateGroupRes.serializer(), auth)

    suspend fun regenerateInvite(endpoint: String, groupId: String, auth: AuthDto) =
        call(endpoint, "regenerateInvite", GroupIdReq.serializer(), GroupIdReq(groupId), InviteRes.serializer(), auth)

    suspend fun setRole(endpoint: String, req: MemberReq, auth: AuthDto) =
        call(endpoint, "setRole", MemberReq.serializer(), req, EmptyDto.serializer(), auth)

    suspend fun removeMember(endpoint: String, req: MemberReq, auth: AuthDto) =
        call(endpoint, "removeMember", MemberReq.serializer(), req, EmptyDto.serializer(), auth)

    suspend fun deleteGroup(endpoint: String, groupId: String, auth: AuthDto) =
        call(endpoint, "deleteGroup", GroupIdReq.serializer(), GroupIdReq(groupId), EmptyDto.serializer(), auth)

    suspend fun updateProfile(endpoint: String, req: UpdateProfileReq, auth: AuthDto) =
        call(endpoint, "updateProfile", UpdateProfileReq.serializer(), req, UpdateProfileRes.serializer(), auth)

    suspend fun setSharing(endpoint: String, req: SetSharingReq, auth: AuthDto) =
        call(endpoint, "setSharing", SetSharingReq.serializer(), req, EmptyDto.serializer(), auth)

    suspend fun pushLocations(endpoint: String, points: List<PointDto>, auth: AuthDto) =
        call(endpoint, "pushLocations", PushLocationsReq.serializer(), PushLocationsReq(points), PushLocationsRes.serializer(), auth)

    suspend fun getGroupState(endpoint: String, req: GroupStateReq, auth: AuthDto) =
        call(endpoint, "getGroupState", GroupStateReq.serializer(), req, GroupStateRes.serializer(), auth)

    companion object {
        const val API_VERSION = 1
    }
}

object Endpoints {
    fun isValid(url: String): Boolean =
        url.startsWith("https://") && url.length > "https://".length && url.none { it.isWhitespace() }
}
