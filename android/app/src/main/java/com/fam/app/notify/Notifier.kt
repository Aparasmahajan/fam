package com.fam.app.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fam.app.MainActivity
import com.fam.app.R
import com.fam.app.service.TrackingService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/** Notification channels and builders. The "sharing" notification is mandatory and never hidden (TRK-01, PRV). */
@Singleton
class Notifier @Inject constructor(@ApplicationContext private val context: Context) {

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_TRACKING, context.getString(R.string.channel_tracking), NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    /** "Sharing location with Family, Friends" + Pause 1 h / Open; or "Paused until 15:30" + Resume. */
    fun tracking(groupNames: List<String>, pausedUntil: Long, now: Long): Notification {
        val paused = pausedUntil > now
        val text = when {
            !paused -> context.getString(R.string.notif_sharing_with, groupNames.joinToString(", "))
            pausedUntil >= com.fam.app.core.prefs.SettingsStore.PAUSE_FOREVER ->
                context.getString(R.string.notif_paused_forever)
            else -> context.getString(R.string.notif_paused_until, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pausedUntil)))
        }
        val b = NotificationCompat.Builder(context, CH_TRACKING)
            .setSmallIcon(R.drawable.ic_stat_fam)
            .setContentTitle(context.getString(if (paused) R.string.notif_paused_title else R.string.notif_sharing_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
        if (paused) {
            b.addAction(0, context.getString(R.string.notif_resume), serviceAction(TrackingService.ACTION_RESUME, 2))
        } else {
            b.addAction(0, context.getString(R.string.notif_pause_1h), serviceAction(TrackingService.ACTION_PAUSE_1H, 1))
        }
        b.addAction(0, context.getString(R.string.notif_open), openApp())
        return b.build()
    }

    fun removedFromGroup(groupName: String) = alert(
        id = groupName.hashCode(),
        title = context.getString(R.string.notice_removed_title, groupName),
        text = context.getString(R.string.notice_removed_text),
    )

    private fun alert(id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val n = NotificationCompat.Builder(context, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_fam)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        NotificationManagerCompat.from(context).notify(ALERT_BASE + (id and 0xffff), n)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun serviceAction(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        context, requestCode,
        Intent(context, TrackingService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CH_TRACKING = "tracking"
        const val CH_ALERTS = "alerts"
        const val TRACKING_ID = 1
        private const val ALERT_BASE = 1000
    }
}
