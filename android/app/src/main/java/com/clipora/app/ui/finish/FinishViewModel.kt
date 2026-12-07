package com.clipora.app.ui.finish

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clipora.app.AppContainer
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.remote.BackendException
import com.clipora.app.data.remote.ReportRequest
import com.clipora.app.export.VideoInfo
import com.clipora.app.ui.editor.GenerateConfirm
import com.clipora.core.captions.CaptionBuilder
import com.clipora.core.captions.CaptionCue
import com.clipora.core.model.AudioSettings
import com.clipora.core.model.CaptionPosition
import com.clipora.core.model.CaptionSettings
import com.clipora.core.model.Project
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class MusicTrack(val id: String, val name: String, val rawRes: Int)

class FinishViewModel(private val c: AppContainer, val projectId: String) : ViewModel() {
    val project: StateFlow<Project?> = c.projects.observeProject(projectId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val jobs: StateFlow<List<JobEntity>> = c.db.jobs().observeForProject(projectId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _confirm = MutableStateFlow<GenerateConfirm?>(null); val confirm = _confirm.asStateFlow()
    private val _message = MutableStateFlow<String?>(null); val message = _message.asStateFlow()
    private val _finalInfo = MutableStateFlow<VideoInfo?>(null); val finalInfo = _finalInfo.asStateFlow()

    init {
        viewModelScope.launch {
            project.map { it?.finalVideoUri }.distinctUntilChanged().collectLatest { path ->
                _finalInfo.value = path?.let { c.exporter.inspect(File(it)) }
            }
        }
    }

    fun cues(p: Project): List<CaptionCue> = p.captionCues ?: CaptionBuilder.fromScenes(p.approvedScenes)

    private fun update(t: (Project) -> Project) = viewModelScope.launch { c.projects.update(projectId, t) }

    fun editCue(index: Int, text: String) = update { p ->
        val list = cues(p).toMutableList()
        if (index in list.indices) { if (text.isBlank()) list.removeAt(index) else list[index] = list[index].copy(text = text.trim()) }
        p.copy(captionCues = list)
    }
    fun resetCues() = update { it.copy(captionCues = null) }
    fun setCaptions(s: CaptionSettings) = update { it.copy(captions = s) }
    fun setCaptionPosition(pos: CaptionPosition) = update { it.copy(captions = it.captions.copy(position = pos)) }
    fun setAudio(a: AudioSettings) = update { it.copy(audio = a) }

    fun requestAssemble() {
        val p = project.value ?: return
        _confirm.value = GenerateConfirm(listOf("assemble"))
        viewModelScope.launch {
            _confirm.value = try { GenerateConfirm(listOf("assemble"), estimate = c.coordinator.estimateAssembly(p)) }
            catch (e: BackendException) { GenerateConfirm(listOf("assemble"), error = e.message) }
        }
    }
    fun dismissConfirm() { _confirm.value = null }
    fun confirmAssemble() {
        _confirm.value = null
        viewModelScope.launch {
            try { c.coordinator.assemble(projectId) } catch (e: BackendException) { _message.value = e.message }
        }
    }
    fun cancel(job: JobEntity) = viewModelScope.launch { c.coordinator.cancel(job.idempotencyKey) }
    fun retry(job: JobEntity) = viewModelScope.launch {
        try { c.coordinator.retry(job.idempotencyKey) } catch (e: BackendException) { _message.value = e.message }
    }

    fun saveToGallery() = viewModelScope.launch {
        val p = project.value ?: return@launch
        val path = p.finalVideoUri ?: return@launch
        _message.value = try {
            c.exporter.saveToGallery(File(path), p.title + if (p.isDemo) " (demo sample)" else "")
            "Saved to Movies/Clipora"
        } catch (e: Exception) { "Couldn't save: ${e.message}" }
    }

    fun shareIntent() = project.value?.finalVideoUri?.let { c.exporter.shareIntent(File(it), project.value!!.title) }

    fun report(reason: String, details: String) = viewModelScope.launch {
        val p = project.value ?: return@launch
        _message.value = try {
            c.backends.forProject(p).report(ReportRequest(p.finalJobId, p.id, reason, details))
            if (p.isDemo) "Thanks. (Demo mode: reports are only sent for server-generated videos.)" else "Thanks — our team will review this video."
        } catch (e: BackendException) { "Couldn't send the report: ${e.message}" }
    }

    fun clearMessage() { _message.value = null }

    companion object {
        val MUSIC = listOf(MusicTrack("calm_pulse", "Calm Pulse", com.clipora.app.R.raw.music_calm_pulse), MusicTrack("bright_bounce", "Bright Bounce", com.clipora.app.R.raw.music_bright_bounce))
        /** A subset of Runway preset voices (verified Dec 2026). */
        val VOICES = listOf("Maya", "Arjun", "Serene", "Bernard", "Leslie", "Eleanor", "Noah", "Rina", "Frank", "Claudia")
        val REPORT_REASONS = listOf("Sexual or explicit content", "Violence or gore", "Hate or harassment", "Real person without consent", "Misleading or deceptive", "Other")
    }
}
