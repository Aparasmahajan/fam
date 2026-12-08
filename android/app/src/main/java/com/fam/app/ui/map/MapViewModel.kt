package com.fam.app.ui.map

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fam.app.core.app.AppStatus
import com.fam.app.core.app.Notice
import com.fam.app.core.db.AvatarDao
import com.fam.app.core.db.EndpointDao
import com.fam.app.core.db.GroupDao
import com.fam.app.core.db.GroupEntity
import com.fam.app.core.db.LatestLocationEntity
import com.fam.app.core.db.MemberEntity
import com.fam.app.core.db.PlaceEntity
import com.fam.app.core.db.StateDao
import com.fam.app.core.location.Geo
import com.fam.app.core.network.FamError
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.data.SharingRepository
import com.fam.app.data.StateRepository
import com.fam.app.service.TrackingController
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.maps.model.LatLng
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** One member as the map shows it. `latest` is null when the member isn't visible (paused, sharing off, no fix yet). */
data class MemberOnMap(
    val member: MemberEntity,
    val latest: LatestLocationEntity?,
    val avatar: ByteArray?,
    val isMe: Boolean,
    val place: PlaceEntity?,
)

data class MapUi(
    val loaded: Boolean = false,
    val groups: List<GroupEntity> = emptyList(),
    val group: GroupEntity? = null,
    val members: List<MemberOnMap> = emptyList(),
    val places: List<PlaceEntity> = emptyList(),
    val pausedUntil: Long = 0,
)

data class SyncStatus(val lastOk: Long = 0, val lastError: FamError? = null)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MapViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val groups: GroupDao,
    private val stateDao: StateDao,
    private val avatars: AvatarDao,
    private val endpoints: EndpointDao,
    private val settings: SettingsStore,
    private val state: StateRepository,
    private val sharing: SharingRepository,
    private val tracking: TrackingController,
    private val fused: FusedLocationProviderClient,
    status: AppStatus,
) : ViewModel() {

    val notices: SharedFlow<Notice> = status.notices

    private val _sync = MutableStateFlow(SyncStatus())
    val sync: StateFlow<SyncStatus> = _sync.asStateFlow()

    private val selected: Flow<GroupEntity?> = combine(groups.observeAll(), settings.selectedGroupId) { all, id ->
        all.firstOrNull { it.groupId == id } ?: all.firstOrNull()
    }

    val ui: StateFlow<MapUi> = combine(groups.observeAll(), selected, settings.pausedUntil) { all, g, paused -> Triple(all, g, paused) }
        .flatMapLatest { (all, g, paused) ->
            if (g == null) {
                flowOf(MapUi(loaded = true, groups = all, pausedUntil = paused))
            } else {
                combine(
                    stateDao.observeMembers(g.groupId),
                    stateDao.observeLatest(g.groupId),
                    stateDao.observePlaces(g.groupId),
                    avatars.observeAll(),
                    endpoints.observeAll(),
                ) { members, latest, places, avs, eps ->
                    val me = eps.firstOrNull { it.url == g.endpointUrl }?.userId
                    val byUser = latest.associateBy { it.userId }
                    val avatarBy = avs.associateBy { it.userId }
                    MapUi(
                        loaded = true,
                        groups = all,
                        group = g,
                        places = places,
                        pausedUntil = paused,
                        members = members.map { m ->
                            val l = byUser[m.userId]
                            MemberOnMap(
                                member = m,
                                latest = l,
                                avatar = avatarBy[m.userId]?.takeIf { it.hash == m.avatarHash && m.avatarHash.isNotEmpty() }?.jpeg,
                                isMe = m.userId == me,
                                place = l?.let { placeAt(places, it.lat, it.lng) },
                            )
                        },
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MapUi())

    fun serverNow(): Long = state.serverNow()

    fun selectGroup(groupId: String) = viewModelScope.launch { settings.selectGroup(groupId) }

    /** MAP-07: poll while the map is visible (the caller runs this only while STARTED). */
    suspend fun pollWhileVisible() {
        tracking.sync() // also (re)starts sharing if it should be running
        while (true) {
            val gid = ui.value.group?.groupId ?: groups.all().firstOrNull()?.groupId
            if (gid != null) {
                val err = state.refresh(gid)
                _sync.update { if (err == null) SyncStatus(lastOk = System.currentTimeMillis()) else it.copy(lastError = err) }
            }
            delay(POLL_MS + Random.nextLong(POLL_JITTER_MS))
        }
    }

    fun resume() = viewModelScope.launch { sharing.setPausedUntil(0) }

    fun hasLocationPermission() = tracking.hasForegroundLocation()

    @SuppressLint("MissingPermission")
    suspend fun myLocation(): LatLng? {
        if (!tracking.hasForegroundLocation()) return null
        return runCatching { fused.lastLocation.await() }.getOrNull()?.let { LatLng(it.latitude, it.longitude) }
    }

    /** Reverse geocoding on the device (MAP-05), off the main thread. */
    suspend fun address(lat: Double, lng: Double): String? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        @Suppress("DEPRECATION")
        runCatching { Geocoder(context, Locale.getDefault()).getFromLocation(lat, lng, 1)?.firstOrNull() }
            .getOrNull()
            ?.let { a -> (0..a.maxAddressLineIndex).joinToString(", ") { a.getAddressLine(it) } }
    }

    private fun placeAt(places: List<PlaceEntity>, lat: Double, lng: Double): PlaceEntity? =
        places.filter { Geo.distanceM(it.lat, it.lng, lat, lng) <= it.radiusM }
            .minByOrNull { Geo.distanceM(it.lat, it.lng, lat, lng) }

    private companion object {
        const val POLL_MS = 12_000L
        const val POLL_JITTER_MS = 3_000L
    }
}
