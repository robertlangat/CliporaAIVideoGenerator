package com.clipora.app.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clipora.app.AppContainer
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.remote.BackendException
import com.clipora.app.data.remote.EstimateDto
import com.clipora.core.model.AspectRatio
import com.clipora.core.model.Character
import com.clipora.core.model.Project
import com.clipora.core.model.ProviderCapabilities
import com.clipora.core.model.Scene
import com.clipora.core.model.SceneStatus
import com.clipora.core.storyboard.StoryboardBuilder
import com.clipora.core.storyboard.StoryboardOps
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.random.Random

data class GenerateConfirm(val sceneIds: List<String>, val estimate: EstimateDto? = null, val error: String? = null)

@OptIn(FlowPreview::class)
class EditorViewModel(private val c: AppContainer, val projectId: String) : ViewModel() {
    val project: StateFlow<Project?> = c.projects.observeProject(projectId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val jobs: StateFlow<List<JobEntity>> = c.db.jobs().observeForProject(projectId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val characters: StateFlow<List<Character>> = c.projects.observeCharacters().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _caps = MutableStateFlow<ProviderCapabilities?>(null)
    val caps = _caps.asStateFlow()

    /** Script text is edited locally and autosaved with a short debounce. */
    private val _script = MutableStateFlow("")
    val script = _script.asStateFlow()

    private val _confirm = MutableStateFlow<GenerateConfirm?>(null)
    val confirm = _confirm.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    private var estimateJob: Job? = null

    init {
        viewModelScope.launch {
            val p = project.filterNotNull().first()
            _script.value = p.sourceText
            _caps.value = c.coordinator.capabilities(p)
        }
        viewModelScope.launch {
            _script.drop(1).debounce(400).collect { text -> c.projects.update(projectId) { it.copy(sourceText = text) } }
        }
    }

    fun onScriptChange(text: String) { _script.value = text }
    fun clearMessage() { _message.value = null }

    fun rename(title: String) = viewModelScope.launch { c.projects.update(projectId) { it.copy(title = title.ifBlank { it.title }) } }
    fun setStyle(id: String) = viewModelScope.launch { c.projects.update(projectId) { it.copy(styleId = id) } }
    fun setAspect(r: AspectRatio) = viewModelScope.launch {
        c.projects.update(projectId) { p -> if (p.scenes.any { it.clipUri != null }) p else p.copy(aspectRatio = r) }
    }

    /** Rebuilds scenes from the script. Approved scenes are kept unless [replaceApproved]. */
    fun buildStoryboard(replaceApproved: Boolean) = viewModelScope.launch {
        val caps = _caps.value ?: ProviderCapabilities.DEMO
        c.projects.update(projectId) { p -> p.copy(sourceText = _script.value) }
        val built = StoryboardBuilder({ UUID.randomUUID().toString() }, caps.minDurationSec, caps.maxDurationSec)
            .build(_script.value, characters.value)
        if (built.isEmpty()) { _message.value = "Write an idea or paste a script first."; return@launch }
        c.projects.update(projectId) { p ->
            val keep = if (replaceApproved) emptyList() else p.scenes.filter { it.status == SceneStatus.APPROVED }
            p.copy(scenes = StoryboardOps.renumber(keep.sortedBy { it.order } + built), captionCues = null, finalVideoUri = null)
        }
    }

    fun addScene(afterIndex: Int) = viewModelScope.launch {
        c.projects.update(projectId) { p ->
            p.copy(scenes = StoryboardOps.insertAfter(p.scenes, afterIndex, Scene(UUID.randomUUID().toString(), 0, "New scene: describe what happens")), captionCues = null)
        }
    }

    fun removeScene(id: String) = viewModelScope.launch {
        c.projects.update(projectId) { p -> p.copy(scenes = StoryboardOps.remove(p.scenes, id), captionCues = null) }
    }

    fun move(from: Int, to: Int) = viewModelScope.launch {
        c.projects.update(projectId) { p -> p.copy(scenes = StoryboardOps.move(p.scenes, from, to), captionCues = null) }
    }

    fun saveScene(scene: Scene) = viewModelScope.launch {
        val caps = _caps.value
        c.projects.update(projectId) { p ->
            val fixed = scene.copy(durationSec = caps?.clampDuration(scene.durationSec) ?: scene.durationSec)
            p.copy(scenes = StoryboardOps.edit(p.scenes, scene.id) { fixed }, captionCues = null)
        }
    }

    fun setApproved(sceneId: String, approved: Boolean) = viewModelScope.launch {
        c.projects.updateScene(projectId, sceneId) { s ->
            when {
                approved && s.clipUri != null -> s.copy(status = SceneStatus.APPROVED)
                !approved && s.status == SceneStatus.APPROVED -> s.copy(status = SceneStatus.READY)
                else -> s
            }
        }
    }

    /** Lock a random seed so regenerations of this scene keep a similar look. */
    fun lockSeed(sceneId: String, lock: Boolean) = viewModelScope.launch {
        c.projects.updateScene(projectId, sceneId) { it.copy(seed = if (lock) (it.seed ?: Random.nextLong(0, 4_294_967_295L)) else null) }
    }

    fun requestGenerate(sceneIds: List<String>) {
        if (sceneIds.isEmpty()) return
        _confirm.value = GenerateConfirm(sceneIds)
        estimateJob?.cancel()
        estimateJob = viewModelScope.launch {
            val p = project.value ?: return@launch
            _confirm.value = try {
                GenerateConfirm(sceneIds, estimate = c.coordinator.estimateScenes(p, sceneIds))
            } catch (e: BackendException) {
                GenerateConfirm(sceneIds, error = e.message)
            }
        }
    }

    fun dismissConfirm() { _confirm.value = null }

    fun confirmGenerate() {
        val ids = _confirm.value?.sceneIds ?: return
        _confirm.value = null
        viewModelScope.launch {
            for (id in ids) {
                try { c.coordinator.generateScene(projectId, id) } catch (e: BackendException) { _message.value = e.message }
            }
        }
    }

    fun cancel(job: JobEntity) = viewModelScope.launch { c.coordinator.cancel(job.idempotencyKey) }
    fun retry(job: JobEntity) = viewModelScope.launch {
        try { c.coordinator.retry(job.idempotencyKey) } catch (e: BackendException) { _message.value = e.message }
    }
}
