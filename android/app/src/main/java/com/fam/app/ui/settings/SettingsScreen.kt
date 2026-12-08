package com.fam.app.ui.settings

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fam.app.BuildConfig
import com.fam.app.R
import com.fam.app.core.db.GroupDao
import com.fam.app.core.network.ApiClient
import com.fam.app.core.network.ApiResult
import com.fam.app.core.network.FamError
import com.fam.app.core.prefs.Profile
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.core.util.Clock
import com.fam.app.core.util.FileLogTree
import com.fam.app.data.LocationRepository
import com.fam.app.data.Outcome
import com.fam.app.data.SharingRepository
import com.fam.app.ui.components.Avatar
import com.fam.app.ui.components.AvatarCodec
import com.fam.app.ui.components.ErrorLine
import com.fam.app.ui.components.LoadingButton
import com.fam.app.ui.components.errorText
import com.fam.app.ui.components.parseColor
import com.fam.app.ui.groups.BackBar
import com.fam.app.ui.onboarding.ProfileForm
import com.fam.app.ui.onboarding.isValid
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface TestResult {
    data class Ok(val apiVersion: Int, val ms: Long) : TestResult
    data class Err(val error: FamError, val ms: Long) : TestResult
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val sharing: SharingRepository,
    private val locations: LocationRepository,
    private val api: ApiClient,
    private val clock: Clock,
    groups: GroupDao,
) : ViewModel() {
    val profile = settings.profile.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Profile())
    val pausedUntil = settings.pausedUntil.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)
    val endpoint = settings.defaultEndpoint.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")
    val groups = groups.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _queued = MutableStateFlow(0)
    val queued = _queued.asStateFlow()
    private val _test = MutableStateFlow<TestResult?>(null)
    val test = _test.asStateFlow()
    private val _testing = MutableStateFlow(false)
    val testing = _testing.asStateFlow()
    private val _error = MutableStateFlow<FamError?>(null)
    val error = _error.asStateFlow()

    init {
        viewModelScope.launch { _queued.value = locations.queued() }
    }

    fun now() = clock.now()

    fun pause(forMs: Long?) = viewModelScope.launch {
        val until = if (forMs == null) SettingsStore.PAUSE_FOREVER else clock.now() + forMs
        (sharing.setPausedUntil(until) as? Outcome.Err)?.let { _error.value = it.error }
    }

    fun resume() = viewModelScope.launch { (sharing.setPausedUntil(0) as? Outcome.Err)?.let { _error.value = it.error } }

    fun saveProfile(p: Profile, then: () -> Unit) = viewModelScope.launch {
        val r = sharing.updateProfile(p.copy(name = p.name.trim(), phone = p.phone.trim()))
        if (r is Outcome.Err) _error.value = r.error else then()
    }

    fun setEndpoint(url: String) = viewModelScope.launch { settings.setEndpointOverride(url) }

    fun testConnection() {
        if (_testing.value) return
        _testing.value = true
        viewModelScope.launch {
            val started = clock.now()
            val r = api.health(endpoint.value)
            val ms = clock.now() - started
            _test.value = when (r) {
                is ApiResult.Success -> TestResult.Ok(r.data.apiVersion, ms)
                is ApiResult.Failure -> TestResult.Err(r.error, ms)
            }
            _testing.value = false
        }
    }
}

