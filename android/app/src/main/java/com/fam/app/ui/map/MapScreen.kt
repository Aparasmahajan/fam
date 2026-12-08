package com.fam.app.ui.map

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.fam.app.R
import com.fam.app.core.app.Notice
import com.fam.app.core.location.Freshness
import com.fam.app.core.location.freshness
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.ui.components.Avatar
import com.fam.app.ui.components.parseColor
import com.fam.app.ui.components.timeAgo
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.rememberCameraPositionState
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    onGroupSettings: (String) -> Unit,
    onSettings: () -> Unit,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onFixPermissions: () -> Unit,
    onNoGroups: () -> Unit,
    vm: MapViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val sheet = rememberBottomSheetScaffoldState()
    var selectedUser by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(LatLng(20.0, 78.0), 3f) }
    var fitted by rememberSaveable(ui.group?.groupId) { mutableStateOf(false) }

    // A clock for freshness labels, corrected by the server time offset.
    val now by produceState(vm.serverNow()) { while (true) { value = vm.serverNow(); delay(15_000) } }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.pollWhileVisible() } }

    val removedText = stringResource(R.string.notice_removed_snackbar)
    val accessLostText = stringResource(R.string.notice_access_lost)
    LaunchedEffect(Unit) {
        vm.notices.collect { n ->
            snackbar.showSnackbar(
                when (n) {
                    is Notice.RemovedFromGroup -> removedText.format(n.groupName)
                    is Notice.AccessLost -> accessLostText
                },
            )
        }
    }
    LaunchedEffect(ui.loaded, ui.groups.isEmpty()) { if (ui.loaded && ui.groups.isEmpty()) onNoGroups() }

    val visible = ui.members.filter { it.latest != null }
    fun fitAll() {
        val pts = visible.map { LatLng(it.latest!!.lat, it.latest.lng) }
        when {
            pts.size == 1 -> scope.launch { camera.animate(CameraUpdateFactory.newLatLngZoom(pts[0], 15f)) }
            pts.size > 1 -> scope.launch {
                val b = LatLngBounds.builder().apply { pts.forEach { include(it) } }.build()
                camera.animate(CameraUpdateFactory.newLatLngBounds(b, 160))
            }
        }
    }
    LaunchedEffect(visible.isNotEmpty()) {
        if (visible.isNotEmpty() && !fitted) {
            delay(300) // let the map lay out before fitting bounds
            fitAll()
            fitted = true
        }
    }

    BottomSheetScaffold(
        scaffoldState = sheet,
        sheetPeekHeight = 168.dp,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { GroupSwitcher(ui, vm::selectGroup, onCreate, onJoin) },
                actions = {
                    ui.group?.let { g ->
                        IconButton(onClick = { onGroupSettings(g.groupId) }) { Icon(Icons.Default.Group, stringResource(R.string.group_settings)) }
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings_title)) }
                },
            )
        },
        sheetContent = {
            val sel = ui.members.firstOrNull { it.member.userId == selectedUser }
            if (sel != null) {
                MemberDetail(sel, now, vm, onClose = { selectedUser = null })
            } else {
                MemberList(ui.members, now) { m ->
                    selectedUser = m.member.userId
                    m.latest?.let { l -> scope.launch { camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(l.lat, l.lng), 16f)) } }
                    scope.launch { sheet.bottomSheetState.expand() }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = camera,
                properties = MapProperties(isMyLocationEnabled = vm.hasLocationPermission()),
                uiSettings = MapUiSettings(myLocationButtonEnabled = false, zoomControlsEnabled = false, mapToolbarEnabled = false),
                contentPadding = PaddingValues(bottom = 168.dp),
            ) {
                ui.places.forEach { p ->
                    Circle(
                        center = LatLng(p.lat, p.lng),
                        radius = p.radiusM,
                        fillColor = Color(0x223949AB),
                        strokeColor = Color(0x993949AB),
                        strokeWidth = 3f,
                    )
                    MarkerComposable(p.placeId, p.name, state = remember(p.placeId) { MarkerState(LatLng(p.lat, p.lng)) }, anchor = Offset(0.5f, 0.5f)) {
                        Text(
                            p.name,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                visible.forEach { m ->
                    val l = m.latest!!
                    val acc = l.acc ?: 0.0
                    if (acc > 30) {
                        Circle(
                            center = LatLng(l.lat, l.lng),
                            radius = acc,
                            fillColor = parseColor(m.member.color).copy(alpha = 0.12f),
                            strokeColor = parseColor(m.member.color).copy(alpha = 0.4f),
                            strokeWidth = 2f,
                        )
                    }
                    MemberMarker(m, now) {
                        selectedUser = m.member.userId
                        scope.launch { sheet.bottomSheetState.expand() }
                    }
                }
            }
            Column(Modifier.align(Alignment.TopCenter).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ui.pausedUntil > now) PausedBanner(ui.pausedUntil, vm::resume)
                if (!vm.hasLocationPermission()) Banner(stringResource(R.string.banner_no_location), stringResource(R.string.action_fix), onFixPermissions)
                if (sync.lastError != null && (sync.lastOk == 0L || now - sync.lastOk > OFFLINE_AFTER_MS)) {
                    Banner(
                        if (sync.lastOk == 0L) stringResource(R.string.banner_offline)
                        else stringResource(R.string.banner_offline_since, timeAgo(sync.lastOk, now)),
                        null, null,
                    )
                }
            }
            Column(Modifier.align(Alignment.BottomEnd).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(onClick = ::fitAll) { Icon(Icons.Default.FitScreen, stringResource(R.string.map_fit_all)) }
                SmallFloatingActionButton(onClick = {
                    scope.launch { vm.myLocation()?.let { camera.animate(CameraUpdateFactory.newLatLngZoom(it, 16f)) } }
                }) { Icon(Icons.Default.MyLocation, stringResource(R.string.map_my_location)) }
            }
        }
    }
}

