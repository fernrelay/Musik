package com.qingyin.a306player.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.qingyin.a306player.data.LocalTrackEntity
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** One background loader for library covers; never reads embedded art on the UI thread. */
object TrackCoverLoader {
    private val executor = Executors.newFixedThreadPool(2)
    private val failed = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    fun load(context: Context, track: LocalTrackEntity, callback: (Bitmap) -> Unit) {
        if (!track.readable || track.documentUri in failed) return
        val appContext = context.applicationContext
        executor.execute {
            val bitmap = runCatching {
                ArtworkLoader.load(
                    appContext,
                    Uri.parse(track.documentUri),
                    track.extension.equals("ncm", ignoreCase = true),
                    80,
                )
            }.getOrNull()
            if (bitmap == null) {
                failed += track.documentUri
            } else {
                callback(bitmap)
            }
        }
    }
}
