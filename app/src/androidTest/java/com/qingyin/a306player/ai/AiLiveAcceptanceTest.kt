package com.qingyin.a306player.ai

import android.content.*
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.playback.PlaybackService
import com.qingyin.a306player.ui.PodMenuRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** Opt-in ONLY after the user configures a real key and consents on device. No secret is exported. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AiLiveAcceptanceTest {
    private fun walk(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap { walk(v.getChildAt(it)) } else emptyList()
    @Test fun checkAndScanAlreadyAuthorizedLibrary()=runBlocking {
        val i=InstrumentationRegistry.getInstrumentation(); val c=i.targetContext
        val db=com.qingyin.a306player.data.MusicLibraryDatabase.get(c)
        val trees=db.musicTreeDao().all()
        val grants=c.contentResolver.persistedUriPermissions.count { it.isReadPermission }
        val before=db.localTrackDao().count()
        i.sendStatus(0,Bundle().apply { putString("stream","\nAI_PREFLIGHT indexed=$before trees=${trees.size} readGrants=$grants keySaved=${AiPreferences(c).configured} consent=${AiPreferences(c).consent}\n") })
        if(before==0 && trees.isNotEmpty() && InstrumentationRegistry.getArguments().getString("prepareLibrary")=="true") {
            com.qingyin.a306player.data.LibraryIndexer(c.contentResolver,db).scanAll { p ->
                if(p.processed%100==0) i.sendStatus(0,Bundle().apply { putString("stream","\nAI_SCAN processed=${p.processed} discovered=${p.discovered}\n") })
            }
        }
        i.sendStatus(0,Bundle().apply { putString("stream","\nAI_PREFLIGHT_FINAL indexed=${db.localTrackDao().count()} readable=${LocalMusicCatalog(c).overview().count}\n") })
    }
    @Test fun realLibraryRecommendationAndOptionalMutedPlayback()=runBlocking {
        val i=InstrumentationRegistry.getInstrumentation(); val context=i.targetContext
        assumeTrue("Explicit live flag required",InstrumentationRegistry.getArguments().getString("liveAi")=="true")
        val prefs=AiPreferences(context)
        assertTrue("Configure key and consent on device",prefs.configured && prefs.consent)
        val count=LocalMusicCatalog(context).overview().count
        assertTrue("Grant and scan music directory on device",count>0)
        i.runOnMainSync { AiChatMemory.clear() }
        val a=i.startActivitySync(Intent(context,AiChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var future:com.google.common.util.concurrent.ListenableFuture<MediaController>?=null
        var controller:MediaController?=null
        var original:List<MediaItem>?=null; var originalPosition=0L; var originalIndex=0; var originalVolume=1f
        try {
            i.waitForIdleSync()
            val ui = com.qingyin.a306player.ScreenControls
            ui.waitFor("AI 聊天输入")
            ui.click("DeepSeek")
            ui.type("请从我的本地库推荐三首适合放松聆听的歌曲，保留具体版本，并说明依据。")
            ui.click("发送 AI 消息")
            val deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(4)
            var done=false
            while(!done && System.nanoTime()<deadline) {
                i.runOnMainSync { val e=AiChatMemory.exchanges.lastOrNull(); done=e?.answer!=null || e?.notice!=null }
                if(!done) Thread.sleep(100)
            }
            assertTrue("Real API response timed out",done)
            lateinit var exchange:AiExchange
            i.runOnMainSync { exchange=AiChatMemory.exchanges.last() }
            assertNull("Real request failed: ${exchange.notice}",exchange.notice)
            val answer=exchange.answer!!; assertTrue("Real AI must return local candidates",answer.picks.isNotEmpty())
            val tracks=exchange.catalog.resolve(answer.picks.map { it.song.id })
            assertEquals(answer.picks.size,tracks.size)
            i.sendStatus(0,Bundle().apply { putString("stream","\nDEEPSEEK_LIVE readable=$count recommended=${answer.picks.size} resolved=${tracks.size} discarded=${answer.discarded}\n") })
            if(InstrumentationRegistry.getArguments().getString("captureUi")=="true") {
                val bitmap=i.uiAutomation.takeScreenshot(); assertNotNull(bitmap)
                File(context.cacheDir,"ui-evidence").mkdirs()
                File(context.cacheDir,"ui-evidence/ai-live-recommendation.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }; bitmap.recycle()
            }
            if(InstrumentationRegistry.getArguments().getString("aiPlayback")!="true") return@runBlocking
            i.runOnMainSync { future=MediaController.Builder(context,SessionToken(context,ComponentName(context,PlaybackService::class.java))).buildAsync() }
            controller=future!!.get(10,TimeUnit.SECONDS)
            var wasPlaying=false
            i.runOnMainSync { wasPlaying=controller!!.isPlaying || controller!!.playWhenReady }
            assumeTrue("Do not interrupt ongoing listening",!wasPlaying)
            i.runOnMainSync {
                val p=controller!!; original=(0 until p.mediaItemCount).map(p::getMediaItemAt)
                originalIndex=p.currentMediaItemIndex.coerceAtLeast(0); originalPosition=p.currentPosition.coerceAtLeast(0); originalVolume=p.volume
                p.volume=0f
            }
            ui.scrollTo(answer.picks.first().song.title, forward = false)
            ui.click(answer.picks.first().song.title)
            val end=System.nanoTime()+TimeUnit.SECONDS.toNanos(25); var advanced=false
            while(!advanced && System.nanoTime()<end) {
                i.runOnMainSync { assertNull(controller!!.playerError); advanced=controller!!.isPlaying && controller!!.currentPosition>1000 }
                if(!advanced) Thread.sleep(100)
            }
            assertTrue("Shared player must decode and advance",advanced)
            i.runOnMainSync {
                assertEquals(tracks.first().documentUri,controller!!.currentMediaItem?.mediaId)
                controller!!.pause()
            }
            i.sendStatus(0,Bundle().apply { putString("stream","\nAI_PLAYBACK sharedSession=true advancedBeyondMs=1000 volume=muted\n") })
        } finally {
            i.runOnMainSync {
                if(original!=null) controller?.let { p ->
                    p.pause(); p.stop()
                    if(original!!.isEmpty()) p.clearMediaItems() else p.setMediaItems(original!!,originalIndex.coerceAtMost(original!!.lastIndex),originalPosition)
                    p.volume=originalVolume
                }
                a.finish(); future?.let(MediaController::releaseFuture)
            }
        }
    }
}
