package com.qingyin.a306player.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.diagnostics.PlaybackExtras

object PlaybackMediaItem {
    fun fromTrack(track: LocalTrackEntity): MediaItem {
        val extras = Bundle().apply {
            putBoolean(PlaybackExtras.IS_NCM, track.extension.equals("ncm", ignoreCase = true))
            putString(PlaybackExtras.SOURCE_FORMAT, track.format)
            track.lyricUri?.let { putString(PlaybackExtras.LYRIC_URI, it) }
            track.sampleRate?.let { putInt(PlaybackExtras.SAMPLE_RATE, it) }
            track.bitDepth?.let { putInt(PlaybackExtras.BIT_DEPTH, it) }
            track.channels?.let { putInt(PlaybackExtras.CHANNELS, it) }
        }
        return MediaItem.Builder()
            .setMediaId(track.documentUri)
            .setUri(track.documentUri)
            .setMimeType(track.format.mimeType())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .setExtras(extras)
                    .build()
            )
            .build()
    }

    fun isNcm(item: MediaItem): Boolean =
        item.mediaMetadata.extras?.getBoolean(PlaybackExtras.IS_NCM, false) == true

    private fun String.mimeType(): String = when (lowercase()) {
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "wav", "wave" -> "audio/wav"
        "ogg", "oga", "opus" -> "audio/ogg"
        else -> "audio/*"
    }
}
