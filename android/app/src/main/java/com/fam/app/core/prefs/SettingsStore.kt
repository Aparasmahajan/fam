package com.fam.app.core.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.fam.app.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// One DataStore instance per file, for the whole process.
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")

/** The user's own profile, kept on the device and sent when creating/joining or editing. */
data class Profile(val name: String = "", val avatarBase64: String = "", val phone: String = "")

/** PointFilter memory, persisted so a service restart doesn't upload a duplicate history point. */
data class FilterMemory(
    val lastAcceptedTs: Long = 0,
    val lastHistoryLat: Double? = null,
    val lastHistoryLng: Double? = null,
    val lastQueuedLatestTs: Long = 0,
)

@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val store get() = context.settingsDataStore

    val onboarded: Flow<Boolean> = store.data.map { it[ONBOARDED] ?: false }
    val profile: Flow<Profile> = store.data.map {
        Profile(it[NAME].orEmpty(), it[AVATAR].orEmpty(), it[PHONE].orEmpty())
    }
    val selectedGroupId: Flow<String?> = store.data.map { it[SELECTED_GROUP] }

    /** 0 = not paused; [PAUSE_FOREVER] = until resumed. */
    val pausedUntil: Flow<Long> = store.data.map { it[PAUSED_UNTIL] ?: 0L }

    /** Backend for new groups and bare invite codes: the user's override, else the build's default. */
    val defaultEndpoint: Flow<String> = store.data.map { it[ENDPOINT].orEmpty().ifBlank { BuildConfig.DEFAULT_ENDPOINT } }

    suspend fun defaultEndpointNow(): String = defaultEndpoint.first()

    /** Blank resets to the build's default. */
    suspend fun setEndpointOverride(url: String) = store.edit { it[ENDPOINT] = url.trim() }

    suspend fun setOnboarded() = store.edit { it[ONBOARDED] = true }

    suspend fun setProfile(p: Profile) = store.edit {
        it[NAME] = p.name
        it[AVATAR] = p.avatarBase64
        it[PHONE] = p.phone
    }

    suspend fun profileNow(): Profile = profile.first()

    suspend fun selectGroup(groupId: String?) = store.edit {
        if (groupId == null) it.remove(SELECTED_GROUP) else it[SELECTED_GROUP] = groupId
    }

    suspend fun setPausedUntil(ts: Long) = store.edit { it[PAUSED_UNTIL] = ts }

    suspend fun filterMemory(): FilterMemory = store.data.first().let {
        FilterMemory(it[F_ACCEPTED] ?: 0L, it[F_HIST_LAT], it[F_HIST_LNG], it[F_LATEST] ?: 0L)
    }

    suspend fun saveFilterMemory(m: FilterMemory) = store.edit {
        it[F_ACCEPTED] = m.lastAcceptedTs
        it[F_LATEST] = m.lastQueuedLatestTs
        if (m.lastHistoryLat != null && m.lastHistoryLng != null) {
            it[F_HIST_LAT] = m.lastHistoryLat
            it[F_HIST_LNG] = m.lastHistoryLng
        }
    }

    companion object {
        const val PAUSE_FOREVER = 9_000_000_000_000_000L
        private val ONBOARDED = booleanPreferencesKey("onboarded")
        private val NAME = stringPreferencesKey("profile_name")
        private val AVATAR = stringPreferencesKey("profile_avatar")
        private val PHONE = stringPreferencesKey("profile_phone")
        private val SELECTED_GROUP = stringPreferencesKey("selected_group")
        private val PAUSED_UNTIL = longPreferencesKey("paused_until")
        private val ENDPOINT = stringPreferencesKey("endpoint_override")
        private val F_ACCEPTED = longPreferencesKey("filter_last_accepted")
        private val F_LATEST = longPreferencesKey("filter_last_latest")
        private val F_HIST_LAT = doublePreferencesKey("filter_hist_lat")
        private val F_HIST_LNG = doublePreferencesKey("filter_hist_lng")
    }
}
