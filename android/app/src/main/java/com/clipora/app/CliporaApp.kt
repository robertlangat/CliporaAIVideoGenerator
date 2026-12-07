package com.clipora.app

import android.app.Application
import androidx.work.Configuration
import com.clipora.app.data.local.JobEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CliporaApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(android.util.Log.INFO).build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.createChannel()
        resumeInFlightJobs()
    }

    /** After a restart, re-arm submission for unsent intents and polling for running jobs. */
    private fun resumeInFlightJobs() = appScope.launch {
        val active = container.db.jobs().active()
        active.filter { it.status == JobEntity.STATUS_SUBMITTING }.forEach { container.scheduler.enqueueSubmit(it.idempotencyKey, it.isDemo) }
        if (active.any { it.remoteId != null }) container.scheduler.ensureSync()
    }
}
