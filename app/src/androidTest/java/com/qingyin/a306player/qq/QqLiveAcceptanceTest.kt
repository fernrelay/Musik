package com.qingyin.a306player.qq

import android.content.ComponentName
import android.content.Intent
import android.util.Log
import androidx.media3.common.*
import androidx.media3.session.*
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.playback.PlaybackService
import com.qingyin.qqmusic.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Explicit opt-in. Uses only the existing device vault. Never exports credentials/URLs/music. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class QqLiveAcceptanceTest {
    @Test fun realAccountLibraryAndServicePlayback(): Unit = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        assumeTrue("Pass -e qqLive true only on the user's authorized device", InstrumentationRegistry.getArguments().getString("qqLive") == "true")
        val context = inst.targetContext
        val credential = QqCredentialVault(context).load()
        assertNotNull("Existing login required on device; no credentials in test arguments", credential)
        Log.i("QingyinQqTest", "SESSION loginType=${credential!!.loginType} inferredType=${if(credential.musicKey.startsWith("W_X")) 1 else 2}")
        val client = QqRuntime.client(context)
        val store = QqLibraryStore(QqLibraryDatabase.get(context).snapshots(), client)
        val playlists = try { store.syncPlaylists(credential!!) }
            catch(e: Exception) { throw AssertionError("LIST_SYNC_${(e as? QqApiException)?.kind ?: e.javaClass.simpleName}") }
        assertTrue("Real playlists empty", playlists.isNotEmpty())
        Log.i("QingyinQqTest", "REAL_LISTS count=${playlists.size} created=${playlists.count { it.kind == QqPlaylist.Kind.CREATED }} liked=${playlists.count { it.kind == QqPlaylist.Kind.LIKED }} favorite=${playlists.count { it.kind == QqPlaylist.Kind.FAVORITE }}")
        val all = mutableListOf<QqSong>()
        for (list in playlists.take(8)) {
            val songs = try { store.syncSongs(credential!!, list) }
                catch(e: Exception) { throw AssertionError("SONG_SYNC_${(e as? QqApiException)?.kind ?: e.javaClass.simpleName}") }
            assertEquals(songs, store.songs(credential!!.musicId, list)?.first)
            all += songs
            Log.i("QingyinQqTest", "REAL_SONGS kind=${list.kind} count=${songs.size} CACHE_EQUAL=true")
        }
        assertTrue("No songs", all.isNotEmpty())
        val candidates = all.distinctBy { it.mid }.filter { (it.durationMs ?: 0) > 40000 }
            .sortedBy { if (it.title == "泡沫") 0L else it.durationMs }
        var chosen: QqSong? = null
        val quality = QqFileType.valueOf(InstrumentationRegistry.getArguments().getString("qqQuality") ?: "FLAC")
        for (s in candidates.take(3)) {
            try {
                val source = client.resolveStream(credential!!, s, quality)
                Log.i("QingyinQqTest", "AUTH result=${source.resultCode} format=${source.actualFormat} tls=${source.url.startsWith("https://")} mediaMid=${s.mediaMid.isNotBlank()}")
                chosen = s; break
            } catch(e: QqApiException) { Log.i("QingyinQqTest", "AUTH_DENIED kind=${e.kind} business=${e.businessCode}") }
        }
        assertNotNull("No authorized $quality URL among three bounded candidates", chosen)
        lateinit var future: com.google.common.util.concurrent.ListenableFuture<MediaController>
        inst.runOnMainSync {
            context.startActivity(Intent(context, QqVerificationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        }
        val p = future.get(15, TimeUnit.SECONDS)
        var oldVolume = 1f
        try {
            inst.runOnMainSync {
                oldVolume = p.volume; p.volume = 0f
                p.repeatMode = Player.REPEAT_MODE_OFF; p.shuffleModeEnabled = false
                p.setMediaItems(listOf(QqMediaItems.item(credential!!.musicId, chosen!!, quality)))
                p.prepare(); p.play()
            }
            fun await(seconds: Long, predicate: () -> Boolean) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
                var done = false
                while (!done && System.nanoTime() < deadline) {
                    inst.runOnMainSync {
                        p.playerError?.let { e ->
                            val safe = generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }
                                .firstOrNull { it.matches(Regex("QQ_[A-Za-z0-9_]+")) }
                            throw AssertionError("SERVICE_${e.errorCodeName}_${safe ?: "NO_DETAIL"}")
                        }
                        done = predicate()
                    }
                    if (!done) Thread.sleep(100)
                }
                assertTrue("Service playback deadline exceeded", done)
            }
            await(60) { p.isPlaying && p.currentPosition > 1000 }
            var duration = 0L
            inst.runOnMainSync {
                duration = p.duration
                val format = p.currentTracks.groups.flatMap { g -> (0 until g.length).filter { g.isTrackSelected(it) }.map { g.getTrackFormat(it) } }.firstOrNull { it.sampleMimeType?.startsWith("audio/") == true }
                assertEquals("Must observe decoder input, not requested filename", if(quality == QqFileType.FLAC) "audio/flac" else "audio/mpeg", format?.sampleMimeType)
                assertTrue("Full duration must match catalog, not preview", kotlin.math.abs(duration - chosen!!.durationMs!!) < 3000)
                Log.i("QingyinQqTest", "SERVICE_READY mime=${format?.sampleMimeType} rate=${format?.sampleRate} durationMs=$duration positionMs=${p.currentPosition}")
                p.seekTo(duration / 2)
            }
            await(30) { p.isPlaying && p.currentPosition > duration / 2 + 500 }
            inst.runOnMainSync { Log.i("QingyinQqTest", "MID_SEEK_OK positionMs=${p.currentPosition}"); p.seekTo((duration - 4000).coerceAtLeast(0)) }
            await(30) { p.playbackState == Player.STATE_ENDED }
            Log.i("QingyinQqTest", "END_AFTER_SEEK_OK continuousFullTrack=false audibleQuality=false")
            if (InstrumentationRegistry.getArguments().getString("qqContinuous") == "true") {
                inst.runOnMainSync { p.seekTo(0); p.play() }
                await(30) { p.isPlaying && p.currentPosition in 1..5000 }
                Log.i("QingyinQqTest", "CONTINUOUS_START durationMs=$duration muted=true")
                await((duration / 1000 + 30).coerceAtMost(600)) { p.playbackState == Player.STATE_ENDED }
                inst.runOnMainSync {
                    assertTrue(p.currentPosition >= duration - 1000)
                    Log.i("QingyinQqTest", "CONTINUOUS_END positionMs=${p.currentPosition} durationMs=$duration audibleQuality=false")
                }
            }
        } finally {
            inst.runOnMainSync { p.pause(); p.volume = oldVolume; p.release() }
        }
    }
}
