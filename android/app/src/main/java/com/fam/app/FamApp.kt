package com.fam.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.fam.app.core.app.AppStatus
import com.fam.app.core.app.ApplicationScope
import com.fam.app.core.app.Notice
import com.fam.app.core.util.FileLogTree
import com.fam.app.notify.Notifier
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

@HiltAndroidApp
class FamApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var status: AppStatus
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        Timber.plant(FileLogTree(this))
        notifier.createChannels()
        // Background notices that also deserve a system notification (the UI shows them too when open).
        scope.launch {
            status.notices.collect { if (it is Notice.RemovedFromGroup) notifier.removedFromGroup(it.groupName) }
        }
    }
}
