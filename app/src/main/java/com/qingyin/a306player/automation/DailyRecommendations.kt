package com.qingyin.a306player.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import com.musik.deepseek.LocalCatalog
import com.qingyin.a306player.ai.AiPreferences
import com.qingyin.a306player.ai.LocalMusicCatalog
import com.qingyin.a306player.collection.CollectionSong
import com.qingyin.a306player.collection.MusicCollection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class DailyCatalogSource(
    val name: String,
    val catalog: LocalCatalog,
    val resolveKeys: suspend (List<String>) -> Map<String, String> = { emptyMap() },
)
enum class ScheduleSaveResult { SAVED, NEEDS_AI_SETUP, STORAGE_ERROR, SCHEDULING_ERROR }

/** Daily generation shares the same key and metadata consent as the assistant. */
object DailyRecommendations {
    internal const val ACTION_DAILY = "com.qingyin.a306player.automation.DAILY"
    internal const val JOB_ID = 30621
    internal const val EXTRA_REVISION = "revision"
    internal const val EXTRA_DUE = "due"
    const val EXTRA_OPEN_AUTOMATION = "musik.openAutomation"

    /** Install from Application.onCreate, including cold background starts, if replacing the source.
     * The default constructs the existing catalog afresh and follows its unified-catalog refactor.
     * Implementations must return only metadata/opaque IDs, never credentials, paths or audio.
     */
    @Volatile var catalogFactory: (Context) -> DailyCatalogSource = { context ->
        val mixed = LocalMusicCatalog(context, includeOnline = true, supportsActions = false, supportsSleep = false)
        // Daily recommendations browse the saved/synced collection, not unsaved live search hits.
        val catalog = object : LocalCatalog by mixed { override val supportsQqSearch = false }
        DailyCatalogSource("music-collection", catalog) { ids ->
            buildMap {
                ids.distinct().take(10).forEach { id ->
                    mixed.resolveSongs(listOf(id)).firstOrNull()?.let { put(id, it.key) }
                }
            }
        }
    }

    fun settings(context: Context): DailySchedule = AutomationStore(context).schedule
    fun latestResult(context: Context): DailyRecommendationResult? = AutomationStore(context).result()

    /** Parent playback handoff: resolves ordered picks against today's account/readable collection.
     * Feed the returned CollectionSong.mediaItem() items to the existing MediaController only.
     * Deleted songs and songs from a signed-out/switched QQ account are omitted.
     */
    suspend fun resolveSongs(context: Context, result: DailyRecommendationResult? = latestResult(context)): List<CollectionSong> =
        withContext(Dispatchers.IO) {
            if (result == null) return@withContext emptyList()
            val available = MusicCollection(context.applicationContext).allSongs().associateBy { it.key }
            result.picks.mapNotNull { result.songKeysById[it.song.id]?.let(available::get) }.distinctBy { it.key }
        }

    /** Call ONLY in response to the user's explicit save/enable action (including an AI command). */
    @Synchronized fun configure(context: Context, settings: DailySchedule): ScheduleSaveResult {
        require(settings.hour in 0..23 && settings.minute in 0..59)
        val ai = AiPreferences(context)
        if (settings.enabled && (!ai.configured || !ai.consent)) return ScheduleSaveResult.NEEDS_AI_SETUP
        val store = AutomationStore(context)
        if (!store.saveSchedule(settings, UUID.randomUUID().toString())) return ScheduleSaveResult.STORAGE_ERROR
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context))
        if (!settings.enabled) return ScheduleSaveResult.SAVED
        return if (scheduleNext(context)) ScheduleSaveResult.SAVED else ScheduleSaveResult.SCHEDULING_ERROR
    }

    /** A clock preference can be saved even before a key is configured. */
    @Synchronized internal fun updateTime(context: Context, hour: Int, minute: Int): ScheduleSaveResult {
        val store = AutomationStore(context)
        val changed = store.schedule.copy(hour = hour, minute = minute)
        if (!store.saveSchedule(changed, store.revision)) return ScheduleSaveResult.STORAGE_ERROR
        return if (restore(context)) ScheduleSaveResult.SAVED else ScheduleSaveResult.SCHEDULING_ERROR
    }

    /** Boot/package/clock recovery; safe on app foreground too. Never enables an opted-out schedule. */
    @Synchronized fun restore(context: Context): Boolean {
        val ai = AiPreferences(context)
        if (!settings(context).enabled || !ai.configured || !ai.consent) {
            context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context))
            context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
            return true
        }
        val store = AutomationStore(context)
        val now = System.currentTimeMillis()
        val missed = store.armedAt
        if (missed in 1..now && AutomationTiming.day(missed) == AutomationTiming.day(now)
            && store.lastAttemptDay != AutomationTiming.day(now)
            && context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) == null) {
            enqueue(context, store.revision, missed)
        }
        return scheduleNext(context)
    }

    @Synchronized internal fun scheduleNext(context: Context): Boolean {
        val store = AutomationStore(context)
        val schedule = store.schedule
        if (!schedule.enabled) return true
        val due = AutomationTiming.nextDaily(System.currentTimeMillis(), schedule.hour, schedule.minute)
        return try {
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                due, alarmIntent(context, store.revision, due))
            store.armedAt = due
            true
        } catch (_: RuntimeException) { false }
    }

    internal fun enqueue(context: Context, revision: String, due: Long): Boolean {
        val extras = PersistableBundle().apply { putString(EXTRA_REVISION, revision); putLong(EXTRA_DUE, due) }
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, DailyRecommendationJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setExtras(extras)
            .build()
        return context.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
    }

    private fun alarmIntent(context: Context, revision: String = "", due: Long = 0): PendingIntent =
        PendingIntent.getBroadcast(context, JOB_ID,
            Intent(context, AutomationReceiver::class.java).setAction(ACTION_DAILY)
                .putExtra(EXTRA_REVISION, revision).putExtra(EXTRA_DUE, due),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
