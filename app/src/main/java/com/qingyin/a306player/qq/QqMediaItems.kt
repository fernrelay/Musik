package com.qingyin.a306player.qq

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.qingyin.a306player.diagnostics.PlaybackExtras
import com.qingyin.qqmusic.QqArtwork
import com.qingyin.qqmusic.QqSong
import com.qingyin.qqmusic.QqFileType

internal object QqMediaItems {
    internal fun item(account: Long, song: QqSong, quality: QqFileType): MediaItem {
        val uri = Uri.Builder().scheme("qingyin-qq").authority(account.toString()).appendPath(song.mid)
            .appendQueryParameter("media", song.mediaMid).appendQueryParameter("type", song.songType.toString())
            .appendQueryParameter("quality", quality.name).build()
        val extras = Bundle().apply {
            putBoolean(PlaybackExtras.IS_QQ_ONLINE, true); putString(PlaybackExtras.SOURCE_FORMAT, "在线 / 待解码确认")
            putString("qqMediaMid",song.mediaMid)
            putInt("qqSongType",song.songType)
            putLong("qqDurationMs", song.durationMs ?: 0); putLong("qqSongId", song.songId ?: 0); putString("qqAlbumMid", song.albumMid)
        }
        return MediaItem.Builder().setMediaId("qq:$account:${song.mid}").setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(song.title).setArtist(song.artists).setAlbumTitle(song.album)
                .setArtworkUri(QqArtwork.url(song.albumMid)?.let(Uri::parse)).setExtras(extras).build()).build()
    }
}
