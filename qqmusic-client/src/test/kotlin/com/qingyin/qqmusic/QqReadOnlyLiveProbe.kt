package com.qingyin.qqmusic

import kotlinx.coroutines.CancellationException

/**
 * Opt-in helper for a parent-owned Android instrumentation test, not an automatically executed test.
 * Supply a client and credential obtained from the app's current credential store on the device.
 * This JVM module has no Android instrumentation target: the parent may include this source in its
 * androidTest source set. Never pass credentials via arguments/logcat, or print exception messages.
 * Only the returned map is safe to log. No playlist mutation, playback URL, or credential output.
 */
suspend fun runQqReadOnlyLiveProbe(client: QqMusicClient, credential: QqCredential): Map<String, String> {
    val summary = linkedMapOf<String, String>()
    suspend fun <T> read(stage: String, call: suspend () -> T): T? = try {
        call().also { summary["$stage.status"] = "OK" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: QqApiException) {
        summary["$stage.status"] = e.kind.name
        null
    } catch (_: Exception) {
        summary["$stage.status"] = "UNEXPECTED_ERROR"
        null
    }

    for (page in 1..2) {
        read("discovery$page") { client.discoverPlaylists(credential, page) }?.let { items ->
            summary["discovery$page.count"] = items.size.toString()
            summary["discovery$page.validIds"] = items.all { it.id > 0 }.toString()
            summary["discovery$page.readOnlyKind"] = items.all { it.kind == QqPlaylist.Kind.DISCOVERED }.toString()
        }
    }
    val songs = read("daily") { client.dailySongs(credential) }
    songs?.let {
        summary["daily.count"] = it.size.toString()
        summary["daily.validIds"] = it.all { song -> song.mid.isNotBlank() && (song.songId ?: 0) > 0 }.toString()
        summary["daily.uniqueMids"] = (it.distinctBy { song -> song.mid }.size == it.size).toString()
        summary["daily.nonnegativeDurations"] = it.all { song -> (song.durationMs ?: -1) >= 0 }.toString()
    }
    val first = songs?.firstOrNull()
    if (first == null) {
        summary["songData.status"] = "SKIPPED_NO_DAILY_SONG"
    } else {
        read("songData") { client.songDetail(first.mid, credential) }?.let {
            summary["songData.sameMid"] = (it.mid == first.mid).toString()
            summary["songData.validId"] = ((it.songId ?: 0) > 0).toString()
            summary["songData.hasTitle"] = it.title.isNotBlank().toString()
            summary["songData.hasArtists"] = it.artists.isNotBlank().toString()
            summary["songData.hasAlbumMid"] = it.albumMid.isNotBlank().toString()
        }
    }
    return summary.toMap()
}
