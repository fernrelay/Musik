package com.qingyin.a306player.collection

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import com.qingyin.a306player.qq.QqCredentialVault
import kotlinx.coroutines.*

/** Persists only the destination IDs. The worker reconciles current membership after reconnect. */
class PlaylistSyncJob : JobService() {
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val owner = params.extras.getLong("owner")
        val list = params.extras.getLong("list")
        jobs[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            val retry = withContext(Dispatchers.IO) {
                if (QqCredentialVault(applicationContext).load()?.musicId != owner) return@withContext false
                try { QqPlaylistSync(applicationContext).sync(owner, list); false }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    QqPlaylistSync.issue.value = PlaylistSyncIssue(owner,list,e.message ?: "歌单待同步")
                    true
                }
            }
            jobs.remove(params.jobId)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return true
    }

    companion object {
        @Synchronized internal fun enqueue(context: Context, owner: Long, list: Long) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            var id = 0x50000000 or ("$owner:$list".hashCode() and 0x0fffffff)
            while (true) {
                val old = scheduler.getPendingJob(id) ?: break
                if (old.extras.getLong("owner") == owner && old.extras.getLong("list") == list) break
                id++
            }
            val extras = PersistableBundle().apply { putLong("owner",owner); putLong("list",list) }
            scheduler.schedule(JobInfo.Builder(id,ComponentName(context,PlaylistSyncJob::class.java))
                .setExtras(extras).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(1_000).setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
        }
    }
}
