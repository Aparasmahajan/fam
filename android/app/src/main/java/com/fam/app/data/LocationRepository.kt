package com.fam.app.data

import com.fam.app.core.db.GroupDao
import com.fam.app.core.db.PendingPointDao
import com.fam.app.core.db.PendingPointEntity
import com.fam.app.core.location.Fix
import com.fam.app.core.location.activityFromSpeed
import com.fam.app.core.network.ApiClient
import com.fam.app.core.network.ApiResult
import com.fam.app.core.network.ErrorCode
import com.fam.app.core.network.PointDto
import com.fam.app.core.util.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Battery and network at the time of a fix (TRK-02). */
data class DeviceExtras(val battery: Int?, val charging: Boolean, val network: String?)

/**
 * Upload queue (TRK-06/07, ARCHITECTURE §7.2). Fixes go to Room first; [flush] sends them.
 * The tracking service never calls the API itself.
 */
@Singleton
class LocationRepository @Inject constructor(
    private val pending: PendingPointDao,
    private val groups: GroupDao,
    private val identities: Identities,
    private val api: ApiClient,
    private val state: StateRepository,
    private val clock: Clock,
) {
    private val mutex = Mutex()

    /** Queues the fix once for every endpoint where at least one group has sharing on. */
    suspend fun enqueue(fix: Fix, forHistory: Boolean, extras: DeviceExtras) {
        val endpoints = groups.sharingEndpoints()
        if (endpoints.isEmpty()) return
        pending.insert(
            endpoints.map { url ->
                PendingPointEntity(
                    endpointUrl = url, ts = fix.ts, lat = fix.lat, lng = fix.lng, acc = fix.acc,
                    spd = fix.spd, brg = fix.brg, alt = fix.alt, bat = extras.battery, chg = extras.charging,
                    act = activityFromSpeed(fix.spd), net = extras.network, forHistory = forHistory,
                )
            },
        )
        pending.prune(minTs = clock.now() - MAX_AGE_MS, max = MAX_QUEUED)
    }

    /**
     * Uploads the queue, oldest first, ≤ 200 points per request, always including the newest point.
     * Returns false if something is left that should be retried later (UploadWorker).
     */
    suspend fun flush(): Boolean = mutex.withLock {
        var done = true
        for (url in pending.endpoints()) {
            val auth = identities.auth(url)
            if (auth == null) {
                pending.deleteFor(url) // identity gone: these points can never be uploaded
                continue
            }
            var batches = 0
            while (batches++ < MAX_BATCHES_PER_FLUSH) {
                val batch = batchFor(url)
                if (batch.isEmpty()) break
                when (val r = api.pushLocations(url, batch.map { it.toDto() }, auth)) {
                    is ApiResult.Success -> pending.delete(batch.map { it.id }) // accepted or dropped for good
                    is ApiResult.Failure -> {
                        if (r.error.code.retryable) {
                            done = false
                        } else {
                            state.handleError(r.error, url, null)
                            // BAD_REQUEST would fail forever; AUTH_INVALID already dropped the identity.
                            if (r.error.code == ErrorCode.BAD_REQUEST) pending.delete(batch.map { it.id })
                        }
                        break
                    }
                }
            }
            if (batches > MAX_BATCHES_PER_FLUSH) done = false
        }
        done
    }

    suspend fun queued(): Int = pending.count()

    private suspend fun batchFor(url: String): List<PendingPointEntity> {
        val batch = pending.oldest(url, BATCH)
        val newest = pending.newest(url) ?: return batch
        return if (batch.any { it.id == newest.id }) batch else batch.dropLast(1) + newest
    }

    private fun PendingPointEntity.toDto() = PointDto(
        ts = ts, lat = lat, lng = lng, acc = acc, spd = spd, brg = brg, alt = alt,
        bat = bat, chg = chg, act = act, net = net, h = forHistory,
    )

    private companion object {
        const val BATCH = 200
        const val MAX_BATCHES_PER_FLUSH = 10
        const val MAX_QUEUED = 5_000
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }
}
