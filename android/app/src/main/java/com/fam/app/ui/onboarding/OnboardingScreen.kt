package com.fam.app.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fam.app.R
import com.fam.app.core.prefs.Profile
import com.fam.app.core.prefs.SettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class OnboardingViewModel @Inject constructor(private val settings: SettingsStore) : ViewModel() {
    private val _profile = MutableStateFlow(Profile())
    val profile = _profile.asStateFlow()

    init {
        viewModelScope.launch { _profile.value = settings.profileNow() }
    }

    fun onProfile(p: Profile) {
        _profile.value = p
    }

    fun saveProfile(then: () -> Unit) = viewModelScope.launch {
        val p = _profile.value
        settings.setProfile(p.copy(name = p.name.trim(), phone = p.phone.trim()))
        then()
    }

    fun finish(then: () -> Unit) = viewModelScope.launch {
        settings.setOnboarded()
        then()
    }
}

/** ONB-01 → ONB-02 → ONB-04: intro slides, profile, permissions. */
@Composable
fun OnboardingScreen(onFinished: () -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    when (step) {
        0 -> IntroPager(onNext = { step = 1 })
        1 -> {
            val profile by vm.profile.collectAsStateWithLifecycle()
            Column(
                Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.profile_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.profile_subtitle), style = MaterialTheme.typography.bodyMedium)
                ProfileForm(profile, vm::onProfile)
                Button(
                    onClick = { vm.saveProfile { step = 2 } },
                    enabled = profile.isValid(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.action_continue)) }
            }
        }
        else -> PermissionsScreen(onDone = { vm.finish(onFinished) })
    }
}

private data class Slide(val icon: androidx.compose.ui.graphics.vector.ImageVector, val title: Int, val body: Int)

@Composable
private fun IntroPager(onNext: () -> Unit) {
    val slides = listOf(
        Slide(Icons.Default.Share, R.string.intro1_title, R.string.intro1_body),
        Slide(Icons.Default.Groups, R.string.intro2_title, R.string.intro2_body),
        Slide(Icons.Default.NotificationsActive, R.string.intro3_title, R.string.intro3_body),
    )
    val pager = rememberPagerState { slides.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            val s = slides[page]
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(s.icon, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(32.dp))
                Text(stringResource(s.title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(s.body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
            repeat(slides.size) { i ->
                Spacer(
                    Modifier.padding(4.dp).size(8.dp).clip(CircleShape).background(
                        if (pager.currentPage == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                )
            }
        }
        Button(
            onClick = {
                if (pager.currentPage < slides.lastIndex) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } else onNext()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (pager.currentPage < slides.lastIndex) R.string.action_next else R.string.action_get_started)) }
    }
}
