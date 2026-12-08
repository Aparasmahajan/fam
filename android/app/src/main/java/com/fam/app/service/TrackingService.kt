package com.fam.app.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import com.fam.app.BuildConfig
import com.fam.app.core.db.GroupDao
import com.fam.app.core.location.Fix
import com.fam.app.core.location.MotionDetector
import com.fam.app.core.location.PointFilter
import com.fam.app.core.location.RequestPlan
import com.fam.app.core.location.planFor
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.core.util.Clock
import com.fam.app.data.DeviceExtras
import com.fam.app.data.LocationRepository
import com.fam.app.data.SharingRepository
import com.fam.app.notify.Notifier
import com.fam.app.work.UploadWorker
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Foreground location service (TRK-01, ARCHITECTURE §7). Fix → MotionDetector → PointFilter → Room queue → flush.
 * Runs while at least one group has sharing on; while paused it keeps its notification but requests no location.
 */
@AndroidEntryPoint
class TrackingService : Service() {
    @Inject lateinit var fused: FusedLocationProviderClient
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var groups: GroupDao
    @Inject lateinit var locations: LocationRepository
    @Inject lateinit var sharing: SharingRepository
    @Inject lateinit var controller: TrackingController
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var clock: Clock

    // One coroutine at a time: the fields below are only touched from this scope (callbacks hop into it).
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val fixLock = Mutex()
    private val motion = MotionDetector()
    private var filter: PointFilter? = null
    private var plan: RequestPlan? = null
    private var paused = false
    private var forceNext = true // the first fix after (re)start is always sent
    private var resumeJob: Job? = null

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { onLocation(it) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!startInForeground(notifier.tracking(emptyList(), 0, clock.now()))) return
        scope.launch {
            filter = PointFilter(settings.filterMemory(), allowMock = BuildConfig.DEBUG)
            combine(groups.observeAll(), settings.pausedUntil) { g, p -> g to p }.collect { (all, pausedUntil) ->
                val names = all.filter { it.mySharing }.map { it.name }
                if (names.isEmpty()) {
                    stopSelf()
                    return@collect
                }
                notifier.tracking(names, pausedUntil, clock.now()).let { n ->
                    getSystemService(android.app.NotificationManager::class.java).notify(Notifier.TRACKING_ID, n)
                }
                applyPause(pausedUntil)
            }
        }
        scope.launch {
            controller.uploadNow.collect {
                forceNext = true
                requestCurrent()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_1H -> scope.launch { sharing.setPausedUntil(clock.now() + HOUR) }
            ACTION_RESUME -> scope.launch { sharing.setPausedUntil(0) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        fused.removeLocationUpdates(callback)
        scope.cancel()
        super.onDestroy()
    }

    /** Returns false (and stops) if Android refuses, e.g. location permission was revoked. */
    private fun startInForeground(n: android.app.Notification): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, Notifier.TRACKING_ID, n, type)
        true
    } catch (e: Exception) {
        Timber.w("startForeground refused: %s", e.javaClass.simpleName)
        stopSelf()
        false
    }

    private fun applyPause(pausedUntil: Long) {
        val now = clock.now()
        val nowPaused = pausedUntil > now
        resumeJob?.cancel()
        if (nowPaused) {
            if (!paused) {
                fused.removeLocationUpdates(callback)
                plan = null
            }
            paused = true
            if (pausedUntil < SettingsStore.PAUSE_FOREVER) {
                resumeJob = scope.launch {
                    delay(pausedUntil - now)
                    settings.setPausedUntil(0) // re-emits → resumes below
                }
            }
        } else {
            val wasPaused = paused
            paused = false
            if (plan == null) applyPlan(planFor(motion.state))
            if (wasPaused) {
                forceNext = true
                requestCurrent()
            }
        }
    }

    @SuppressLint("MissingPermission") // checked by TrackingController before start; SecurityException handled
    private fun applyPlan(p: RequestPlan) {
        if (p == plan || paused) return
        plan = p
        val priority = if (p.highAccuracy) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val request = LocationRequest.Builder(priority, p.intervalMs)
            .setMinUpdateIntervalMillis(p.minIntervalMs)
            .build()
        try {
            fused.removeLocationUpdates(callback)
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            Timber.w("location permission lost")
            stopSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestCurrent() {
        if (paused) return
        try {
            fused.getCurrentLocation(
                CurrentLocationRequest.Builder().setPriority(Priority.PRIORITY_HIGH_ACCURACY).setMaxUpdateAgeMillis(30_000).build(),
                null,
            ).addOnSuccessListener { loc -> loc?.let { onLocation(it) } }
        } catch (e: SecurityException) {
            stopSelf()
        }
    }

    private fun onLocation(loc: Location) {
        scope.launch {
            val queued = fixLock.withLock {
                if (paused) return@withLock false
                val f = filter ?: return@withLock false
                val fix = loc.toFix()
                if (motion.onFix(fix)) applyPlan(planFor(motion.state))
                val d = f.onFix(fix, clock.now(), forceNext)
                settings.saveFilterMemory(f.memory)
                if (!d.enqueue) return@withLock false
                forceNext = false
                locations.enqueue(fix, d.forHistory, deviceExtras())
                true
            }
            // Each sent point is uploaded at once (≈ 1/min while moving), so others see movement within ~30 s.
            if (queued && !locations.flush()) UploadWorker.enqueue(this@TrackingService)
        }
    }

    private fun deviceExtras(): DeviceExtras {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else null
        return DeviceExtras(pct, plugged, networkType(this))
    }

    companion object {
        const val ACTION_PAUSE_1H = "com.fam.app.PAUSE_1H"
        const val ACTION_RESUME = "com.fam.app.RESUME"
        private const val HOUR = 60 * 60 * 1000L

        fun networkType(context: Context): String {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "NONE"
            return when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
                else -> "NONE"
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun Location.toFix() = Fix(
    ts = time,
    lat = latitude,
    lng = longitude,
    acc = if (hasAccuracy()) accuracy.toDouble() else 9_999.0,
    spd = if (hasSpeed()) speed.toDouble() else null,
    brg = if (hasBearing()) bearing.toDouble() else null,
    alt = if (hasAltitude()) altitude else null,
    isMock = if (Build.VERSION.SDK_INT >= 31) isMock else isFromMockProvider,
)
