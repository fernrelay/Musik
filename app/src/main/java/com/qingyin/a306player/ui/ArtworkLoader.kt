package com.qingyin.a306player.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.qingyin.a306player.storage.ContentUriRandomAccessSource
import com.qingyin.core.ncm.NcmHeaderParser


object ArtworkLoader {
    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    fun cached(uri: Uri, ncm: Boolean, maxEdge: Int, modified: Long = 0): Bitmap? =
        cache.get("$uri:$ncm:${maxEdge.coerceIn(64,720)}:$modified")

    fun load(context: Context, uri: Uri, ncm: Boolean, maxEdge: Int = 720, modified: Long = 0): Bitmap? {
        val edge=maxEdge.coerceIn(64,720)
        val key="$uri:$ncm:$edge:$modified"
        cache.get(key)?.let { return it }
        val bytes = if (ncm) {
            ContentUriRandomAccessSource(context.contentResolver, uri).use { source ->
                val info = NcmHeaderParser.parse(source).info
                if (info.coverLength !in 1..(8L * 1024 * 1024)) return null
                val bytes = ByteArray(info.coverLength.toInt())
                var done = 0
                while (done < bytes.size) {
                    val count = source.readAt(info.coverOffset + done, bytes, done, bytes.size - done)
                    if (count <= 0) return null
                    done += count
                }
                bytes
            }
        } else {
            val retriever = MediaMetadataRetriever()
            try { retriever.setDataSource(context, uri); retriever.embeddedPicture } finally { retriever.release() }
        } ?: return null
        if (bytes.size > 8 * 1024 * 1024) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > edge) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize=sample }) ?: return null
        cache.put(key, bitmap)
        return bitmap
    }
}
