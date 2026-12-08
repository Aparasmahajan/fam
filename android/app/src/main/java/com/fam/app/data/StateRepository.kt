package com.fam.app.data

import android.util.Base64
import com.fam.app.core.app.AppStatus
import com.fam.app.core.app.Notice
import com.fam.app.core.db.AvatarDao
import com.fam.app.core.db.AvatarEntity
import com.fam.app.core.db.GroupDao
import com.fam.app.core.db.StateDao
import com.fam.app.core.network.ApiClient
import com.fam.app.core.network.ApiResult
import com.fam.app.core.network.ErrorCode
import com.fam.app.core.network.FamError
import com.fam.app.core.network.GroupStateReq
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.core.util.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import timber.log.Timber

/**
 * Reads others' data (ARCHITECTURE §8): getGroupState → Room. The UI only observes Room.
 * Also owns the reactions to errors that affect a whole group or endpoint (§12).
 */
@Singleton
class StateRepository @Inject constructor(
    private val api: ApiClient,
    private val identities: Identities,
    private val groups: GroupDao,
    private val state: StateDao,
    private val avatars: AvatarDao,
    private val settings: SettingsStore,
    private val status: AppStatus,
    private val clock: Clock,
) {
    /** serverTime − device time, from the last response; corrects freshness for a wrong device clock. */
    @Volatile
    var clockOffsetMs: Long = 0
        private set

    fun serverNow(): Long = clock.now() + clockOffsetMs

    /** Refreshes one group. Returns the error, if any (already handled globally). */
    suspend fun refresh(groupId: String): FamError? {
        val g = groups.get(groupId) ?: return null
        val auth = identities.auth(g.endpointUrl) ?: return handleAccessLost(g.endpointUrl)
        val known = avatars.hashes().associate { it.userId to it.hash }
        val req = GroupStateReq(groupId, sinceEvent = g.lastEventServerTs, placesVersion = g.placesVersion, avatarHashes = known)
        return when (val r = api.getGroupState(g.endpointUrl, req, auth)) {
            is ApiResult.Success -> {
                clockOffsetMs = r.serverTime - clock.now()
                val d = r.data
                val me = d.members.firstOrNull { it.userId == auth.uid }
                val lastEvent = d.events.maxOfOrNull { it.serverTs } ?: g.lastEventServerTs
                val entity = d.group.toEntity(g.endpointUrl, g, me?.sharing, g.joinedAt).copy(
                    placesVersion = if (d.places != null) d.placesVersion else g.placesVersion,
                    lastEventServerTs = maxOf(lastEvent, g.lastEventServerTs),
                )
                state.replace(
                    entity,
                    d.members.map { it.toEntity(groupId) },
                    d.latest.mapNotNull { it.toEntity(groupId) },
                    d.places?.map { it.toEntity(groupId) },
                )
                d.avatars?.let { saveAvatars(it, d.members.associate { m -> m.userId to m.avatarHash }) }
                null
            }
            is ApiResult.Failure -> handleError(r.error, g.endpointUrl, groupId)
        }
    }

    /** Refreshes every group (app foregrounded). */
    suspend fun refreshAll() {
        groups.all().forEach { refresh(it.groupId) }
    }

    /** Errors that change local state: removed from a group, identity rejected, app too old. */
    suspend fun handleError(error: FamError, endpoint: String, groupId: String?): FamError {
        when (error.code) {
            ErrorCode.NOT_MEMBER -> if (groupId != null) removeLocally(groupId, notify = true)
            ErrorCode.AUTH_INVALID -> handleAccessLost(endpoint)
            ErrorCode.UPGRADE_REQUIRED -> status.setUpgradeRequired()
            else -> Timber.d("refresh failed: %s", error.code)
        }
        return error
    }

    /** Drops a group and its cached state; tells the user when it wasn't their own action. */
    suspend fun removeLocally(groupId: String, notify: Boolean) {
        val g = groups.get(groupId) ?: return
        groups.delete(groupId)
        if (settings.selectedGroupId.first() == groupId) settings.selectGroup(groups.all().firstOrNull()?.groupId)
        if (notify) status.post(Notice.RemovedFromGroup(g.name))
    }

    /** AUTH_INVALID: the endpoint no longer accepts this device's identity; its groups must be re-joined. */
    private suspend fun handleAccessLost(endpoint: String): FamError {
        groups.all().filter { it.endpointUrl == endpoint }.forEach { removeLocally(it.groupId, notify = false) }
        identities.forget(endpoint)
        status.post(Notice.AccessLost(endpoint))
        return FamError(ErrorCode.AUTH_INVALID)
    }

    private suspend fun saveAvatars(received: Map<String, String>, hashes: Map<String, String>) {
        val rows = received.mapNotNull { (uid, b64) ->
            val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return@mapNotNull null
            AvatarEntity(uid, hashes[uid].orEmpty(), bytes)
        }
        if (rows.isNotEmpty()) avatars.upsert(rows)
    }
}
