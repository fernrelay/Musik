package com.qingyin.a306player.ai

import android.content.Context
import android.util.AtomicFile
import androidx.media3.common.MediaItem
import com.musik.deepseek.*
import com.qingyin.core.ncm.LrcDocument
import com.qingyin.core.ncm.LrcParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

internal fun MediaItem.trackQuery(durationMs: Long) = TrackQuery(
    mediaMetadata.title?.toString().orEmpty(), mediaMetadata.artist?.toString().orEmpty(),
    mediaMetadata.albumTitle?.toString().orEmpty(), durationMs.coerceAtLeast(0) / 1000
)

internal fun MediaItem.lyricCacheKey() =
    listOf(mediaId, mediaMetadata.title, mediaMetadata.artist, mediaMetadata.albumTitle).joinToString("\u0000")

internal data class PlayerLyrics(val found: FoundLyrics, val translated: Map<String,String> = emptyMap(), val source: String = "LRCLIB", val url: String = "") {
    val timing: LrcDocument? = found.synced.takeIf { it.isNotBlank() }?.let {
        LrcParser.parse(it.toByteArray()).takeIf { doc -> doc.lines.any { line -> line.text.isNotBlank() } }
    }
    val originals = timing?.lines?.map { it.text } ?: found.plain.lines().map(String::trim).filter(String::isNotEmpty)
    val display get() = originals.map { line ->
        val chinese = translated[line]
        if (chinese.isNullOrBlank() || chinese == line) line.ifBlank { "♪" } else "$line\n$chinese"
    }
}

internal class PlayerResearch(context: Context) {
    companion object {
        fun executor(app: Context): suspend (JSONObject, JSONObject?, (JSONObject) -> Unit) -> JSONObject =
            { request, partial, publish -> PlayerResearch(app).perform(request, partial, publish) }
    }
    private val app = context.applicationContext
    private val settings = AiPreferences(app)
    private val jobs = ResearchJobs(app)
    private val research = TrackResearch()
    private suspend fun key() = withContext(Dispatchers.IO) {
        if (!settings.consent || !settings.configured) throw AiFailure("请在「设置 → AI 小助手」配置 API Key 并允许分享歌曲元数据")
        settings.loadKey() ?: throw AiFailure("请先配置 AI 小助手")
    }
    private fun taskKey(kind: String, track: TrackQuery, version: String = "") =
        researchHash(listOf(kind,track.title,track.artist,track.album,version).joinToString("\u0000"))
    private fun selection(id: String) = researchHash(id) + ".selected"
    private fun request(kind: String, track: TrackQuery) = JSONObject().put("kind",kind).put("track",track.record())

    suspend fun cached(id: String): PlayerLyrics? = withContext(Dispatchers.IO) {
        val selected = jobs.read(selection(id))?.getString("key")
        if (selected != null) {
            (jobs.read("$selected.result") ?: jobs.read("$selected.partial"))?.playerLyrics()
        } else {
            // Earlier versions stored the selected translation in the cache directory.
            runCatching {
                val oldFile = File(app.cacheDir, "matched-lyrics/" + researchHash(id))
                JSONObject(AtomicFile(oldFile).readFully().toString(Charsets.UTF_8)).playerLyrics()
            }.getOrNull()
        }
    }

    suspend fun hasPendingSelection(id: String): Boolean = withContext(Dispatchers.IO) {
        jobs.read(selection(id))?.getString("key")?.let { jobs.known(it) } == true
    }

    suspend fun resumeSelection(id: String, original: (PlayerLyrics) -> Unit): PlayerLyrics? {
        val key = withContext(Dispatchers.IO) { jobs.read(selection(id))?.getString("key") } ?: return null
        return jobs.run(key,null,progress={ original(it.playerLyrics()) })?.playerLyrics()
    }
    suspend fun knownChoices(track: TrackQuery) = withContext(Dispatchers.IO) { jobs.known(taskKey("choices",track)) }

    suspend fun candidates(track: TrackQuery, refresh:Boolean=false): LyricChoices =
        requireNotNull(jobs.run(taskKey("choices",track),request("choices",track),refresh)).choices()

    suspend fun select(id: String, track: TrackQuery, candidate: LyricCandidate, original: (PlayerLyrics)->Unit): PlayerLyrics {
        val key = taskKey("lyrics",track,candidate.source.url)
        val work = request("lyrics",track).put("candidate",candidate.record())
        return requireNotNull(jobs.run(key,work,selectedId=selection(id)) { original(it.playerLyrics()) }).playerLyrics()
    }

    internal suspend fun perform(work: JSONObject, partial: JSONObject?, publish: (JSONObject)->Unit): JSONObject {
        val track = work.getJSONObject("track").track()
        val apiKey = key()
        return when (work.getString("kind")) {
            "notes" -> research.notes(apiKey,track).record()
            "choices" -> research.candidates(apiKey,track).record()
            "lyrics" -> {
                val candidate = work.getJSONObject("candidate").candidate()
                val lyrics = partial?.playerLyrics() ?: PlayerLyrics(research.selectedLyrics(apiKey,track,candidate),
                    source=candidate.source.title,url=candidate.source.url).also { publish(it.record()) }
                if (lyrics.found.instrumental) return lyrics.record()
                if (lyrics.originals.isEmpty()) throw AiFailure("该来源没有可显示的歌词")
                lyrics.copy(translated=research.translate(apiKey,settings.model,track,lyrics.originals)).record()
            }
            else -> error("未知的音乐检索任务")
        }
    }

    suspend fun translateText(text: String, track: TrackQuery): String {
        val lines = text.lines().map(String::trim).filter(String::isNotEmpty)
        val translated = research.translate(key(), settings.model, track, lines)
        return lines.joinToString("\n") { translated.getValue(it) }
    }

    suspend fun notes(track: TrackQuery): ListeningNote =
        requireNotNull(jobs.run(taskKey("notes",track),request("notes",track))).note()
}