/** SET-01/03/04 + pause and groups. */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onEditProfile: () -> Unit,
    onGroup: (String) -> Unit,
    onPermissions: () -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
) {
    val profile by vm.profile.collectAsStateWithLifecycle()
    val paused by vm.pausedUntil.collectAsStateWithLifecycle()
    val endpoint by vm.endpoint.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val queued by vm.queued.collectAsStateWithLifecycle()
    val test by vm.test.collectAsStateWithLifecycle()
    val testing by vm.testing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var editingEndpoint by remember { mutableStateOf(false) }
    val now = vm.now()

    Scaffold(topBar = { BackBar(stringResource(R.string.settings_title), onBack) }) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState())) {
            ListItem(
                leadingContent = { Avatar(profile.name, AvatarCodec.decode(profile.avatarBase64), parseColor("#1E88E5"), 48.dp) },
                headlineContent = { Text(profile.name) },
                supportingContent = { Text(profile.phone.ifBlank { stringResource(R.string.settings_no_phone) }) },
                trailingContent = { TextButton(onClick = onEditProfile) { Text(stringResource(R.string.action_edit)) } },
            )
            HorizontalDivider()

            Section(stringResource(R.string.settings_sharing))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (paused > now) {
                    Text(
                        if (paused >= SettingsStore.PAUSE_FOREVER) stringResource(R.string.notif_paused_forever)
                        else stringResource(R.string.notif_paused_until, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(paused))),
                    )
                    Button(onClick = { vm.resume() }) { Text(stringResource(R.string.notif_resume)) }
                } else {
                    Text(stringResource(R.string.settings_sharing_on))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.pause(60 * 60 * 1000L) }) { Text(stringResource(R.string.notif_pause_1h)) }
                        OutlinedButton(onClick = { vm.pause(null) }) { Text(stringResource(R.string.settings_pause_forever)) }
                    }
                }
                ErrorLine(error)
                TextButton(onClick = onPermissions) { Text(stringResource(R.string.settings_permissions)) }
            }
            HorizontalDivider()

            Section(stringResource(R.string.settings_groups))
            groups.forEach { g ->
                ListItem(
                    headlineContent = { Text(g.name) },
                    supportingContent = {
                        Text(stringResource(if (g.mySharing) R.string.group_my_sharing_on else R.string.group_my_sharing_off))
                    },
                    modifier = Modifier.clickable { onGroup(g.groupId) },
                )
            }
            HorizontalDivider()

            Section(stringResource(R.string.settings_advanced))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editingEndpoint) {
                    var draft by remember { mutableStateOf(endpoint) }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text(stringResource(R.string.settings_endpoint)) },
                        supportingText = { Text(stringResource(R.string.settings_endpoint_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row {
                        TextButton(onClick = { vm.setEndpoint(draft); editingEndpoint = false }) { Text(stringResource(R.string.action_save)) }
                        TextButton(onClick = { vm.setEndpoint(""); editingEndpoint = false }) { Text(stringResource(R.string.settings_endpoint_reset)) }
                    }
                } else {
                    Text(stringResource(R.string.settings_endpoint), style = MaterialTheme.typography.labelMedium)
                    Text(endpoint.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { editingEndpoint = true }) { Text(stringResource(R.string.action_edit)) }
                }
                LoadingButton(stringResource(R.string.debug_test_connection), testing) { vm.testConnection() }
                when (val t = test) {
                    is TestResult.Ok -> Text(stringResource(R.string.settings_test_ok, t.apiVersion, t.ms))
                    is TestResult.Err -> Text("${errorText(t.error)} (${t.ms} ms)", color = MaterialTheme.colorScheme.error)
                    null -> Unit
                }
                Text(stringResource(R.string.settings_queued, queued), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    val file = FileLogTree.export(context)
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            null,
                        ),
                    )
                }) { Text(stringResource(R.string.settings_export_logs)) }
            }
            HorizontalDivider()

            Section(stringResource(R.string.settings_about))
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.debug_build, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
                Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.settings_licenses), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
}

/** Profile editing from Settings (SET-01): saved locally and pushed to every endpoint. */
@Composable
fun EditProfileScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val saved by vm.profile.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var draft by remember(saved) { mutableStateOf(saved) }
    Scaffold(topBar = { BackBar(stringResource(R.string.profile_edit_title), onBack) }) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ProfileForm(draft) { draft = it }
            ErrorLine(error)
            Button(onClick = { vm.saveProfile(draft, onBack) }, enabled = draft.isValid(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}
