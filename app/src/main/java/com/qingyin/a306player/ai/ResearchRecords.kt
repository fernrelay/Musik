package com.qingyin.a306player.ai

import com.musik.deepseek.*
import org.json.JSONArray
import org.json.JSONObject

internal fun TrackQuery.record() = JSONObject().put("title", title).put("artist", artist)
    .put("album", album).put("seconds", seconds)
internal fun JSONObject.track() = TrackQuery(getString("title"), getString("artist"), getString("album"), getLong("seconds"))

private fun WebSource.record() = JSONObject().put("title", title).put("url", url).put("extract", extract)
private fun JSONObject.source() = WebSource(getString("title"), getString("url"), getString("extract"))
internal fun ListeningNote.record() = JSONObject().put("text", text).put("sources", JSONArray(sources.map { it.record() }))
internal fun JSONObject.note() = ListeningNote(getString("text"), getJSONArray("sources").objects().map { it.source() })
private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

private fun FoundLyrics.record() = JSONObject().put("synced", synced).put("plain", plain).put("instrumental", instrumental)
private fun JSONObject.lyrics() = FoundLyrics(getString("synced"), getString("plain"), getBoolean("instrumental"))
internal fun LyricCandidate.record() = JSONObject().put("title", title).put("artist", artist)
    .put("album", album).put("seconds", seconds).put("source", source.record())
    .put("comparison", comparison).put("lyrics", lyrics?.record())
internal fun JSONObject.candidate() = LyricCandidate(getString("title"), getString("artist"), getString("album"),
    getLong("seconds"), getJSONObject("source").source(), optJSONObject("lyrics")?.lyrics(), getString("comparison"))
internal fun LyricChoices.record() = JSONObject().put("candidates", JSONArray(candidates.map { it.record() })).put("warning", warning)
internal fun JSONObject.choices() = LyricChoices(getJSONArray("candidates").objects().map { it.candidate() }, getString("warning"))
internal fun PlayerLyrics.record() = found.record().put("translation", JSONObject(translated)).put("source", source).put("url", url)
internal fun JSONObject.playerLyrics(): PlayerLyrics {
    val lines = getJSONObject("translation")
    return PlayerLyrics(lyrics(), lines.keys().asSequence().associateWith(lines::getString), optString("source","LRCLIB"), optString("url"))
}
