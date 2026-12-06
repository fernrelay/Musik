package com.qingyin.a306player.ai

import android.app.job.JobScheduler
import androidx.test.platform.app.InstrumentationRegistry
import com.musik.deepseek.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ResearchJobsDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun detachedObserverAndConcurrentReopenShareOnePersistedRequest() = runBlocking {
        val key = researchHash(UUID.randomUUID().toString())
        val calls = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val saved = ListeningNote("测试手记",listOf(WebSource("曲目资料","https://example.org/music","摘录")))
        val jobs = ResearchJobs(app) { _,_,_ ->
            calls.incrementAndGet()
            started.complete(Unit)
            finish.await()
            saved.record()
        }
        val request = JSONObject().put("kind","notes")
        withTimeout(10_000) {
            val first = launch { jobs.run(key,request) }
            started.await()
            first.cancelAndJoin()
            assertTrue(app.getSystemService(JobScheduler::class.java).allPendingJobs.any { it.extras.getString("key") == key })
            val reopened = async { jobs.run(key,request) }
            finish.complete(Unit)
            assertEquals(saved,reopened.await()?.note())
            assertEquals(1,calls.get())
            val fresh = ResearchJobs(app) { _,_,_ -> error("unexpected network lookup") }
            assertEquals(saved,fresh.run(key,request)?.note())
            assertNull(jobs.read("$key.pending"))
        }
    }

    @Test fun interruptedLyricSelectionRestoresOriginalAndKeepsCorrectTranslation() = runBlocking {
        val key = researchHash(UUID.randomUUID().toString())
        val track = TrackQuery("歌曲","歌手","专辑",160)
        val source = WebSource("测试","https://example.org/lyrics","")
        val song = FoundLyrics("[00:01]hello","hello",false)
        val candidate = LyricCandidate("歌曲","歌手","专辑",160,source,song,"同一版本")
        val original = PlayerLyrics(song,source=source.title,url=source.url)
        val translated = original.copy(translated=mapOf("hello" to "你好"))
        val jobs = ResearchJobs(app) { request,partial,_ ->
            assertEquals(track,request.getJSONObject("track").track())
            assertEquals(candidate,request.getJSONObject("candidate").candidate())
            assertEquals(original,partial?.playerLyrics())
            translated.record()
        }
        jobs.save("$key.pending",JSONObject().put("track",track.record()).put("candidate",candidate.record()))
        jobs.save("$key.partial",original.record())
        val restored = jobs.run(key,null)
        assertEquals(translated,restored?.playerLyrics())
        assertNull(jobs.read("$key.partial"))
        assertEquals(translated,jobs.read("$key.result")?.playerLyrics())
        val choices = LyricChoices(listOf(candidate))
        assertEquals(choices,JSONObject(choices.record().toString()).choices())
    }
}
