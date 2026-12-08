package com.fam.app.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fam.app.R

/** ONB-04 steps, in order. Activity recognition arrives with adaptive tracking in Phase 3. */
enum class PermStep(val icon: ImageVector, val title: Int, val why: Int, val ifDenied: Int) {
    LOCATION(Icons.Default.MyLocation, R.string.perm_location_title, R.string.perm_location_why, R.string.perm_location_denied),
    BACKGROUND(Icons.Default.LocationOn, R.string.perm_background_title, R.string.perm_background_why, R.string.perm_background_denied),
    NOTIFICATIONS(Icons.Default.Notifications, R.string.perm_notif_title, R.string.perm_notif_why, R.string.perm_notif_denied),
    BATTERY(Icons.Default.BatteryChargingFull, R.string.perm_battery_title, R.string.perm_battery_why, R.string.perm_battery_denied),
}

fun isGranted(context: Context, step: PermStep): Boolean {
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    return when (step) {
        PermStep.LOCATION -> has(Manifest.permission.ACCESS_FINE_LOCATION)
        PermStep.BACKGROUND -> Build.VERSION.SDK_INT < 29 || has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        PermStep.NOTIFICATIONS -> Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS)
        PermStep.BATTERY -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }
}

/**
 * One permission at a time, each behind a rationale screen (ONB-04). A refusal explains the consequence and
 * offers system settings (ONB-05); the app keeps working in a reduced mode, so every step can be skipped.
 */
// BatteryLife: a location sharing app is a permitted use of the direct exemption request.
// InlinedApi: the background/notification steps are only requested on the API levels that have them (isGranted).
@SuppressLint("BatteryLife", "InlinedApi")
@Composable
fun PermissionsScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var index by rememberSaveable { mutableIntStateOf(0) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var recheck by remember { mutableIntStateOf(0) }
    val steps = PermStep.entries
    val step = steps.getOrNull(index)

    fun advance() {
        denied = false
        index++
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it } && step != null && isGranted(context, step)) advance() else denied = true
    }
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        recheck++
    }

    // Skip steps that are already granted (also after returning from system settings).
    LaunchedEffect(index, recheck) {
        while (index < steps.size && isGranted(context, steps[index])) {
            denied = false
            index++
        }
        if (index >= steps.size) onDone()
    }
    if (step == null) return

    fun request() {
        when (step) {
            PermStep.LOCATION -> launcher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
            PermStep.BACKGROUND -> if (isGranted(context, PermStep.LOCATION)) {
                launcher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            } else {
                denied = true // background location needs foreground location first
            }
            PermStep.NOTIFICATIONS -> launcher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            PermStep.BATTERY -> settingsLauncher.launch(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName)),
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.perm_progress, index + 1, steps.size), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(24.dp))
        Icon(step.icon, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(step.title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(if (denied) step.ifDenied else step.why),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = if (denied) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(32.dp))
        if (!denied) {
            Button(onClick = ::request, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.perm_allow)) }
        } else {
            OutlinedButton(
                onClick = {
                    settingsLauncher.launch(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.perm_open_settings)) }
        }
        TextButton(onClick = ::advance, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.perm_skip)) }
    }
}
