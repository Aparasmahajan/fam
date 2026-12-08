package com.fam.app.core.location

import com.fam.app.core.prefs.FilterMemory
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// Pure tracking logic (ARCHITECTURE §7). No Android types, so it is unit-tested on the JVM.

private const val MINUTE = 60_000L

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** Great-circle distance in metres (haversine). */
    fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}

/** A location fix as delivered by the fused provider. */
data class Fix(
    val ts: Long,
    val lat: Double,
    val lng: Double,
    val acc: Double,
    val spd: Double? = null,
    val brg: Double? = null,
    val alt: Double? = null,
    val isMock: Boolean = false,
)

data class FilterDecision(val enqueue: Boolean, val forHistory: Boolean, val reason: String)

/**
 * §7.2 point pipeline (TRK-04, TRK-05):
 * - accuracy > 100 m is dropped unless nothing was accepted in the last 5 min;
 * - a point goes to history only if it is ≥ 25 m from the last history point (and ≤ 100 m accuracy);
 * - otherwise it is uploaded only as a heartbeat, at most every 15 min (or when [force]d, e.g. right after joining).
 */
class PointFilter(private var mem: FilterMemory, private val allowMock: Boolean) {
    val memory: FilterMemory get() = mem

    fun onFix(fix: Fix, now: Long, force: Boolean = false): FilterDecision {
        if (fix.isMock && !allowMock) return FilterDecision(false, false, "mock")
        if (fix.acc > MAX_ACCURACY_M && now - mem.lastAcceptedTs < BETTER_POINT_WINDOW) {
            return FilterDecision(false, false, "inaccurate")
        }
        mem = mem.copy(lastAcceptedTs = now)
        val lastLat = mem.lastHistoryLat
        val lastLng = mem.lastHistoryLng
        val moved = lastLat == null || lastLng == null ||
            Geo.distanceM(lastLat, lastLng, fix.lat, fix.lng) >= HISTORY_DISTANCE_M
        val forHistory = moved && fix.acc <= MAX_ACCURACY_M
        val heartbeat = now - mem.lastQueuedLatestTs >= HEARTBEAT
        if (!forHistory && !heartbeat && !force) return FilterDecision(false, false, "unchanged")
        if (forHistory) mem = mem.copy(lastHistoryLat = fix.lat, lastHistoryLng = fix.lng)
        mem = mem.copy(lastQueuedLatestTs = now)
        return FilterDecision(true, forHistory, if (forHistory) "moved" else if (heartbeat) "heartbeat" else "forced")
    }

    companion object {
        const val MAX_ACCURACY_M = 100.0
        const val HISTORY_DISTANCE_M = 25.0
        const val BETTER_POINT_WINDOW = 5 * MINUTE
        const val HEARTBEAT = 15 * MINUTE
    }
}

enum class Motion { STATIONARY, MOVING }

/**
 * Phase 1's fixed two-state policy, using the §7.1 fallback rules (no activity recognition yet):
 * STATIONARY → MOVING when speed > 1.5 m/s or the fix is > 50 m from where we stopped (with ≤ 50 m accuracy);
 * MOVING → STATIONARY after 5 min without moving 25 m.
 */
class MotionDetector(initial: Motion = Motion.STATIONARY) {
    var state: Motion = initial
        private set
    private var anchor: Fix? = null

    /** Returns true if the state changed. */
    fun onFix(fix: Fix): Boolean {
        val a = anchor
        if (a == null) {
            anchor = fix
            return false
        }
        val dist = Geo.distanceM(a.lat, a.lng, fix.lat, fix.lng)
        return when (state) {
            Motion.STATIONARY -> {
                val fast = (fix.spd ?: 0.0) > MOVING_SPEED_MS && fix.acc <= GOOD_ACCURACY_M
                val away = dist > LEFT_PLACE_M && fix.acc <= GOOD_ACCURACY_M
                if (fast || away) {
                    state = Motion.MOVING
                    anchor = fix
                    true
                } else {
                    if (fix.acc < a.acc) anchor = fix.copy(ts = a.ts) // sharper estimate of the same place
                    false
                }
            }
            Motion.MOVING -> when {
                dist >= STILL_RADIUS_M -> { anchor = fix; false }
                fix.ts - a.ts >= STILL_AFTER -> { state = Motion.STATIONARY; anchor = fix; true }
                else -> false
            }
        }
    }

    companion object {
        const val MOVING_SPEED_MS = 1.5
        const val GOOD_ACCURACY_M = 50.0
        const val LEFT_PLACE_M = 50.0
        const val STILL_RADIUS_M = 25.0
        const val STILL_AFTER = 5 * MINUTE
    }
}

/** Location request settings per state. */
data class RequestPlan(val highAccuracy: Boolean, val intervalMs: Long, val minIntervalMs: Long)

fun planFor(motion: Motion): RequestPlan = when (motion) {
    Motion.STATIONARY -> RequestPlan(highAccuracy = false, intervalMs = 5 * MINUTE, minIntervalMs = 2 * MINUTE)
    Motion.MOVING -> RequestPlan(highAccuracy = true, intervalMs = 60_000, minIntervalMs = 30_000)
}

/** Activity label from speed until Phase 3 adds activity recognition (TRK-02 values). */
fun activityFromSpeed(spd: Double?): String = when {
    spd == null -> "UNKNOWN"
    spd >= 7.0 -> "DRIVING"
    spd >= 0.7 -> "WALKING"
    else -> "STILL"
}

enum class Freshness { FRESH, AGING, STALE }

/** MAP-02: solid < 5 min, faded 5–60 min, grey after that. */
fun freshness(fixTs: Long, now: Long): Freshness {
    val age = now - fixTs
    return when {
        age < 5 * MINUTE -> Freshness.FRESH
        age <= 60 * MINUTE -> Freshness.AGING
        else -> Freshness.STALE
    }
}
