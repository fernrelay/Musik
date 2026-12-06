package com.qingyin.a306player.playback

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.qingyin.a306player.audio.EqualizerConfig
import com.qingyin.a306player.audio.EqualizerRuntime
import com.qingyin.a306player.diagnostics.AudioDiagnosticsRecorder
import com.qingyin.a306player.diagnostics.AudioDiagnosticsRegistry
import com.qingyin.a306player.diagnostics.DiagnosticRenderersFactory
import com.qingyin.a306player.storage.NcmDataSource
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Optional read-only acceptance fixtures, copied to app-private files/qa before running.
 * No sample music is committed or included in the APK. Tests produce muted audio. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LocalPlaybackTest {
    @Test fun flacPlaysAndSeeks() = verify("sample.flac",false)
    @Test fun mp3PlaysAndSeeks() = verify("sample.mp3",false)
    @Test fun ncmPlaysAndSeeks() = verify("sample.ncm",true)
    private fun verify(name: String, ncm: Boolean) {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val file=File(context.filesDir,"qa/$name")
        assumeTrue("Provide read-only test fixture in app files/qa",file.isFile)
        val ready=CountDownLatch(1)
        val failure=AtomicReference<PlaybackException?>()
        lateinit var player: ExoPlayer
        EqualizerRuntime.config=EqualizerConfig(false,IntArray(10),"flat")
        instrumentation.runOnMainSync {
            player=ExoPlayer.Builder(context,DiagnosticRenderersFactory(context,AudioDiagnosticsRecorder(context)).setEnableAudioFloatOutput(true)).build()
            player.volume=0f
            player.addListener(object: Player.Listener {
                override fun onPlaybackStateChanged(state: Int) { if(state==Player.STATE_READY) ready.countDown() }
                override fun onPlayerError(error: PlaybackException) { failure.set(error);ready.countDown() }
            })
            val item=MediaItem.fromUri(Uri.fromFile(file))
            if(ncm) player.setMediaSource(ProgressiveMediaSource.Factory(NcmDataSource.Factory(context.contentResolver)).createMediaSource(item))
            else player.setMediaItem(item)
            player.prepare();player.play()
        }
        try {
            assertTrue("Decode timeout: $name",ready.await(20,TimeUnit.SECONDS))
            assertNull("Decode error: ${failure.get()}",failure.get())
            fun awaitPlayback(minimumPosition: Long) {
                val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5)
                var advanced=false
                while(System.nanoTime()<deadline && !advanced) {
                    instrumentation.runOnMainSync {
                        assertNull(player.playerError)
                        advanced=player.isPlaying && player.currentPosition>minimumPosition
                    }
                    if(!advanced) Thread.sleep(50)
                }
                assertTrue("Audio clock did not advance within 5 seconds: $name",advanced)
            }
            // STATE_READY precedes hardware playout. Await its clock, not a fixed sleep.
            awaitPlayback(100)
            instrumentation.runOnMainSync {
                assertTrue("Playback must advance",player.currentPosition>100)
                assertTrue("Duration must be usable",player.duration>30000)
                player.seekTo(15000)
            }
            awaitPlayback(15100)
            instrumentation.runOnMainSync {
                assertNull(player.playerError)
                assertTrue("Seek must reach requested position",player.currentPosition>=15000)
                assertTrue(player.isPlaying)
                val actual=AudioDiagnosticsRegistry.state.value.audioTrackActual
                assertEquals(C.ENCODING_PCM_FLOAT,actual?.encoding)
                android.util.Log.i("QingyinTest","$name plays/seeks: position=${player.currentPosition}, duration=${player.duration}, output=$actual")
            }
        } finally { instrumentation.runOnMainSync { player.release() } }
    }
}
