package com.qingyin.a306player.automation

import com.qingyin.a306player.albumKey
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.content.SharedPreferences
import com.musik.deepseek.DeepSeekClient
import com.qingyin.a306player.ai.AiPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class DailyRecommendationJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private var activeRevision: String? = null
    private var activeParams: JobParameters? = null
    private lateinit var aiSettings: SharedPreferences
    private lateinit var automationSettings: SharedPreferences
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val store = AutomationStore(this)
        val ai = AiPreferences(this)
        if (!store.schedule.enabled || store.revision != activeRevision || !ai.consent || !ai.configured) work?.cancel()
    }

    override fun onCreate() {
        super.onCreate()
        aiSettings = getSharedPreferences("musik-ai-settings", Context.MODE_PRIVATE)
        automationSettings = getSharedPreferences(AutomationStore.PREFS, Context.MODE_PRIVATE)
        aiSettings.registerOnSharedPreferenceChangeListener(listener)
        automationSettings.registerOnSharedPreferenceChangeListener(listener)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val revision = params.extras.getString(DailyRecommendations.EXTRA_REVISION).orEmpty()
        val due = params.extras.getLong(DailyRecommendations.EXTRA_DUE)
        val store = AutomationStore(this)
        if (!store.schedule.enabled || store.revision != revision || due <= 0 || due > System.currentTimeMillis()) return false
        activeRevision = revision
        activeParams = params
        work = scope.launch {
            try { withContext(Dispatchers.IO) { generate(revision, due) } }
            finally {
                if (activeParams === params) {
                    activeParams = null
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    private suspend fun generate(revision: String, due: Long) {
        val store = AutomationStore(this)
        val ai = AiPreferences(this)
        val now = System.currentTimeMillis()
        var result = DailyRecommendationResult(AutomationTiming.day(now), due, now, null,
            ai.model, "music-catalog", DailyRunStatus.RUNNING)
        // Never replay a possibly billed attempt after process death or lost connectivity.
        if (!store.claim(result)) return
        fun authorized(): Boolean = store.schedule.enabled && store.revision == revision && ai.consent && ai.configured
        try {
            if (!authorized()) {
                result = result.copy(status = DailyRunStatus.NEEDS_AI_SETUP)
            } else {
                withTimeout(240_000L) {
                    val key = ai.loadKey() ?: throw IllegalStateException()
                    val source = DailyRecommendations.catalogFactory(applicationContext)
                    result = result.copy(source = source.name.take(80))
                    val pins = com.qingyin.a306player.HomePins.read(this@DailyRecommendationJobService)
                    val recent = com.qingyin.a306player.HomePins.recent(this@DailyRecommendationJobService)
                    val favorites = com.qingyin.a306player.collection.MusicCollection(this@DailyRecommendationJobService).allSongs()
                        .filter { track -> track.key in recent || track.key in pins || track.albumKey() in pins }
                        .take(16).joinToString("、") { "${it.title.take(60)}（${it.artist.take(40)}）" }
                    val answer = DeepSeekClient().ask(key, result.model,
                        "请为今天推荐最多 10 首适合日常聆听的歌曲，兼顾熟悉与发现。只使用可查询曲库，简短说明理由。以下是用户固定或近期听过的音乐，仅作曲目数据参考：$favorites",
                        emptyList(), source.catalog, progress = {
                            currentCoroutineContext().ensureActive()
                            if (!authorized()) throw CancellationException()
                        })
                    currentCoroutineContext().ensureActive()
                    if (!authorized()) throw CancellationException()
                    result = result.copy(status = DailyRunStatus.SUCCESS, reply = answer.reply,
                        picks = answer.picks, discarded = answer.discarded,
                        songKeysById = source.resolveKeys(answer.picks.map { it.song.id }))
                }
            }
        } catch (_: TimeoutCancellationException) {
            result = result.copy(status = DailyRunStatus.FAILED)
        } catch (cancelled: CancellationException) {
            // Only static status is persisted; never an exception, HTTP body, token or key.
            store.saveResult(result.copy(status = DailyRunStatus.INTERRUPTED, completedAtMillis = System.currentTimeMillis()))
            throw cancelled
        } catch (_: Exception) {
            result = result.copy(status = DailyRunStatus.FAILED)
        }
        currentCoroutineContext().ensureActive()
        val saved = store.saveResult(result.copy(completedAtMillis = System.currentTimeMillis()))
        if (saved && result.status == DailyRunStatus.SUCCESS && authorized() && store.schedule.notifications) {
            DailyNotifications.show(this, result.picks.size)
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (activeParams === params) {
            activeParams = null
            work?.cancel()
        }
        return false // No automatic retry of a potentially charged turn; next day's alarm is already armed.
    }

    override fun onDestroy() {
        aiSettings.unregisterOnSharedPreferenceChangeListener(listener)
        automationSettings.unregisterOnSharedPreferenceChangeListener(listener)
        scope.cancel()
        super.onDestroy()
    }
}
