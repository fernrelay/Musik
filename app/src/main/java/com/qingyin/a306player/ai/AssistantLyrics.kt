package com.qingyin.a306player.ai

import androidx.media3.common.MediaItem
import com.musik.deepseek.*

internal object AssistantLyrics {
    private val quoted = Regex("""[《「“"]([^》」”"]+)[》」”"]""")
    private val note = Regex("""创作背景|歌曲背景|歌曲信息|音乐信息|音乐手记|专辑简介|歌手简介""")
    private val translation = Regex("""^(?:请|帮我|给我|麻烦)?\s*(?:把下面这段)?\s*(?:翻译(?:一下)?|译成中文|中译)\s*[：:]\s*([\s\S]+)$""")
    private val keyword = Regex("""歌词|搜词|找词|翻译|译成中文""")
    fun handles(prompt: String) = prompt.replace(quoted, "").let { keyword.containsMatchIn(it) || note.containsMatchIn(it) }

    suspend fun ask(turn: AiExchange, player: Pair<MediaItem, Long>?, previous: List<AiPick>, research: PlayerResearch) {
        val prompt = turn.prompt
        val current = player?.first?.trackQuery(player.second)
        val pasted = translation.matchEntire(prompt)?.groupValues?.get(1)
            ?: Regex("""^(?:请|帮我|给我)?翻译(?:一下)?\s+(.+)$""").matchEntire(prompt)
                ?.groupValues?.get(1)?.takeUnless { it.contains("歌词") }
        if (pasted != null) {
            turn.answer = AiAnswer(research.translateText(pasted, current ?: TrackQuery("", "", "", 0)), emptyList(), 0)
            return
        }
        val wantsNote = note.containsMatchIn(prompt.replace(quoted, "")) && !keyword.containsMatchIn(prompt.replace(quoted, ""))
        val subject = (if (wantsNote) prompt.replace(note, "").trim().trimEnd('的') else prompt).replace(Regex("""^(?:请|帮我|给我|我想|查找|搜索|查一下|找一下|查|找|搜|翻译|一下|\s)+"""), "")
            .replace(Regex("""(?:的?歌词|搜词|找词|并翻译|翻译一下|翻译成中文|译成中文|[，。！？ ])+$"""), "").trim()
        val named = quoted.find(prompt)?.groupValues?.get(1) ?: subject
        val playing = named.startsWith("当前播放") || named.startsWith("正在播放") || named.isBlank() || named in listOf("当前", "当前歌曲", "正在播放", "这首歌", "这首", "当前这首歌", "正在播放的歌", "这首歌曲", "词")
        val match = previous.firstOrNull { it.song.title.equals(named, true) }?.song
        val track = when {
            playing -> current ?: throw AiFailure("请先播放一首歌，或告诉我想查哪首歌的歌词")
            current != null && current.title.equals(named, true) -> current
            match != null -> TrackQuery(match.title, match.artist, match.album, (match.durationMs ?: 0) / 1000)
            else -> {
                val artist = subject.substringBefore("的", "").trim()
                TrackQuery(if (artist.isNotEmpty() && named == subject) named.substringAfter("的") else named, artist, "", 0)
            }
        }
        if (wantsNote) {
            val result = research.notes(track)
            turn.answer = AiAnswer(result.text,emptyList(),0)
            turn.sources = result.sources
            return
        }
        val choices = research.candidates(track)
        turn.lyricTrack = track
        turn.lyricCacheId = if (player != null && track == current) player.first.lyricCacheKey()
            else listOf("assistant", track.title, track.artist, track.album).joinToString("\u0000")
        turn.lyricChoices = choices
        val label = if (choices.candidates.isEmpty()) "暂时没有找到可用版本" else "请选择歌词版本，选定后由 DeepSeek 翻译"
        turn.answer = AiAnswer(listOf("《" + track.title + "》" + label, choices.warning)
            .filter(String::isNotBlank).joinToString("\n"), emptyList(), 0)
    }
}
