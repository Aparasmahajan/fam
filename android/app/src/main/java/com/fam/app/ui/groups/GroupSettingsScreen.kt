package com.fam.app.ui.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fam.app.R
import com.fam.app.core.db.AvatarDao
import com.fam.app.core.db.EndpointDao
import com.fam.app.core.db.GroupDao
import com.fam.app.core.db.GroupEntity
import com.fam.app.core.db.MemberEntity
import com.fam.app.core.db.StateDao
import com.fam.app.core.network.FamError
import com.fam.app.data.GroupRepository
import com.fam.app.data.Outcome
import com.fam.app.data.SharingRepository
import com.fam.app.data.StateRepository
import com.fam.app.ui.components.Avatar
import com.fam.app.ui.components.errorText
import com.fam.app.ui.components.parseColor
import com.fam.app.ui.components.timeAgo
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class GroupSettingsUi(
    val group: GroupEntity? = null,
    val members: List<MemberEntity> = emptyList(),
    val avatars: Map<String, ByteArray> = emptyMap(),
    val myUserId: String? = null,
) {
    val isAdmin get() = group?.myRole == "admin"
}

@HiltViewModel
class GroupSettingsViewModel @Inject constructor(
    groups: GroupDao,
    stateDao: StateDao,
    avatars: AvatarDao,
    endpoints: EndpointDao,
    private val repo: GroupRepository,
    private val sharing: SharingRepository,
    private val state: StateRepository,
    handle: SavedStateHandle,
) : ViewModel() {
    val groupId: String = checkNotNull(handle["groupId"])

    val ui: StateFlow<GroupSettingsUi> = combine(
        groups.observe(groupId), stateDao.observeMembers(groupId), avatars.observeAll(), endpoints.observeAll(),
    ) { g, members, avs, eps ->
        val byUser = members.associateBy { it.userId }
        GroupSettingsUi(
            group = g,
            members = members,
            avatars = avs.filter { a -> byUser[a.userId]?.avatarHash == a.hash }.associate { it.userId to it.jpeg },
            myUserId = g?.let { eps.firstOrNull { e -> e.url == it.endpointUrl }?.userId },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GroupSettingsUi())

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<FamError?>(null)
    val error = _error.asStateFlow()

    init {
        viewModelScope.launch { state.refresh(groupId) }
    }

    private fun run(action: suspend () -> Outcome<Unit>, onOk: () -> Unit = {}) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            when (val r = action()) {
                is Outcome.Ok -> onOk()
                is Outcome.Err -> _error.value = r.error
            }
            _busy.value = false
        }
    }

    fun clearError() { _error.value = null }
    fun setSharing(on: Boolean) = run({ sharing.setGroupSharing(groupId, on) })
    fun rename(name: String) = run({ repo.rename(groupId, name) })
    fun regenerateInvite(onOk: () -> Unit) = run({ repo.regenerateInvite(groupId) }, onOk)
    fun setRole(userId: String, admin: Boolean) = run({ repo.setRole(groupId, userId, admin) })
    fun remove(userId: String) = run({ repo.removeMember(groupId, userId) })
    fun leave(onOk: () -> Unit) = run({ repo.leave(groupId) }, onOk)
    fun delete(onOk: () -> Unit) = run({ repo.delete(groupId) }, onOk)
}

private sealed interface Confirm {
    data object Leave : Confirm
    data object Delete : Confirm
    data object Regenerate : Confirm
    data class Remove(val member: MemberEntity) : Confirm
    data object Rename : Confirm
}

