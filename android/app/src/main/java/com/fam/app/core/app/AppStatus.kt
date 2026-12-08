package com.fam.app.core.app

import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide scope for work that must outlive a screen (uploads after join, pause sync…). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/** Things that happen in the background that the UI must show (ARCHITECTURE §12). */
sealed interface Notice {
    data class RemovedFromGroup(val groupName: String) : Notice
    data class AccessLost(val endpoint: String) : Notice
}

@Singleton
class AppStatus @Inject constructor() {
    private val _upgradeRequired = MutableStateFlow(false)

    /** BKD-05: the backend requires a newer app. Tracking continues; the UI blocks. */
    val upgradeRequired: StateFlow<Boolean> = _upgradeRequired.asStateFlow()

    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)
    val notices: SharedFlow<Notice> = _notices.asSharedFlow()

    fun setUpgradeRequired() {
        _upgradeRequired.value = true
    }

    fun post(notice: Notice) {
        _notices.tryEmit(notice)
    }
}
