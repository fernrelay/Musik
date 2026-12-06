package com.qingyin.a306player.ui.glass

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.MediaItem
import com.qingyin.a306player.diagnostics.PlaybackExtras
import com.qingyin.a306player.ui.ArtworkLoader
import com.qingyin.a306player.ui.GaussianBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Small LRU of already-blurred backdrops. The caller only ever draws the bitmap;
 * no list row owns a RenderEffect and no frame performs convolution.
 */
object GlassBlurCache {
    /** Sharp source for lens capture. Kept separate from the menu blur cache. */
    suspend fun sharp(context: Context, item: MediaItem): Bitmap? {
        val extras = item.mediaMetadata.extras
        return withContext(Dispatchers.IO) {
            ArtworkLoader.load(context, item.localConfiguration?.uri ?: Uri.parse(item.mediaId),
                extras?.getBoolean(PlaybackExtras.IS_NCM) == true, 640)
        }
    }
    private const val MaxEntries = 4
    private const val MaxBytes = 16 * 1024 * 1024
    private const val MaxEdgePx = 128

    private data class Entry(val bitmap: Bitmap, val bytes: Int)

    private val lock = Any()
    private val entries = object : LinkedHashMap<String, Entry>(MaxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean {
            return size > MaxEntries
        }
    }
    private var bytes = 0

    private fun get(key: String): Bitmap? = synchronized(lock) {
        entries[key]?.bitmap
    }

    private fun put(key: String, bitmap: Bitmap) = synchronized(lock) {
        entries.remove(key)?.let { bytes -= it.bytes }
        val size = bitmap.byteCount
        entries[key] = Entry(bitmap, size)
        bytes += size
        val iterator = entries.entries.iterator()
        while ((bytes > MaxBytes || entries.size > MaxEntries) && iterator.hasNext()) {
            val next = iterator.next()
            bytes -= next.value.bytes
            iterator.remove()
        }
    }

    /**
     * Blurred, 128px-max backdrop for local media. QQ/online items intentionally
     * fall back to the ambient background: this prototype must not start a network
     * request or read an account just to draw a menu.
     */
    suspend fun load(context: Context, item: MediaItem?): Bitmap? {
        if (item == null) return null
        val extras = item.mediaMetadata.extras
        if (extras?.getBoolean(PlaybackExtras.IS_QQ_ONLINE) == true) return null
        val uri = item.localConfiguration?.uri ?: runCatching { Uri.parse(item.mediaId) }.getOrNull()
            ?: return null
        if (uri.scheme.isNullOrBlank() || uri.scheme == "http" || uri.scheme == "https") return null
        val key = "${item.mediaId}|$uri|${item.mediaMetadata.artworkUri}"
        get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val source = ArtworkLoader.load(
                context,
                uri,
                extras?.getBoolean(PlaybackExtras.IS_NCM) == true,
                MaxEdgePx,
            ) ?: return@withContext null
            val edge = max(source.width, source.height)
            val scaled = if (edge > MaxEdgePx) {
                val ratio = MaxEdgePx.toFloat() / edge
                Bitmap.createScaledBitmap(
                    source,
                    (source.width * ratio).toInt().coerceAtLeast(1),
                    (source.height * ratio).toInt().coerceAtLeast(1),
                    true,
                )
            } else source
            val blurred = GaussianBlur.blur(scaled, 5)
            put(key, blurred)
            blurred
        }
    }
}
