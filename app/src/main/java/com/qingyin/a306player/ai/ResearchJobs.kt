package com.qingyin.a306player.ai

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.util.AtomicFile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

internal fun researchHash(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

internal class ResearchJobs(context: Context,
    private val perform: suspend (JSONObject, JSONObject?, (JSONObject) -> Unit) -> JSONObject =
        PlayerResearch.executor(context.applicationContext)
) {
    private val app = context.applicationContext
    private val directory = File(app.noBackupFilesDir, "music-research")

    companion object {
        private val lock = Any()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val running = mutableMapOf<String, Task>()
    }

    private class Task(val result: Deferred<JSONObject>, val original: MutableStateFlow<JSONObject?>)

    private fun file(name: String) = AtomicFile(File(directory, name))
    fun read(name: String): JSONObject? = synchronized(lock) {
        try { JSONObject(file(name).readFully().toString(Charsets.UTF_8)) }
        catch (_: FileNotFoundException) { null }
        catch (_: org.json.JSONException) { null }
    }

    fun save(name: String, record: JSONObject) = synchronized(lock) {
        directory.mkdirs()
        val file = file(name)
        val stream = file.startWrite()
        try {
            stream.write(record.toString().toByteArray())
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }

    fun known(key: String): Boolean = synchronized(lock) {
        running.containsKey(key) || file("$key.pending").baseFile.exists() || file("$key.result").baseFile.exists()
    }

    // JobScheduler can restore an interrupted request after Android reclaims the app.
    // The extras contain only a digest. Metadata and results stay in the private database directory.
    private fun schedule(key: String) {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        var id = 0x40000000 or (key.hashCode() and 0x0fffffff)
        while (true) {
            val job = scheduler.getPendingJob(id) ?: break
            if (job.extras.getString("key") == key) return
            id++
        }
        val extras = PersistableBundle().apply { putString("key",key) }
        scheduler.schedule(JobInfo.Builder(id,ComponentName(app,ResearchJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            .setMinimumLatency(10_000L).setExtras(extras).build())
    }

    suspend fun run(key: String, request: JSONObject?, refresh: Boolean = false,
                    selectedId: String? = null, progress: (JSONObject) -> Unit = {}): JSONObject? {
        val task = withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (selectedId != null) save(selectedId, JSONObject().put("key",key))
                running[key]?.let { return@synchronized it }
                val pending = read("$key.pending")
                if (pending == null && !refresh) read("$key.result")?.let {
                    return@synchronized Task(CompletableDeferred(it), MutableStateFlow(null))
                }
                val work = pending ?: request ?: return@synchronized null
                if (pending == null) {
                    save("$key.pending",work)
                    schedule(key)
                }
                val partial = MutableStateFlow(read("$key.partial"))
                val result = scope.async(start=CoroutineStart.LAZY) {
                    try {
                        val answer = perform(work, partial.value) { value ->
                            save("$key.partial",value)
                            partial.value = value
                        }
                        save("$key.result",answer)
                        synchronized(lock) { file("$key.partial").delete() }
                        answer
                    } finally {
                        synchronized(lock) {
                            file("$key.pending").delete()
                            running.remove(key)
                        }
                    }
                }
                Task(result,partial).also { running[key]=it; result.start() }
            }
        } ?: return null
        return coroutineScope {
            val monitor = launch(start=CoroutineStart.UNDISPATCHED) { task.original.filterNotNull().collect { progress(it) } }
            try { task.result.await() } finally { monitor.cancel() }
        }
    }
}

class ResearchJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val observers = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val key = params.extras.getString("key") ?: return false
        observers[params.jobId] = scope.launch {
            try { ResearchJobs(applicationContext).run(key, null) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* A fresh user request can retry provider errors. */ }
            finally {
                if (observers[params.jobId] === coroutineContext[Job]) {
                    observers.remove(params.jobId)
                    jobFinished(params,false)
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        observers.remove(params.jobId)?.cancel()
        return true
    }
    override fun onDestroy() { observers.clear(); scope.cancel(); super.onDestroy() }
}
