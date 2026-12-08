package com.fam.app.data

import com.fam.app.core.db.GroupDao
import com.fam.app.core.network.ApiClient
import com.fam.app.core.network.ApiResult
import com.fam.app.core.network.ErrorCode
import com.fam.app.core.network.FamError
import com.fam.app.core.network.SetSharingReq
import com.fam.app.core.network.UpdateProfileReq
import com.fam.app.core.prefs.Profile
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.service.TrackingController
import javax.inject.Inject
import javax.inject.Singleton

/** Per-group sharing, global pause (PRV/TRK-01 "Pause") and profile edits, synced to every endpoint. */
@Singleton
class SharingRepository @Inject constructor(
    private val api: ApiClient,
    private val identities: Identities,
    private val groups: GroupDao,
    private val state: StateRepository,
    private val settings: SettingsStore,
    private val tracking: TrackingController,
) {
    /** Per-group toggle. Turning it on uploads a fresh point so the group sees you again. */
    suspend fun setGroupSharing(groupId: String, on: Boolean): Outcome<Unit> {
        val g = groups.get(groupId) ?: return Outcome.Err(FamError(ErrorCode.NOT_MEMBER))
        val auth = identities.auth(g.endpointUrl) ?: return Outcome.Err(FamError(ErrorCode.AUTH_INVALID))
        return when (val r = api.setSharing(g.endpointUrl, SetSharingReq(groupId = groupId, sharing = on), auth)) {
            is ApiResult.Success -> {
                groups.setSharing(groupId, on)
                tracking.sync(forceUpload = on)
                Outcome.Ok(Unit)
            }
            is ApiResult.Failure -> Outcome.Err(state.handleError(r.error, g.endpointUrl, groupId))
        }
    }

    /**
     * Pause everywhere until [until] (0 = resume). Applied on the device at once, so nothing is
     * collected even offline; the server is told best-effort so others see a "paused" badge.
     * Returns an error if some endpoint couldn't be told.
     */
    suspend fun setPausedUntil(until: Long): Outcome<Unit> {
        settings.setPausedUntil(until)
        var failure: FamError? = null
        identities.all().forEach { e ->
            val auth = identities.auth(e.url) ?: return@forEach
            val r = api.setSharing(e.url, SetSharingReq(pausedUntil = until), auth)
            if (r is ApiResult.Failure) failure = state.handleError(r.error, e.url, null)
        }
        if (until == 0L) tracking.sync(forceUpload = true)
        return failure?.let { Outcome.Err(it) } ?: Outcome.Ok(Unit)
    }

    /** SET-01. Saved locally, then sent to every endpoint (best-effort). */
    suspend fun updateProfile(p: Profile): Outcome<Unit> {
        settings.setProfile(p)
        val req = UpdateProfileReq(name = p.name, avatar = p.avatarBase64, phone = p.phone)
        var failure: FamError? = null
        identities.all().forEach { e ->
            val auth = identities.auth(e.url) ?: return@forEach
            val r = api.updateProfile(e.url, req, auth)
            if (r is ApiResult.Failure) failure = state.handleError(r.error, e.url, null)
        }
        return failure?.let { Outcome.Err(it) } ?: Outcome.Ok(Unit)
    }
}
