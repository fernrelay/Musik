package com.qingyin.a306player.ui.glass

import android.app.job.JobParameters
import android.app.job.JobService
import kotlinx.coroutines.*

class BingWallpaperJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = scope.launch { jobFinished(params, !CustomBackground.refresh(applicationContext)) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
