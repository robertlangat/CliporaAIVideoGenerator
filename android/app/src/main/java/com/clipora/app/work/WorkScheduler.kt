package com.clipora.app.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

class WorkScheduler(context: Context) {
    private val wm = WorkManager.getInstance(context)

    /** Unique per idempotency key with KEEP, so re-enqueueing the same intent is a no-op. */
    fun enqueueSubmit(key: String, demo: Boolean) {
        val request = OneTimeWorkRequestBuilder<SubmitJobWorker>()
            .setInputData(workDataOf(SubmitJobWorker.KEY to key))
            .setConstraints(if (demo) Constraints.NONE else Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .addTag(TAG_SUBMIT)
            .build()
        wm.enqueueUniqueWork("submit:$key", ExistingWorkPolicy.KEEP, request)
    }

    fun cancelSubmit(key: String) {
        wm.cancelUniqueWork("submit:$key")
    }

    /** Starts (or keeps) the single background poller that follows all active jobs. */
    fun ensureSync(delaySeconds: Long = 0) {
        val request = OneTimeWorkRequestBuilder<JobSyncWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_SYNC)
            .build()
        val policy = if (delaySeconds > 0) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        wm.enqueueUniqueWork(SYNC_NAME, policy, request)
    }

    companion object {
        const val TAG_SUBMIT = "clipora-submit"
        const val TAG_SYNC = "clipora-sync"
        const val SYNC_NAME = "clipora-job-sync"
    }
}
