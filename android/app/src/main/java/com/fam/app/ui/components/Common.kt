package com.fam.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fam.app.R
import com.fam.app.core.location.Freshness
import com.fam.app.core.network.ErrorCode
import com.fam.app.core.network.FamError
import java.io.ByteArrayOutputStream
import kotlin.math.min

/** Member color from the server ("#1E88E5"); grey if missing or malformed. */
fun parseColor(hex: String): Color = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrDefault(Color(0xFF9E9E9E))

/**
 * Circular avatar with a colored ring (MAP-01/02): solid when fresh, faded when aging, grey when stale.
 * Falls back to initials when there is no picture.
 */
@Composable
fun Avatar(
    name: String,
    jpeg: ByteArray?,
    color: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    freshness: Freshness = Freshness.FRESH,
) {
    val bitmap = remember(jpeg) { jpeg?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    val ring = when (freshness) {
        Freshness.FRESH -> color
        Freshness.AGING -> color.copy(alpha = 0.45f)
        Freshness.STALE -> Color(0xFF9E9E9E)
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White)
            .border(size / 12, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap.asImageBitmap(),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size - size / 6).clip(CircleShape),
                alpha = if (freshness == Freshness.STALE) 0.6f else 1f,
            )
        } else {
            Box(
                Modifier.size(size - size / 6).clip(CircleShape).background(ring.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    initials(name),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value / 2.8f).sp,
                )
            }
        }
    }
}

fun initials(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

/** "just now" / "5 min. ago" / "2 hr. ago" (localized by the system). */
@Composable
fun timeAgo(ts: Long, now: Long): String =
    if (now - ts < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.just_now)
    else DateUtils.getRelativeTimeSpanString(ts, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** User-facing text for an error (ARCHITECTURE §12). */
@Composable
fun errorText(e: FamError): String = when (e.code) {
    ErrorCode.NETWORK -> stringResource(R.string.err_network)
    ErrorCode.RATE_LIMITED, ErrorCode.LOCK_TIMEOUT, ErrorCode.INTERNAL -> stringResource(R.string.err_busy)
    ErrorCode.INVITE_INVALID -> stringResource(R.string.err_invite_invalid)
    ErrorCode.INVITE_EXPIRED -> stringResource(R.string.err_invite_expired)
    ErrorCode.GROUP_FULL -> stringResource(R.string.err_group_full)
    ErrorCode.LIMIT_REACHED -> stringResource(R.string.err_limit)
    ErrorCode.AUTH_INVALID -> stringResource(R.string.err_auth)
    ErrorCode.NOT_MEMBER -> stringResource(R.string.err_not_member)
    ErrorCode.UPGRADE_REQUIRED -> stringResource(R.string.err_upgrade)
    ErrorCode.INVALID_ENDPOINT -> stringResource(R.string.err_endpoint)
    ErrorCode.MALFORMED_RESPONSE -> stringResource(R.string.err_malformed)
    ErrorCode.FORBIDDEN -> when {
        e.message?.contains("create code") == true -> stringResource(R.string.err_create_code)
        e.message?.contains("needs an admin") == true -> stringResource(R.string.err_last_admin)
        else -> stringResource(R.string.err_forbidden)
    }
    else -> stringResource(R.string.err_generic, e.code.name)
}

@Composable
fun ErrorLine(error: FamError?) {
    if (error != null) Text(errorText(error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun LoadingButton(text: String, loading: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled && !loading, modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(text)
        }
    }
}

/** ONB-02: any picture → 128×128 center-cropped JPEG, base64 (≈ 5–10 KB, far below the 45k-char cell limit). */
object AvatarCodec {
    private const val SIZE = 128

    fun fromUri(context: Context, uri: Uri): String? = runCatching {
        val bmp = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                val s = info.size
                val scale = maxOf(1, min(s.width, s.height) / (SIZE * 2))
                d.setTargetSize(s.width / scale, s.height / scale)
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val sample = maxOf(1, min(bounds.outWidth, bounds.outHeight) / (SIZE * 2))
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }
        bmp?.let { fromBitmap(it) }
    }.getOrNull()

    fun fromBitmap(src: Bitmap): String {
        val side = min(src.width, src.height)
        val cropped = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(cropped, SIZE, SIZE, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun decode(b64: String): ByteArray? =
        if (b64.isBlank()) null else runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
}
