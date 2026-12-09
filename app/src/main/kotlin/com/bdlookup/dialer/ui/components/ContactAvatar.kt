package com.bdlookup.dialer.ui.components

import androidx.core.net.toUri
import android.app.ActivityManager
import android.content.ContentUris
import android.provider.ContactsContract
import android.util.Log
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Byte-bounded photo cache: 1/16 of the app's heap class (e.g. 16 MB on a 256 MB device), sized by
 * actual bitmap bytes. Entries are keyed by URI + decoded pixel size, so a larger avatar never
 * reuses a tiny thumbnail and vice versa.
 */
private object ContactPhotoMemoryCache {
    @Volatile
    private var cache: LruCache<String, Bitmap>? = null

    private fun cache(context: Context): LruCache<String, Bitmap> = cache ?: synchronized(this) {
        cache ?: run {
            val memoryClassMb = context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 128
            val maxBytes = (memoryClassMb * 1024 * 1024 / 16).coerceAtLeast(4 * 1024 * 1024)
            object : LruCache<String, Bitmap>(maxBytes) {
                override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
            }.also { cache = it }
        }
    }

    fun get(context: Context, key: String): Bitmap? = cache(context).get(key)

    fun put(context: Context, key: String, bitmap: Bitmap) {
        cache(context).put(key, bitmap)
    }
}

/**
 * Reads the photo bytes ONCE. ContactsProvider serves photos through pipes / memory files that can
 * only be read a single time, so the old "open twice (bounds, then pixels)" approach returned null
 * on many devices (e.g. Vivo / Android 16) and every avatar fell back to initials.
 */
internal fun readPhotoBytes(context: Context, uri: Uri): ByteArray? {
    val resolver = context.contentResolver
    val direct = runCatching { resolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
    if (direct != null && direct.isNotEmpty()) return direct
    // Fallback: ContactsContract's own helper for .../contacts/<id>/photo style URIs.
    val contactId = uri.pathSegments.let { seg ->
        val idx = seg.indexOf("contacts")
        if (idx >= 0 && idx + 1 < seg.size) seg[idx + 1].toLongOrNull() else null
    } ?: return null
    val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
    return runCatching {
        ContactsContract.Contacts.openContactPhotoInputStream(resolver, contactUri, true)?.use { it.readBytes() }
    }.getOrNull()
}

/** Decodes photo [bytes] downsampled to roughly [targetPx] (power-of-two inSampleSize, never upscaled). */
internal fun decodeSampled(bytes: ByteArray, targetPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565 // avatars are opaque & small: half the memory of ARGB_8888
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

@Composable
fun ContactAvatar(
    name: String,
    photoUri: String?,
    accentColor: Color,
    size: Dp = 40.dp,
    fontSize: TextUnit = 15.sp,
    borderWidth: Dp = 1.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val targetPx = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(32)
    val cacheKey = photoUri?.let { "$it@$targetPx" }
    val initialBitmap = cacheKey?.let { ContactPhotoMemoryCache.get(context, it)?.asImageBitmap() }

    val loadedBitmap by produceState(initialValue = initialBitmap, photoUri, targetPx) {
        if (photoUri.isNullOrBlank() || cacheKey == null) {
            value = null
            return@produceState
        }
        ContactPhotoMemoryCache.get(context, cacheKey)?.let {
            value = it.asImageBitmap()
            return@produceState
        }
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = readPhotoBytes(context, photoUri.toUri())
                if (bytes == null) Log.w("ContactAvatar", "No photo bytes for contact photo uri")
                bytes?.let { decodeSampled(it, targetPx) }
            }.onFailure { Log.w("ContactAvatar", "Photo decode failed: ${it.javaClass.simpleName}") }.getOrNull()
        }
        if (decoded != null) ContactPhotoMemoryCache.put(context, cacheKey, decoded)
        value = decoded?.asImageBitmap()
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(accentColor.copy(alpha = 0.16f))
            .border(borderWidth, accentColor.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = loadedBitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                // Decorative: the name is already announced by the row's text (avoids double TalkBack reads).
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "#"
            Text(
                text = initial,
                color = accentColor,
                fontWeight = FontWeight.Black,
                fontSize = fontSize,
            )
        }
    }
}
