package com.qingyin.a306player.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.qingyin.a306player.diagnostics.PlaybackExtras
import org.json.JSONArray
import org.json.JSONObject

class PlaybackStateStore(context: Context) {
    private val preferences = context.getSharedPreferences("qingyin-playback", Context.MODE_PRIVATE)

    private val checkpoint = context.getSharedPreferences("qingyin-playback-position", Context.MODE_PRIVATE)
    private var savedTimeline: androidx.media3.common.Timeline? = null

    private var localQueue = false

    fun save(player: Player) {
        // An online queue must not erase or mis-index the user's local checkpoint.
        val timeline = player.currentTimeline
        if (savedTimeline !== timeline) {
            localQueue = (0 until player.mediaItemCount).none {
                val item = player.getMediaItemAt(it)
                item.mediaId.startsWith("kugou:") || item.mediaMetadata.extras?.getBoolean(PlaybackExtras.IS_QQ_ONLINE, false) == true
            }
            if (localQueue) saveQueue(player)
            savedTimeline = timeline
        }
        if (!localQueue) return
        checkpoint.edit()
            .putInt(KEY_INDEX, player.currentMediaItemIndex)
            .putLong(KEY_POSITION, player.currentPosition.coerceAtLeast(0L))
            .putBoolean(KEY_SHUFFLE, player.shuffleModeEnabled)
            .putInt(KEY_REPEAT, player.repeatMode)
            .apply()
    }

    private fun saveQueue(player: Player) {
        val items = JSONArray()
        for (index in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(index)
            val configuration = item.localConfiguration ?: continue
            val extras = item.mediaMetadata.extras
            items.put(JSONObject().apply {
                put("id", item.mediaId)
                put("uri", configuration.uri.toString())
                put("mime", configuration.mimeType ?: "")
                put("title", item.mediaMetadata.title?.toString().orEmpty())
                put("artist", item.mediaMetadata.artist?.toString().orEmpty())
                put("album", item.mediaMetadata.albumTitle?.toString().orEmpty())
                put("ncm", extras?.getBoolean(PlaybackExtras.IS_NCM, false) == true)
                put("format", extras?.getString(PlaybackExtras.SOURCE_FORMAT).orEmpty())
                put("sampleRate", extras?.getInt(PlaybackExtras.SAMPLE_RATE, -1) ?: -1)
                put("bitDepth", extras?.getInt(PlaybackExtras.BIT_DEPTH, -1) ?: -1)
                put("channels", extras?.getInt(PlaybackExtras.CHANNELS, -1) ?: -1)
                put("lyricUri", extras?.getString(PlaybackExtras.LYRIC_URI).orEmpty())
            })
        }
        preferences.edit().putString(KEY_QUEUE, items.toString()).apply()
    }

    fun restore(player: Player) {
        val raw = preferences.getString(KEY_QUEUE, null) ?: return
        val json = runCatching { JSONArray(raw) }.getOrNull() ?: return
        val items = buildList {
            for (index in 0 until json.length()) {
                val item = json.optJSONObject(index)?.toMediaItem() ?: continue
                add(item)
            }
        }
        if (items.isEmpty()) return
        val savedState=if(checkpoint.contains(KEY_INDEX)) checkpoint else preferences
        val startIndex = savedState.getInt(KEY_INDEX, 0).coerceIn(0, items.lastIndex)
        val position = savedState.getLong(KEY_POSITION, 0L).coerceAtLeast(0L)
        val shuffle = savedState.getBoolean(KEY_SHUFFLE, false)
        val repeat = savedState.getInt(KEY_REPEAT, Player.REPEAT_MODE_ALL)
        player.setMediaItems(items, startIndex, position)
        player.shuffleModeEnabled = shuffle
        player.repeatMode = repeat
        // Restoring metadata and position must not unexpectedly start loud playback.
        player.playWhenReady = false
    }

    private fun JSONObject.toMediaItem(): MediaItem? {
        val uri = optString("uri").takeIf { it.isNotBlank() } ?: return null
        val extras = Bundle().apply {
            putBoolean(PlaybackExtras.IS_NCM, optBoolean("ncm", false))
            putString(PlaybackExtras.SOURCE_FORMAT, optString("format"))
            optInt("sampleRate", -1).takeIf { it > 0 }?.let { putInt(PlaybackExtras.SAMPLE_RATE, it) }
            optInt("bitDepth", -1).takeIf { it > 0 }?.let { putInt(PlaybackExtras.BIT_DEPTH, it) }
            optInt("channels", -1).takeIf { it > 0 }?.let { putInt(PlaybackExtras.CHANNELS, it) }
            optString("lyricUri").takeIf { it.isNotBlank() }?.let { putString(PlaybackExtras.LYRIC_URI, it) }
        }
        return MediaItem.Builder()
            .setMediaId(optString("id", uri))
            .setUri(Uri.parse(uri))
            .setMimeType(optString("mime").ifBlank { "audio/*" })
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(optString("title"))
                    .setArtist(optString("artist"))
                    .setAlbumTitle(optString("album"))
                    .setExtras(extras)
                    .build()
            )
            .build()
    }

    companion object {
        private const val KEY_QUEUE = "queue"
        private const val KEY_INDEX = "index"
        private const val KEY_POSITION = "positionMs"
        private const val KEY_SHUFFLE = "shuffle"
        private const val KEY_REPEAT = "repeatMode"
    }
}