private const val OFFLINE_AFTER_MS = 2 * 60 * 1000L

@Composable
private fun GroupSwitcher(ui: MapUi, onSelect: (String) -> Unit, onCreate: () -> Unit, onJoin: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.clickable { open = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(ui.group?.name ?: stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, stringResource(R.string.map_switch_group))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ui.groups.forEach { g ->
                DropdownMenuItem(
                    text = { Text(g.name, fontWeight = if (g.groupId == ui.group?.groupId) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { open = false; onSelect(g.groupId) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.start_join)) }, onClick = { open = false; onJoin() })
            DropdownMenuItem(text = { Text(stringResource(R.string.start_create)) }, onClick = { open = false; onCreate() })
        }
    }
}

/** Avatar marker that glides to its new position over 1 s (ARCHITECTURE §8). */
@Composable
private fun MemberMarker(m: MemberOnMap, now: Long, onClick: () -> Unit) {
    val l = m.latest ?: return
    val target = LatLng(l.lat, l.lng)
    val state = remember(m.member.userId) { MarkerState(target) }
    val progress = remember(m.member.userId) { Animatable(1f) }
    LaunchedEffect(target) {
        val from = state.position
        if (from == target) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(1f, tween(1_000)) {
            state.position = LatLng(from.latitude + (target.latitude - from.latitude) * value, from.longitude + (target.longitude - from.longitude) * value)
        }
        state.position = target
    }
    val fresh = freshness(l.ts, now)
    MarkerComposable(
        m.member.userId, m.member.avatarHash, m.avatar?.size ?: 0, fresh, m.member.color, m.member.name,
        state = state,
        anchor = Offset(0.5f, 0.5f),
        zIndex = if (m.isMe) 0f else 1f,
        onClick = { onClick(); true },
    ) {
        Avatar(m.member.name, m.avatar, parseColor(m.member.color), 48.dp, freshness = fresh)
    }
}

@Composable
private fun MemberList(members: List<MemberOnMap>, now: Long, onTap: (MemberOnMap) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth().height(420.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(members, key = { it.member.userId }) { m ->
            MemberRow(m, now, Modifier.clickable { onTap(m) })
        }
    }
}

