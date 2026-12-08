package com.fam.app.data

import com.fam.app.core.db.GroupDao
import com.fam.app.core.db.StateDao
import com.fam.app.core.invite.Invite
import com.fam.app.core.network.ApiClient
import com.fam.app.core.network.ApiResult
import com.fam.app.core.network.AuthDto
import com.fam.app.core.network.CreateGroupReq
import com.fam.app.core.network.ErrorCode
import com.fam.app.core.network.Endpoints
import com.fam.app.core.network.FamError
import com.fam.app.core.network.JoinGroupReq
import com.fam.app.core.network.MemberReq
import com.fam.app.core.network.ProfileDto
import com.fam.app.core.network.UpdateGroupReq
import com.fam.app.core.prefs.Profile
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.core.util.Clock
import com.fam.app.service.TrackingController
import javax.inject.Inject
import javax.inject.Singleton

/** Result of a user action: a value, or an error the UI explains. */
sealed interface Outcome<out T> {
    data class Ok<T>(val value: T) : Outcome<T>
    data class Err(val error: FamError) : Outcome<Nothing>
}

fun Profile.toDto() = ProfileDto(
    name = name,
    avatar = avatarBase64.ifBlank { null },
    phone = phone.ifBlank { null },
)

/** Create/join/leave and admin operations (GRP-01..10). Every success is written to Room. */
@Singleton
class GroupRepository @Inject constructor(
    private val api: ApiClient,
    private val identities: Identities,
    private val groups: GroupDao,
    private val stateDao: StateDao,
    private val state: StateRepository,
    private val settings: SettingsStore,
    private val tracking: TrackingController,
    private val clock: Clock,
) {
    /** True when creating a group on the default endpoint needs the owner's create code (§3.2). */
    suspend fun createNeedsCode(): Boolean {
        val endpoint = settings.defaultEndpointNow()
        return identities.auth(endpoint) == null || groups.countOn(endpoint) == 0
    }

    /** GRP-01. Returns the new group's id. */
    suspend fun create(name: String, createCode: String?): Outcome<String> {
        val endpoint = settings.defaultEndpointNow()
        if (!Endpoints.isValid(endpoint)) return Outcome.Err(FamError(ErrorCode.INVALID_ENDPOINT))
        val auth = identities.auth(endpoint)
        val req = CreateGroupReq(
            name = name.trim(),
            createCode = createCode?.trim()?.ifBlank { null },
            profile = if (auth == null) settings.profileNow().toDto() else null,
        )
        return when (val r = api.createGroup(endpoint, req, auth)) {
            is ApiResult.Success -> {
                r.data.user?.let { identities.save(endpoint, it) }
                val g = r.data.group.toEntity(endpoint, null, mySharing = true, joinedAt = clock.now())
                groups.upsert(g)
                afterJoin(g.groupId)
                Outcome.Ok(g.groupId)
            }
            is ApiResult.Failure -> Outcome.Err(state.handleError(r.error, endpoint, null))
        }
    }

    /** GRP-04. Joining a group you're already in just refreshes it. Returns the group's id. */
    suspend fun join(invite: Invite): Outcome<String> {
        val auth = identities.auth(invite.endpoint)
        val req = JoinGroupReq(invite.code, if (auth == null) settings.profileNow().toDto() else null)
        return when (val r = api.joinGroup(invite.endpoint, req, auth)) {
            is ApiResult.Success -> {
                val d = r.data
                d.user?.let { identities.save(invite.endpoint, it) }
                val uid = d.user?.uid ?: auth?.uid
                val me = d.members.firstOrNull { it.userId == uid }
                val previous = groups.get(d.group.groupId)
                val g = d.group.toEntity(invite.endpoint, previous, me?.sharing ?: true, clock.now())
                    .copy(placesVersion = d.placesVersion)
                stateDao.replace(
                    g,
                    d.members.map { it.toEntity(g.groupId) },
                    d.latest.mapNotNull { it.toEntity(g.groupId) },
                    d.places.map { it.toEntity(g.groupId) },
                )
                afterJoin(g.groupId)
                Outcome.Ok(g.groupId)
            }
            is ApiResult.Failure -> Outcome.Err(state.handleError(r.error, invite.endpoint, null))
        }
    }

    private suspend fun afterJoin(groupId: String) {
        settings.selectGroup(groupId)
        tracking.sync(forceUpload = true) // so the others see you right away
        state.refresh(groupId)
    }

    /** GRP-09. Already gone on the server (NOT_MEMBER) counts as success. */
    suspend fun leave(groupId: String): Outcome<Unit> = groupCall(groupId, okIfGone = true) { endpoint, auth ->
        api.leaveGroup(endpoint, groupId, auth)
    }.also { if (it is Outcome.Ok) finishLeaving(groupId) }

    suspend fun delete(groupId: String): Outcome<Unit> = groupCall(groupId, okIfGone = true) { endpoint, auth ->
        api.deleteGroup(endpoint, groupId, auth)
    }.also { if (it is Outcome.Ok) finishLeaving(groupId) }

    private suspend fun finishLeaving(groupId: String) {
        state.removeLocally(groupId, notify = false)
        tracking.sync()
    }

    suspend fun rename(groupId: String, name: String): Outcome<Unit> = groupCall(groupId) { endpoint, auth ->
        api.updateGroup(endpoint, UpdateGroupReq(groupId, name.trim()), auth)
    }.also { if (it is Outcome.Ok) groups.rename(groupId, name.trim()) }

    suspend fun regenerateInvite(groupId: String): Outcome<Unit> {
        val g = groups.get(groupId) ?: return Outcome.Err(FamError(ErrorCode.NOT_MEMBER))
        val auth = identities.auth(g.endpointUrl) ?: return Outcome.Err(FamError(ErrorCode.AUTH_INVALID))
        return when (val r = api.regenerateInvite(g.endpointUrl, groupId, auth)) {
            is ApiResult.Success -> {
                groups.setInvite(groupId, r.data.inviteCode, r.data.inviteExpires)
                Outcome.Ok(Unit)
            }
            is ApiResult.Failure -> Outcome.Err(state.handleError(r.error, g.endpointUrl, groupId))
        }
    }

    suspend fun setRole(groupId: String, userId: String, admin: Boolean): Outcome<Unit> =
        groupCall(groupId) { endpoint, auth ->
            api.setRole(endpoint, MemberReq(groupId, userId, if (admin) "admin" else "member"), auth)
        }.also { if (it is Outcome.Ok) state.refresh(groupId) }

    suspend fun removeMember(groupId: String, userId: String): Outcome<Unit> =
        groupCall(groupId) { endpoint, auth -> api.removeMember(endpoint, MemberReq(groupId, userId), auth) }
            .also { if (it is Outcome.Ok) state.refresh(groupId) }

    /** Runs an action against the group's endpoint with this device's identity there. */
    private suspend fun groupCall(
        groupId: String,
        okIfGone: Boolean = false,
        call: suspend (endpoint: String, auth: AuthDto) -> ApiResult<*>,
    ): Outcome<Unit> {
        val g = groups.get(groupId) ?: return Outcome.Err(FamError(ErrorCode.NOT_MEMBER))
        val auth = identities.auth(g.endpointUrl) ?: return Outcome.Err(FamError(ErrorCode.AUTH_INVALID))
        return when (val r = call(g.endpointUrl, auth)) {
            is ApiResult.Success -> Outcome.Ok(Unit)
            is ApiResult.Failure -> {
                if (okIfGone && r.error.code == ErrorCode.NOT_MEMBER) {
                    Outcome.Ok(Unit)
                } else {
                    Outcome.Err(state.handleError(r.error, g.endpointUrl, groupId))
                }
            }
        }
    }
}
