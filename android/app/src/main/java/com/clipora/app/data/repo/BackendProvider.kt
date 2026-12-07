package com.clipora.app.data.repo

import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.remote.ApiBackend
import com.clipora.app.data.remote.DemoBackend
import com.clipora.app.data.remote.GenerationBackend
import com.clipora.app.data.settings.SettingsStore
import com.clipora.core.model.Project

/**
 * A project created in Demo mode stays a demo project forever (its outputs are samples), so
 * switching modes later never mixes sample clips into a real video.
 */
class BackendProvider(
    private val settings: SettingsStore,
    val demo: DemoBackend,
    val api: ApiBackend,
) {
    val demoModeOn: Boolean get() = settings.settings.value.demoMode

    fun forProject(project: Project?): GenerationBackend = when {
        project != null -> if (project.isDemo) demo else api
        demoModeOn -> demo
        else -> api
    }

    fun forJob(job: JobEntity): GenerationBackend = if (job.isDemo) demo else api
}
