package com.fam.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.fam.app.core.app.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** TRK-08: restart sharing after reboot and after an app update, if it was on. */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: TrackingController
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        scope.launch {
            try {
                controller.syncNow()
            } finally {
                pending.finish()
            }
        }
    }
}
