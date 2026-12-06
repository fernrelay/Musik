package com.qingyin.a306player.automation

import android.content.Context
import com.musik.deepseek.AiPick
import com.musik.deepseek.LibrarySong
import org.json.JSONArray
import org.json.JSONObject

data class DailySchedule(
    val enabled: Boolean = true,
    val hour: Int = 12,
    val minute: Int = 0,
    val notifications: Boolean = true,
)

enum class DailyRunStatus { RUNNING, SUCCESS, FAILED, INTERRUPTED, NEEDS_AI_SETUP }

/** Metadata plus device-only collection keys. Keys must never be included in a model prompt. */
data class DailyRecommendationResult(
    val day: String,
    val scheduledAtMillis: Long,
    val startedAtMillis: Long,
    val completedAtMillis: Long?,
    val model: String,
    val source: String,
    val status: DailyRunStatus,
    val reply: String = "",
    val picks: List<AiPick> = emptyList(),
    val discarded: Int = 0,
    val songKeysById: Map<String, String> = emptyMap(),
)

internal class AutomationStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val schedule get() = DailySchedule(prefs.getBoolean("enabled", true),
        prefs.getInt("hour", 12), prefs.getInt("minute", 0), prefs.getBoolean("notify", true))
    val revision: String get() = prefs.getString("revision", "").orEmpty()
    var armedAt: Long
        get() = prefs.getLong("armedAt", 0)
        set(value) { prefs.edit().putLong("armedAt", value).apply() }
    val lastAttemptDay: String? get() = prefs.getString("attemptDay", null)

    fun saveSchedule(value: DailySchedule, revision: String): Boolean = prefs.edit()
        .putBoolean("enabled", value.enabled).putInt("hour", value.hour).putInt("minute", value.minute)
        .remove("armedAt").putBoolean("notify", value.notifications).putString("revision", revision).commit()

    /** Must be durable BEFORE a request can be sent; a crash must not repeat a paid turn. */
    fun claim(result: DailyRecommendationResult): Boolean = synchronized(lock) {
        if (!AutomationTiming.mayAttempt(result.day, lastAttemptDay)) return false
        val editor = prefs.edit()
        // Upgrade the last successful pre-history result before replacing it.
        this.result()?.takeIf { it.status == DailyRunStatus.SUCCESS && it.picks.isNotEmpty() }?.let {
            editor.putString(HISTORY + it.day, encode(it))
        }
        editor.putString("attemptDay", result.day).putString("result", encode(result)).commit()
    }

    fun saveResult(result: DailyRecommendationResult): Boolean = synchronized(lock) {
        // A cancelled old job must not overwrite a newer day's result.
        if (result()?.startedAtMillis != result.startedAtMillis || lastAttemptDay != result.day) return false
        val encoded = encode(result)
        val editor = prefs.edit().putString("result", encoded)
        if (result.status == DailyRunStatus.SUCCESS && result.picks.isNotEmpty()) editor.putString(HISTORY + result.day, encoded)
        editor.commit()
    }

    fun days(): List<String> = buildSet {
        prefs.all.keys.filter { it.startsWith(HISTORY) }.forEach { add(it.removePrefix(HISTORY)) }
        result()?.takeIf { it.status == DailyRunStatus.SUCCESS && it.picks.isNotEmpty() }?.let { add(it.day) }
    }.sortedDescending()

    fun forDay(day: String): DailyRecommendationResult? = decode(prefs.getString(HISTORY + day, null))
        ?: result()?.takeIf { it.day == day && it.status == DailyRunStatus.SUCCESS }

    fun result() = decode(prefs.getString("result", null))

    private fun decode(raw: String?): DailyRecommendationResult? = runCatching {
        val json = JSONObject(raw ?: return null)
        val picks = json.getJSONArray("picks")
        DailyRecommendationResult(json.getString("day"), json.getLong("scheduled"), json.getLong("started"),
            json.optLong("completed").takeIf { it > 0 }, json.getString("model"), json.getString("source"),
            DailyRunStatus.valueOf(json.getString("status")), json.optString("reply"),
            (0 until picks.length().coerceAtMost(10)).map { index ->
                val p = picks.getJSONObject(index)
                AiPick(LibrarySong(p.getString("id"), p.getString("title"), p.getString("artist"),
                    p.getString("album"), p.optLong("duration").takeIf { it > 0 }, p.optString("source", "local")), p.getString("reason"))
            }, json.optInt("discarded"), buildMap {
                val keys = json.optJSONObject("collectionKeys") ?: JSONObject()
                keys.keys().forEach { id -> put(id, keys.getString(id)) }
            })
    }.getOrNull()

    private fun encode(result: DailyRecommendationResult): String = JSONObject().apply {
        put("day", result.day); put("scheduled", result.scheduledAtMillis); put("started", result.startedAtMillis)
        put("completed", result.completedAtMillis ?: 0); put("model", result.model); put("source", result.source)
        put("status", result.status.name); put("reply", result.reply.take(2400)); put("discarded", result.discarded)
        put("collectionKeys", JSONObject(result.songKeysById))
        put("picks", JSONArray().apply {
            result.picks.take(10).forEach { pick -> put(JSONObject().apply {
                put("id", pick.song.id.take(256)); put("title", pick.song.title.take(120))
                put("artist", pick.song.artist.take(120)); put("album", pick.song.album.take(120))
                put("source", pick.song.source)
                put("duration", pick.song.durationMs ?: 0); put("reason", pick.reason.take(240))
            }) }
        })
    }.toString()

    companion object {
        const val HISTORY = "playlist-day-"
        const val PREFS = "musik-automation"
        private val lock = Any()
    }
}
