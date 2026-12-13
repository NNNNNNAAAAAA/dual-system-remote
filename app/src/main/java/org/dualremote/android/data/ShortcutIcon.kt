package org.dualremote.android.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.roundToInt

private const val ICON_EDGE = 96

internal fun readShortcutIcon(resolver: ContentResolver, uri: Uri): String? {
    val bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val (width, height) = iconDimensions(info.size.width, info.size.height)
            decoder.setTargetSize(width, height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 2 * ICON_EDGE) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        val (width, height) = iconDimensions(decoded.width, decoded.height)
        Bitmap.createScaledBitmap(decoded, width, height, true)
    }
    val bytes = ByteArrayOutputStream()
    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) return null
    return Base64.getEncoder().encodeToString(bytes.toByteArray())
}

internal fun shortcutIconBitmap(icon: String): Bitmap? {
    if (icon.isEmpty()) return null
    return runCatching {
        val bytes = Base64.getDecoder().decode(icon)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}

private fun iconDimensions(width: Int, height: Int): Pair<Int, Int> {
    val scale = minOf(1.0, ICON_EDGE.toDouble() / maxOf(width, height))
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}