/** GRP-07/10: members (name, avatar, role, sharing, last seen), admin actions, my sharing, leave/delete. */
@Composable
fun GroupSettingsScreen(onBack: () -> Unit, onInvite: (String) -> Unit, onLeft: () -> Unit, vm: GroupSettingsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val errText = error?.let { errorText(it) }
    LaunchedEffect(errText) { errText?.let { snackbar.showSnackbar(it); vm.clearError() } }
    val g = ui.group
    val now = System.currentTimeMillis()

    Scaffold(topBar = { BackBar(g?.name ?: "", onBack) }, snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        if (g == null) return@Scaffold
        LazyColumn(Modifier.padding(pad)) {
            item {
                ListItem(
                    headlineContent = { Text(g.name, style = MaterialTheme.typography.titleLarge) },
                    supportingContent = { Text(stringResource(if (ui.isAdmin) R.string.role_admin_you else R.string.role_member_you)) },
                    trailingContent = {
                        if (ui.isAdmin) IconButton(onClick = { confirm = Confirm.Rename }) { Icon(Icons.Default.Edit, stringResource(R.string.group_rename)) }
                    },
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.group_my_sharing)) },
                    supportingContent = { Text(stringResource(if (g.mySharing) R.string.group_my_sharing_on else R.string.group_my_sharing_off)) },
                    trailingContent = { Switch(checked = g.mySharing, onCheckedChange = vm::setSharing, enabled = !busy) },
                )
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onInvite(g.groupId) }) {
                        Icon(Icons.Default.PersonAdd, null)
                        Text(" " + stringResource(R.string.group_invite))
                    }
                    if (ui.isAdmin) OutlinedButton(onClick = { confirm = Confirm.Regenerate }, enabled = !busy) { Text(stringResource(R.string.group_new_code)) }
                }
                HorizontalDivider(Modifier.padding(top = 16.dp))
                Text(
                    stringResource(R.string.group_members, ui.members.size),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(ui.members, key = { it.userId }) { m ->
                MemberSettingsRow(m, ui, now, busy, onRole = { admin -> vm.setRole(m.userId, admin) }, onRemove = { confirm = Confirm.Remove(m) })
            }
            item {
                HorizontalDivider()
                TextButton(onClick = { confirm = Confirm.Leave }, enabled = !busy, modifier = Modifier.padding(8.dp)) {
                    Text(stringResource(R.string.group_leave), color = MaterialTheme.colorScheme.error)
                }
                if (ui.isAdmin) {
                    TextButton(onClick = { confirm = Confirm.Delete }, enabled = !busy, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(stringResource(R.string.group_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    when (val c = confirm) {
        null -> Unit
        Confirm.Rename -> RenameDialog(g?.name.orEmpty(), onDismiss = { confirm = null }) { vm.rename(it); confirm = null }
        else -> {
            val (title, text) = when (c) {
                Confirm.Leave -> stringResource(R.string.confirm_leave_title, g?.name.orEmpty()) to stringResource(R.string.confirm_leave_text)
                Confirm.Delete -> stringResource(R.string.confirm_delete_title, g?.name.orEmpty()) to stringResource(R.string.confirm_delete_text)
                Confirm.Regenerate -> stringResource(R.string.confirm_regenerate_title) to stringResource(R.string.confirm_regenerate_text)
                is Confirm.Remove -> stringResource(R.string.confirm_remove_title, c.member.name) to stringResource(R.string.confirm_remove_text)
                else -> "" to ""
            }
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text(title) },
                text = { Text(text) },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = null
                        when (c) {
                            Confirm.Leave -> vm.leave(onLeft)
                            Confirm.Delete -> vm.delete(onLeft)
                            Confirm.Regenerate -> vm.regenerateInvite { g?.let { onInvite(it.groupId) } }
                            is Confirm.Remove -> vm.remove(c.member.userId)
                            else -> Unit
                        }
                    }) { Text(stringResource(R.string.action_confirm)) }
                },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
    }
}

@Composable
private fun MemberSettingsRow(
    m: MemberEntity,
    ui: GroupSettingsUi,
    now: Long,
    busy: Boolean,
    onRole: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val isMe = m.userId == ui.myUserId
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(m.name, ui.avatars[m.userId], parseColor(m.color), 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if (isMe) stringResource(R.string.member_you, m.name) else m.name, style = MaterialTheme.typography.titleMedium)
            val parts = buildList {
                add(stringResource(if (m.role == "admin") R.string.role_admin else R.string.role_member))
                when {
                    m.paused -> add(stringResource(R.string.status_paused))
                    !m.sharing -> add(stringResource(R.string.status_not_sharing))
                }
                if (m.lastSeen > 0) add(stringResource(R.string.member_last_seen, timeAgo(m.lastSeen, now)))
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ui.isAdmin && !isMe) {
            IconButton(onClick = { menu = true }, enabled = !busy) { Icon(Icons.Default.MoreVert, stringResource(R.string.member_actions)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (m.role == "admin") R.string.member_make_member else R.string.member_make_admin)) },
                    onClick = { menu = false; onRole(m.role != "admin") },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.member_remove), color = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onRemove() },
                )
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.group_rename)) },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