@Composable
private fun MemberRow(m: MemberOnMap, now: Long, modifier: Modifier = Modifier) {
    val l = m.latest
    val fresh = l?.let { freshness(it.ts, now) } ?: Freshness.STALE
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(m.member.name, m.avatar, parseColor(m.member.color), 44.dp, freshness = fresh)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (m.isMe) stringResource(R.string.member_you, m.member.name) else m.member.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(statusLine(m, now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        l?.bat?.let { bat ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (l.chg) Icons.Default.BatteryFull else Icons.Default.BatteryStd, null,
                    Modifier.size(18.dp),
                    tint = if (bat <= 15 && !l.chg) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("$bat%", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** MAP-04 status line: "At Home · 2 h ago", "Driving · 42 km/h", "Paused", "Last seen 3 h ago"… */
@Composable
private fun statusLine(m: MemberOnMap, now: Long): String {
    val l = m.latest
    return when {
        m.member.paused -> stringResource(R.string.status_paused)
        !m.member.sharing -> stringResource(R.string.status_not_sharing)
        l == null -> stringResource(R.string.status_no_location)
        freshness(l.ts, now) == Freshness.STALE -> stringResource(R.string.status_last_seen, timeAgo(l.ts, now))
        m.place != null -> stringResource(R.string.status_at_place, m.place.name, timeAgo(l.ts, now))
        l.act == "DRIVING" && l.spd != null -> stringResource(R.string.status_driving, (l.spd * 3.6).roundToInt())
        else -> "${activityLabel(l.act)} · ${timeAgo(l.ts, now)}"
    }
}

@Composable
private fun activityLabel(act: String): String = when (act) {
    "STILL" -> stringResource(R.string.act_still)
    "WALKING" -> stringResource(R.string.act_walking)
    "RUNNING" -> stringResource(R.string.act_running)
    "CYCLING" -> stringResource(R.string.act_cycling)
    "DRIVING" -> stringResource(R.string.act_driving)
    else -> stringResource(R.string.act_unknown)
}

/** MAP-05: address, since when, battery, accuracy, activity; Directions and Call. */
@Composable
private fun MemberDetail(m: MemberOnMap, now: Long, vm: MapViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val l = m.latest
    var address by remember(l?.lat, l?.lng) { mutableStateOf<String?>(null) }
    LaunchedEffect(l?.lat, l?.lng) { if (l != null) address = vm.address(l.lat, l.lng) }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(m.member.name, m.avatar, parseColor(m.member.color), 56.dp, freshness = l?.let { freshness(it.ts, now) } ?: Freshness.STALE)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (m.isMe) stringResource(R.string.member_you, m.member.name) else m.member.name, style = MaterialTheme.typography.titleLarge)
                Text(statusLine(m, now), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.action_close)) }
        }
        if (l != null) {
            Text(address ?: stringResource(R.string.detail_address_loading), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.detail_updated, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(l.ts)), timeAgo(l.ts, now)),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                l.bat?.let { AssistChip(onClick = {}, label = { Text(stringResource(R.string.detail_battery, it) + if (l.chg) " ⚡" else "") }) }
                l.acc?.let { AssistChip(onClick = {}, label = { Text(stringResource(R.string.detail_accuracy, it.roundToInt())) }) }
                AssistChip(onClick = {}, label = { Text(activityLabel(l.act)) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (l != null && !m.isMe) {
                OutlinedButton(onClick = { openDirections(context, l.lat, l.lng, m.member.name) }) {
                    Icon(Icons.Default.Directions, null)
                    Text(" " + stringResource(R.string.detail_directions))
                }
            }
            if (m.member.phone.isNotBlank() && !m.isMe) {
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + m.member.phone)))
                }) {
                    Icon(Icons.Default.Call, null)
                    Text(" " + stringResource(R.string.detail_call))
                }
            }
        }
    }
}

private fun openDirections(context: android.content.Context, lat: Double, lng: Double, label: String) {
    val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lng"))
    try {
        context.startActivity(nav)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(label)})")))
    }
}

@Composable
private fun PausedBanner(until: Long, onResume: () -> Unit) {
    val text = if (until >= SettingsStore.PAUSE_FOREVER) stringResource(R.string.notif_paused_forever)
    else stringResource(R.string.notif_paused_until, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until)))
    Banner(text, stringResource(R.string.notif_resume), onResume)
}

@Composable
private fun Banner(text: String, action: String?, onAction: (() -> Unit)?) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f, fill = false).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}
