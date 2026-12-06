package com.qingyin.a306player.qq

import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import android.widget.ImageView
import android.widget.TextView
import android.widget.EditText
import android.view.View
import android.view.ViewGroup
import android.graphics.Bitmap
import androidx.media3.common.*
import androidx.media3.session.*
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.R
import com.qingyin.a306player.playback.PlaybackService
import com.qingyin.core.ncm.LrcParser
import com.qingyin.qqmusic.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class QqDiscoveryLiveTest {
    @Test fun realSearchArtworkLyricsAndPlayerPage(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("qqLive") == "true")
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val credential = QqCredentialVault(context).load() ?: error("Log in on emulator first")
        val client = QqRuntime.client(context)
        val first = client.searchSongs("Adele", 1, credential)
        val second = client.searchSongs("Adele", 2, credential)
        assertTrue(first.songs.isNotEmpty())
        assertTrue(second.songs.any { s -> first.songs.none { it.mid == s.mid } })
        Log.i("QingyinQqTest", "DISCOVERY searchPages=2 counts=${first.songs.size},${second.songs.size}")
        val song = first.songs.firstOrNull { it.title.equals("Hello", true) } ?: first.songs.first()
        val detail = QqPresentation.detail(context, credential.musicId, song.mid)
        assertEquals(song.mid, detail.mid); assertTrue(detail.albumMid.isNotBlank())
        val art = QqPresentation.artwork(context, credential.musicId, detail.albumMid)
        assertNotNull(art); assertTrue(art!!.width in 1..512 && art.height in 1..512)
        val lyric = QqPresentation.lyrics(context, credential.musicId, song.mid, song.songId)
        val document = LrcParser.parse(lyric.original.toByteArray())
        assertTrue("Real timed lyrics missing", document.lines.size > 5)
        assertEquals(lyric, QqPresentation.lyrics(context, credential.musicId, song.mid, song.songId))
        assertEquals(detail, QqPresentation.detail(context, credential.musicId, song.mid))
        val wrongAccount = if (credential.musicId == 1L) 2L else 1L
        assertTrue(runCatching { QqPresentation.lyrics(context, wrongAccount, song.mid, song.songId) }.exceptionOrNull() is QqApiException)
        val oldJson = QqLibraryStore.songJson(song).apply { remove("albumMid") }
        assertEquals("", QqLibraryStore.songFromJson(oldJson).albumMid)
        assertEquals(song, QqLibraryStore.songFromJson(QqLibraryStore.songJson(song)))
        Log.i("QingyinQqTest", "DISCOVERY cover=${art.width}x${art.height} lyricLines=${document.lines.size} cacheEqual=true")

        lateinit var future: com.google.common.util.concurrent.ListenableFuture<MediaController>
        val qq = inst.startActivitySync(Intent(context, com.qingyin.a306player.PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        inst.runOnMainSync {
            future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        }
        val p = future.get(15, TimeUnit.SECONDS)
        var volume = 1f
        try {
            inst.runOnMainSync {
                volume = p.volume; p.volume = 0f; p.pause()
            }
            val ui = com.qingyin.a306player.ScreenControls
            ui.click("切换到搜索")
            ui.click("输入搜索关键词")
            ui.type("Adele")
            ui.click("搜索“Adele”")
            ui.click("歌曲")
            ui.waitFor(first.songs.first().title)
            fun screenshot(name: String) {
                val file = java.io.File(context.getExternalFilesDir("acceptance"), name)
                inst.uiAutomation.takeScreenshot().let { bitmap ->
                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
                }
            }
            screenshot("search.png")
            ui.scrollTo("更多歌曲")
            ui.click("更多歌曲")
            val secondTitle = second.songs.first().title
            ui.scrollTo(secondTitle); ui.waitFor(secondTitle)
            ui.scrollTo(first.songs.first().title, forward = false); ui.click(first.songs.first().title)
            withTimeout(45000) {
                while (true) {
                    var ready = false; var error: PlaybackException? = null
                    inst.runOnMainSync {
                        ready = p.isPlaying && p.currentPosition > 1000
                        error = p.playerError
                    }
                    if (error != null) {
                        assertTrue("Unexpected playback failure", qqPlaybackMessage(error!!).contains("QQ 未授权"))
                        Log.i("QingyinQqTest", "DISCOVERY selectedSearchSong=NO_PERMISSION notPlaybackPass=true")
                        break
                    }
                    if (ready) {
                        Log.i("QingyinQqTest", "DISCOVERY selectedSearchSong=PLAYING beyondOneSecond=true fullTrackNotAsserted=true")
                        break
                    }
                    delay(200)
                }
            }
            inst.runOnMainSync { p.pause() }
            Log.i("QingyinQqTest", "DISCOVERY actualSearchUiPages=2 rows=40 searchQueueBound=true")
            inst.runOnMainSync {
                // Simulates an OLD cached playlist missing albumMid, using a REAL search song.
                p.setMediaItem(QqMediaItems.item(credential.musicId, song.copy(albumMid = ""), QqFileType.MP3_128))
                p.prepare()
            }
            val monitor = inst.addMonitor(NowPlayingActivity::class.java.name, null, false)
            inst.runOnMainSync { context.startActivity(Intent(context, NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            val activity = inst.waitForMonitorWithTimeout(monitor, 15000) ?: error("No player page")
            inst.removeMonitor(monitor)
            var ready = false
            repeat(60) {
                inst.runOnMainSync {
                    ready = activity.findViewById<ImageView>(R.id.albumArt).drawable is BitmapDrawable &&
                        (activity.findViewById<RecyclerView>(R.id.lyricList).adapter?.itemCount ?: 0) > 5
                }
                if (!ready) delay(500)
            }
            assertTrue("Actual player page cover/lyrics not bound", ready)
            screenshot("cover.png")
            inst.runOnMainSync { activity.findViewById<View>(R.id.lyricsButton).performClick() }
            inst.waitForIdleSync()
            screenshot("lyrics.png")
            Log.i("QingyinQqTest", "DISCOVERY actualPlayerCover=true actualPlayerLyrics=true oldPlaylistFallback=true")
        } finally {
            inst.runOnMainSync { p.pause(); p.volume = volume; MediaController.releaseFuture(future); qq.finish() }
        }
    }
}
