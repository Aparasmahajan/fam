package com.fam.app.ui.groups

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fam.app.R
import com.fam.app.core.db.GroupDao
import com.fam.app.core.invite.Invite
import com.fam.app.core.invite.InviteCodec
import com.fam.app.core.network.ErrorCode
import com.fam.app.core.network.FamError
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.data.GroupRepository
import com.fam.app.data.Outcome
import com.fam.app.ui.components.ErrorLine
import com.fam.app.ui.components.LoadingButton
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackBar(title: String, onBack: (() -> Unit)?) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) }
        },
    )
}

/** Shown when the user has no group yet. */
@Composable
fun StartScreen(onCreate: () -> Unit, onJoin: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Default.GroupAdd, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.start_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.start_body), textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        Button(onClick = onJoin, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.start_join)) }
        OutlinedButton(onClick = onCreate, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.start_create)) }
    }
}

// ---------------- create ----------------

data class CreateState(
    val name: String = "",
    val createCode: String = "",
    val needsCode: Boolean = false,
    val loading: Boolean = false,
    val error: FamError? = null,
)

@HiltViewModel
class CreateGroupViewModel @Inject constructor(private val repo: GroupRepository) : ViewModel() {
    private val _state = MutableStateFlow(CreateState())
    val state: StateFlow<CreateState> = _state.asStateFlow()

    init {
        viewModelScope.launch { _state.update { it.copy(needsCode = repo.createNeedsCode()) } }
    }

    fun onName(v: String) = _state.update { it.copy(name = v.take(40), error = null) }
    fun onCode(v: String) = _state.update { it.copy(createCode = v.take(20), error = null) }

    fun create(onCreated: (String) -> Unit) {
        val s = _state.value
        if (s.loading || s.name.isBlank()) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val r = repo.create(s.name, s.createCode)) {
                is Outcome.Ok -> {
                    _state.update { it.copy(loading = false) }
                    onCreated(r.value)
                }
                is Outcome.Err -> _state.update {
                    // The server knows best whether the create code is needed (e.g. after leaving every group).
                    val needs = it.needsCode || (r.error.code == ErrorCode.FORBIDDEN && r.error.message?.contains("create code") == true)
                    it.copy(loading = false, error = r.error, needsCode = needs)
                }
            }
        }
    }
}

