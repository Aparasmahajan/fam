package com.fam.app.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.fam.app.core.app.ApplicationScope
import com.fam.app.core.db.GroupDao
import com.fam.app.core.prefs.SettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Decides whether [TrackingService] runs (ARCHITECTURE §7.3): after onboarding, while at least one group
 * has sharing on and location permission is granted. Pause does not stop the service; it idles instead,
 * because Android 12+ restricts starting foreground services from the background.
 */
@Singleton
class TrackingController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val groups: GroupDao,
    private val settings: SettingsStore,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _uploadNow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Asks a running service to send a fresh point now (joined a group, sharing turned back on, resumed). */
    val uploadNow: SharedFlow<Unit> = _uploadNow.asSharedFlow()

    fun hasForegroundLocation(): Boolean =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasBackgroundLocation(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    suspend fun shouldRun(): Boolean =
        settings.onboarded.first() && hasForegroundLocation() && groups.all().any { it.mySharing }

    /** Starts or stops the service to match the current state. Call from the foreground or from boot. */
    fun sync(forceUpload: Boolean = false) {
        scope.launch { syncNow(forceUpload) }
    }

    suspend fun syncNow(forceUpload: Boolean = false) {
        val intent = Intent(context, TrackingService::class.java)
        if (shouldRun()) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException (API 31+): started from the background without an exemption.
                Timber.w("tracking service not started: %s", e.javaClass.simpleName)
            }
            if (forceUpload) _uploadNow.tryEmit(Unit)
        } else {
            context.stopService(intent)
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
}
