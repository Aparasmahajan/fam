package com.fam.app.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.fam.app.R
import com.fam.app.core.app.AppStatus
import com.fam.app.core.db.GroupDao
import com.fam.app.core.prefs.SettingsStore
import com.fam.app.ui.groups.CreateGroupScreen
import com.fam.app.ui.groups.GroupSettingsScreen
import com.fam.app.ui.groups.InviteScreen
import com.fam.app.ui.groups.JoinScreen
import com.fam.app.ui.groups.StartScreen
import com.fam.app.ui.map.MapScreen
import com.fam.app.ui.onboarding.OnboardingScreen
import com.fam.app.ui.onboarding.PermissionsScreen
import com.fam.app.ui.settings.EditProfileScreen
import com.fam.app.ui.settings.SettingsScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** Where the app opens: null while loading. */
enum class Start { ONBOARDING, NO_GROUPS, MAP }

@HiltViewModel
class RootViewModel @Inject constructor(settings: SettingsStore, groups: GroupDao, status: AppStatus) : ViewModel() {
    val start: StateFlow<Start?> = combine(settings.onboarded, groups.observeAll()) { onboarded, all ->
        when {
            !onboarded -> Start.ONBOARDING
            all.isEmpty() -> Start.NO_GROUPS
            else -> Start.MAP
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val upgradeRequired = status.upgradeRequired
}

private object Routes {
    const val ONBOARDING = "onboarding"
    const val START = "start"
    const val MAP = "map"
    const val CREATE = "create"
    const val JOIN = "join?code={code}"
    const val INVITE = "invite/{groupId}"
    const val GROUP = "group/{groupId}"
    const val SETTINGS = "settings"
    const val PROFILE = "profile"
    const val PERMISSIONS = "permissions"

    fun join(code: String? = null) = if (code == null) "join" else "join?code=$code"
    fun invite(groupId: String) = "invite/$groupId"
    fun group(groupId: String) = "group/$groupId"
}

@Composable
fun FamNavHost(vm: RootViewModel = hiltViewModel()) {
    val start by vm.start.collectAsStateWithLifecycle()
    val upgrade by vm.upgradeRequired.collectAsStateWithLifecycle()
    // Decided once: changing a NavHost's start destination later would reset its back stack.
    // After that, screens navigate explicitly (e.g. create → invite → map).
    var initial by rememberSaveable { mutableStateOf<Start?>(null) }
    if (initial == null && start != null) initial = start
    val first = initial
    when {
        upgrade -> UpgradeRequired()
        first == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> NavGraph(rememberNavController(), first)
    }
}

@Composable
private fun NavGraph(nav: NavHostController, start: Start) {
    val startRoute = when (start) {
        Start.ONBOARDING -> Routes.ONBOARDING
        Start.NO_GROUPS -> Routes.START
        Start.MAP -> Routes.MAP
    }
    fun goHome() = nav.navigate(Routes.MAP) { popUpTo(0) { inclusive = true } }
    fun goStart() = nav.navigate(Routes.START) { popUpTo(0) { inclusive = true } }
    fun back() {
        if (nav.previousBackStackEntry != null) nav.popBackStack() else goHome()
    }

    NavHost(nav, startDestination = startRoute) {
        composable(Routes.ONBOARDING) { OnboardingScreen(onFinished = ::goStart) }
        composable(Routes.START) {
            StartScreen(onCreate = { nav.navigate(Routes.CREATE) }, onJoin = { nav.navigate(Routes.join()) })
        }
        composable(Routes.CREATE) {
            CreateGroupScreen(onBack = { nav.popBackStack() }, onCreated = { gid ->
                nav.navigate(Routes.invite(gid)) { popUpTo(0) { inclusive = true } }
            })
        }
        composable(Routes.JOIN, arguments = listOf(navArgument("code") { type = NavType.StringType; nullable = true })) {
            JoinScreen(onBack = { nav.popBackStack() }, onJoined = ::goHome)
        }
        composable(Routes.INVITE, arguments = listOf(navArgument("groupId") { type = NavType.StringType })) {
            InviteScreen(onDone = { back() })
        }
        composable(Routes.MAP) {
            MapScreen(
                onGroupSettings = { nav.navigate(Routes.group(it)) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onCreate = { nav.navigate(Routes.CREATE) },
                onJoin = { nav.navigate(Routes.join()) },
                onFixPermissions = { nav.navigate(Routes.PERMISSIONS) },
                onNoGroups = ::goStart,
            )
        }
        composable(Routes.GROUP, arguments = listOf(navArgument("groupId") { type = NavType.StringType })) {
            GroupSettingsScreen(
                onBack = { nav.popBackStack() },
                onInvite = { nav.navigate(Routes.invite(it)) },
                onLeft = ::goHome,
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onEditProfile = { nav.navigate(Routes.PROFILE) },
                onGroup = { nav.navigate(Routes.group(it)) },
                onPermissions = { nav.navigate(Routes.PERMISSIONS) },
            )
        }
        composable(Routes.PROFILE) { EditProfileScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.PERMISSIONS) { PermissionsScreen(onDone = { nav.popBackStack() }) }
    }
}

/** BKD-05: blocking screen; tracking keeps running in the background. */
@Composable
private fun UpgradeRequired() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.upgrade_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(stringResource(R.string.upgrade_text), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
    }
}