@Composable
fun CreateGroupScreen(onBack: () -> Unit, onCreated: (String) -> Unit, vm: CreateGroupViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Scaffold(topBar = { BackBar(stringResource(R.string.create_title), onBack) }) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = s.name,
                onValueChange = vm::onName,
                label = { Text(stringResource(R.string.create_name)) },
                placeholder = { Text(stringResource(R.string.create_name_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            if (s.needsCode) {
                OutlinedTextField(
                    value = s.createCode,
                    onValueChange = vm::onCode,
                    label = { Text(stringResource(R.string.create_code)) },
                    supportingText = { Text(stringResource(R.string.create_code_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ErrorLine(s.error)
            LoadingButton(stringResource(R.string.create_action), s.loading, enabled = s.name.isNotBlank()) { vm.create(onCreated) }
        }
    }
}

// ---------------- join ----------------

data class JoinState(
    val input: String = "",
    val loading: Boolean = false,
    val error: FamError? = null,
    val fromClipboard: Boolean = false,
)

@HiltViewModel
class JoinViewModel @Inject constructor(
    private val repo: GroupRepository,
    private val settings: SettingsStore,
    handle: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(JoinState(input = handle.get<String>("code").orEmpty()))
    val state: StateFlow<JoinState> = _state.asStateFlow()

    fun onInput(v: String) = _state.update { it.copy(input = v, error = null, fromClipboard = false) }

    /** GRP-04: an invite string on the clipboard prefills the field. */
    fun offerClipboard(text: String?) {
        if (text != null && _state.value.input.isBlank() && InviteCodec.containsInvite(text)) {
            _state.update { it.copy(input = text.trim(), fromClipboard = true) }
        }
    }

    fun join(onJoined: () -> Unit) {
        val s = _state.value
        if (s.loading) return
        viewModelScope.launch {
            val invite: Invite? = InviteCodec.parse(s.input, settings.defaultEndpointNow())
            if (invite == null) {
                _state.update { it.copy(error = FamError(ErrorCode.INVITE_INVALID)) }
                return@launch
            }
            _state.update { it.copy(loading = true, error = null) }
            when (val r = repo.join(invite)) {
                is Outcome.Ok -> {
                    _state.update { it.copy(loading = false) }
                    onJoined()
                }
                is Outcome.Err -> _state.update { it.copy(loading = false, error = r.error) }
            }
        }
    }
}

@Composable
fun JoinScreen(onBack: (() -> Unit)?, onJoined: () -> Unit, vm: JoinViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        vm.offerClipboard(cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString())
    }
    Scaffold(topBar = { BackBar(stringResource(R.string.join_title), onBack) }) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.join_body))
            OutlinedTextField(
                value = s.input,
                onValueChange = vm::onInput,
                label = { Text(stringResource(R.string.join_code)) },
                supportingText = { if (s.fromClipboard) Text(stringResource(R.string.join_from_clipboard)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { scanQr(context) { vm.onInput(it) } }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.QrCodeScanner, null)
                Text(" " + stringResource(R.string.join_scan))
            }
            // Consent line (PRV / Play policy): joining means this group sees your location.
            Text(
                stringResource(R.string.join_consent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ErrorLine(s.error)
            LoadingButton(stringResource(R.string.join_action), s.loading, enabled = s.input.isNotBlank()) { vm.join(onJoined) }
        }
    }
}

/** Google code scanner (ML Kit): runs in Play services, so the app needs no camera permission. */
private fun scanQr(context: Context, onText: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    val scanner = GmsBarcodeScanning.getClient(context, options)
    scanner.startScan().addOnSuccessListener { code -> code.rawValue?.let(onText) }
}

// ---------------- invite ----------------

data class InviteState(val groupName: String = "", val code: String = "", val expires: Long = 0, val inviteString: String = "")

@HiltViewModel
class InviteViewModel @Inject constructor(groups: GroupDao, settings: SettingsStore, handle: SavedStateHandle) : ViewModel() {
    private val groupId: String = checkNotNull(handle["groupId"])

    val state: StateFlow<InviteState> = combine(groups.observe(groupId), settings.defaultEndpoint) { g, _ ->
        if (g == null) InviteState()
        else InviteState(g.name, g.inviteCode, g.inviteExpires, InviteCodec.encode(Invite(g.endpointUrl, g.inviteCode)))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InviteState())
}

@Composable
fun InviteScreen(onDone: () -> Unit, vm: InviteViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val qr = remember(s.inviteString) { if (s.inviteString.isEmpty()) null else qrBitmap(s.inviteString, 640) }
    val now = System.currentTimeMillis()
    Scaffold(topBar = { BackBar(stringResource(R.string.invite_title, s.groupName), onDone) }) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(24.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.invite_body), textAlign = TextAlign.Center)
            Text(
                s.code.chunked(3).joinToString(" "),
                fontSize = 40.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp,
            )
            if (s.expires > 0) {
                Text(
                    if (s.expires > now) stringResource(R.string.invite_expires, DateUtils.getRelativeTimeSpanString(s.expires, now, DateUtils.MINUTE_IN_MILLIS).toString())
                    else stringResource(R.string.invite_expired),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s.expires > now) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
            qr?.let {
                Image(it.asImageBitmap(), stringResource(R.string.invite_qr), Modifier.size(260.dp).background(Color.White).padding(8.dp))
            }
            Button(
                onClick = {
                    val text = context.getString(R.string.invite_share_text, s.groupName, s.code, s.inviteString)
                    context.startActivity(
                        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null),
                    )
                },
                enabled = s.code.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Share, null)
                Text(" " + stringResource(R.string.invite_share))
            }
            OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_done)) }
        }
    }
}

/** QR code for the invite string (ZXing). */
fun qrBitmap(text: String, size: Int): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i -> if (matrix[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
