package com.fam.app.ui.onboarding

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fam.app.R
import com.fam.app.core.prefs.Profile
import com.fam.app.ui.components.Avatar
import com.fam.app.ui.components.AvatarCodec
import com.fam.app.ui.components.parseColor

const val MAX_NAME = 30

/** Name (required, 1–30), avatar from gallery or camera, optional phone (SET-01, ONB-02). */
@Composable
fun ProfileForm(profile: Profile, onChange: (Profile) -> Unit) {
    val context = LocalContext.current
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { AvatarCodec.fromUri(context, it) }?.let { onChange(profile.copy(avatarBase64 = it)) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        bmp?.let { onChange(profile.copy(avatarBase64 = AvatarCodec.fromBitmap(it))) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Avatar(profile.name, AvatarCodec.decode(profile.avatarBase64), parseColor("#1E88E5"), 96.dp)
        Row {
            TextButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Icon(Icons.Default.PhotoLibrary, null)
                Text(" " + stringResource(R.string.profile_gallery))
            }
            TextButton(onClick = { camera.launch(null) }) {
                Icon(Icons.Default.PhotoCamera, null)
                Text(" " + stringResource(R.string.profile_camera))
            }
            if (profile.avatarBase64.isNotEmpty()) {
                TextButton(onClick = { onChange(profile.copy(avatarBase64 = "")) }) { Text(stringResource(R.string.profile_remove_photo)) }
            }
        }
        OutlinedTextField(
            value = profile.name,
            onValueChange = { onChange(profile.copy(name = it.take(MAX_NAME))) },
            label = { Text(stringResource(R.string.profile_name)) },
            supportingText = { Text("${profile.name.trim().length}/$MAX_NAME") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = profile.phone,
            onValueChange = { v -> onChange(profile.copy(phone = v.filter { it.isDigit() || it in "+ ()-" }.take(20))) },
            label = { Text(stringResource(R.string.profile_phone)) },
            supportingText = { Text(stringResource(R.string.profile_phone_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

fun Profile.isValid() = name.trim().length in 1..MAX_NAME && (phone.isBlank() || phone.trim().length >= 3)
