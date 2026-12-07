package com.clipora.app

import android.content.Context
import com.clipora.app.data.local.CliporaDatabase
import com.clipora.app.data.remote.ApiBackend
import com.clipora.app.data.remote.DemoBackend
import com.clipora.app.data.repo.BackendProvider
import com.clipora.app.data.repo.GenerationCoordinator
import com.clipora.app.data.repo.ProjectRepository
import com.clipora.app.data.settings.SettingsStore
import com.clipora.app.export.VideoExporter
import com.clipora.app.notify.Notifier
import com.clipora.app.work.WorkScheduler
import kotlinx.serialization.json.Json

/** Manual dependency graph. Keeps UI, generation logic and provider integration separated. */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    val settings = SettingsStore(app)
    val db = CliporaDatabase.create(app)
    val projects = ProjectRepository(app, db, json)
    val scheduler = WorkScheduler(app)
    val backends = BackendProvider(settings, DemoBackend({ res -> app.resources.openRawResource(res) }), ApiBackend(settings, json))
    val coordinator = GenerationCoordinator(db, projects, backends, scheduler, json)
    val exporter = VideoExporter(app)
    val notifier = Notifier(app, settings)
}
