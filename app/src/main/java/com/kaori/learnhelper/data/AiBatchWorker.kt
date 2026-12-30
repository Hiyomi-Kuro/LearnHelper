package com.kaori.learnhelper.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class AiBatchWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString("taskId") ?: return Result.failure()
        val app = applicationContext
        val repo = AppGraph.repository(app)
        val manager = AppGraph.aiBatchManager(app)
        return try {
            manager.runTaskToCompletion(taskId)
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
