package com.fam.app.core.location

import com.fam.app.core.prefs.FilterMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingTest {
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    /** ~0.000225° latitude ≈ 25 m. */
    private fun fix(dLatM: Double = 0.0, acc: Double = 10.0, ts: Long = t0, spd: Double? = null, mock: Boolean = false) =
        Fix(ts = ts, lat = 28.0 + dLatM / 111_320.0, lng = 77.0, acc = acc, spd = spd, isMock = mock)

    @Test
    fun geoDistance() {
        assertEquals(111_195.0, Geo.distanceM(0.0, 0.0, 1.0, 0.0), 100.0)
        assertEquals(25.0, Geo.distanceM(28.0, 77.0, fix(25.0).lat, 77.0), 0.5)
    }

    @Test
    fun firstFixGoesToHistory_thenOnlyMovementOrHeartbeat() {
        val f = PointFilter(FilterMemory(), allowMock = false)
        assertEquals(FilterDecision(true, true, "moved"), f.onFix(fix(), t0))
        assertFalse(f.onFix(fix(10.0), t0 + min).enqueue)          // 10 m: nothing new
        assertTrue(f.onFix(fix(40.0), t0 + 2 * min).forHistory)      // 40 m from the last history point
        val hb = f.onFix(fix(45.0), t0 + 18 * min)                   // 5 m, but 16 min since last upload
        assertEquals(FilterDecision(true, false, "heartbeat"), hb)
    }

    @Test
    fun forcedPointIsSentButNotHistoryUnlessMoved() {
        val f = PointFilter(FilterMemory(), allowMock = false)
        f.onFix(fix(), t0)
        assertEquals(FilterDecision(true, false, "forced"), f.onFix(fix(5.0), t0 + min, force = true))
    }

    @Test
    fun inaccuratePointsAreDroppedUnlessNothingBetterFor5Min() {
        val f = PointFilter(FilterMemory(), allowMock = false)
        f.onFix(fix(), t0)
        assertEquals("inaccurate", f.onFix(fix(500.0, acc = 300.0), t0 + min).reason)
        val late = f.onFix(fix(500.0, acc = 300.0), t0 + 6 * min)
        assertFalse(late.forHistory) // accepted as the latest position, kept out of history
    }

    @Test
    fun mockLocationsDroppedOutsideDebug() {
        assertEquals("mock", PointFilter(FilterMemory(), allowMock = false).onFix(fix(mock = true), t0).reason)
        assertTrue(PointFilter(FilterMemory(), allowMock = true).onFix(fix(mock = true), t0).enqueue)
    }

    @Test
    fun memorySurvivesRestart() {
        val f = PointFilter(FilterMemory(), allowMock = false)
        f.onFix(fix(), t0)
        val restarted = PointFilter(f.memory, allowMock = false)
        assertFalse(restarted.onFix(fix(5.0), t0 + min).enqueue)
    }

    @Test
    fun motionStartsOnSpeedOrDisplacementAndStopsAfter5Min() {
        val m = MotionDetector()
        m.onFix(fix())
        assertFalse(m.onFix(fix(30.0)))                    // 30 m of drift is not movement
        assertTrue(m.onFix(fix(80.0)))                     // left the place
        assertEquals(Motion.MOVING, m.state)
        assertFalse(m.onFix(fix(90.0, ts = t0 + 3 * min)))  // still within 25 m, < 5 min
        assertTrue(m.onFix(fix(95.0, ts = t0 + 6 * min)))   // 5 min without moving 25 m
        assertEquals(Motion.STATIONARY, m.state)

        val fast = MotionDetector()
        fast.onFix(fix())
        assertTrue(fast.onFix(fix(5.0, spd = 3.0)))
        assertFalse(MotionDetector().apply { onFix(fix()) }.onFix(fix(80.0, acc = 120.0))) // too vague to trust
    }

    @Test
    fun plans() {
        assertTrue(planFor(Motion.MOVING).highAccuracy)
        assertEquals(60_000, planFor(Motion.MOVING).intervalMs)
        assertFalse(planFor(Motion.STATIONARY).highAccuracy)
    }

    @Test
    fun activityAndFreshness() {
        assertEquals("UNKNOWN", activityFromSpeed(null))
        assertEquals("STILL", activityFromSpeed(0.2))
        assertEquals("WALKING", activityFromSpeed(1.4))
        assertEquals("DRIVING", activityFromSpeed(15.0))
        assertEquals(Freshness.FRESH, freshness(t0, t0 + 4 * min))
        assertEquals(Freshness.AGING, freshness(t0, t0 + 30 * min))
        assertEquals(Freshness.STALE, freshness(t0, t0 + 61 * min))
    }
}
