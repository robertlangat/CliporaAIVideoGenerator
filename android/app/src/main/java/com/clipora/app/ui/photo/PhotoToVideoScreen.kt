package com.clipora.app.ui.photo

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.clipora.app.AppContainer
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.remote.BackendException
import com.clipora.app.ui.components.ConfirmGenerateDialog
import com.clipora.app.ui.components.DemoBanner
import com.clipora.app.ui.components.JobStatusChip
import com.clipora.app.ui.components.OfflineBanner
import com.clipora.app.ui.components.RatioPicker
import com.clipora.app.ui.components.SampleBadge
import com.clipora.app.ui.components.SectionTitle
import com.clipora.app.ui.components.VideoPlayer
import com.clipora.app.ui.containerViewModel
import com.clipora.app.ui.editor.GenerateConfirm
import com.clipora.core.model.AspectRatio
import com.clipora.core.model.PhotoMotionPresets
import com.clipora.core.model.Project
import com.clipora.core.model.ProviderCapabilities
import com.clipora.core.model.Scene
import com.clipora.core.model.SceneStatus
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

@OptIn(FlowPreview::class)
class PhotoViewModel(private val c: AppContainer, private val projectId: String) : ViewModel() {
    val project: StateFlow<Project?> = c.projects.observeProject(projectId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val jobs: StateFlow<List<JobEntity>> = c.db.jobs().observeForProject(projectId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _caps = MutableStateFlow<ProviderCapabilities?>(null); val caps = _caps.asStateFlow()
    private val _prompt = MutableStateFlow(""); val prompt = _prompt.asStateFlow()
    private val _confirm = MutableStateFlow<GenerateConfirm?>(null); val confirm = _confirm.asStateFlow()
    private val _message = MutableStateFlow<String?>(null); val message = _message.asStateFlow()

    init {
        viewModelScope.launch {
            val p = project.filterNotNull().first()
            _prompt.value = p.photoMotionPrompt
            val caps = c.coordinator.capabilities(p)
            _caps.value = caps
            if (p.aspectRatio !in caps.imageToVideoRatios) update { it.copy(aspectRatio = caps.imageToVideoRatios.first()) }
            if (p.scenes.isEmpty()) update { it.copy(scenes = listOf(Scene("photo-$projectId", 0, "Photo animation", durationSec = 5))) }
        }
        viewModelScope.launch { _prompt.drop(1).debounce(400).collect { t -> update { it.copy(photoMotionPrompt = t) } } }
    }

    private suspend fun update(t: (Project) -> Project) { c.projects.update(projectId, t) }

    fun onPrompt(t: String) { _prompt.value = t }
    fun clearMessage() { _message.value = null }

    fun onPhotoPicked(uri: Uri) = viewModelScope.launch {
        try {
            val file = c.projects.importImage(File(c.projects.projectDir(projectId), "source"), uri)
            if (file.length() > MAX_BYTES) { file.delete(); _message.value = "That image is larger than 20 MB. Pick a smaller one."; return@launch }
            update { p -> p.copy(photoUri = file.absolutePath, photoUploadId = null, photoContainsPerson = null, likenessConsent = false) }
        } catch (e: Exception) {
            _message.value = "Couldn't read that image. Try another one."
        }
    }

    fun setPreset(id: String?) = viewModelScope.launch { update { it.copy(photoPresetId = id) } }
    fun setAspect(r: AspectRatio) = viewModelScope.launch { update { p -> if (p.scenes.any { it.clipUri != null }) p else p.copy(aspectRatio = r) } }
    fun setDuration(sec: Int) = viewModelScope.launch { update { p -> p.copy(scenes = p.scenes.map { it.copy(durationSec = sec) }) } }
    fun setContainsPerson(v: Boolean) = viewModelScope.launch { update { it.copy(photoContainsPerson = v, likenessConsent = if (!v) false else it.likenessConsent) } }
    fun setConsent(v: Boolean) = viewModelScope.launch { update { it.copy(likenessConsent = v) } }

    fun requestGenerate() {
        val p = project.value ?: return
        _confirm.value = GenerateConfirm(listOf("photo"))
        viewModelScope.launch {
            update { it.copy(photoMotionPrompt = _prompt.value) }
            _confirm.value = try {
                GenerateConfirm(listOf("photo"), estimate = c.coordinator.estimatePhoto(c.projects.getProject(p.id)!!))
            } catch (e: BackendException) { GenerateConfirm(listOf("photo"), error = e.message) }
        }
    }

    fun dismissConfirm() { _confirm.value = null }

    fun confirmGenerate() {
        _confirm.value = null
        viewModelScope.launch {
            try { c.coordinator.generatePhoto(projectId, project.value?.photoContainsPerson == true) }
            catch (e: BackendException) { _message.value = e.message }
        }
    }

    fun cancel(job: JobEntity) = viewModelScope.launch { c.coordinator.cancel(job.idempotencyKey) }
    fun retrySubmit(job: JobEntity) = viewModelScope.launch { c.coordinator.retry(job.idempotencyKey) }

    fun approve() = viewModelScope.launch {
        update { p -> p.copy(scenes = p.scenes.map { if (it.clipUri != null) it.copy(status = SceneStatus.APPROVED) else it }) }
    }

    companion object { const val MAX_BYTES = 20L * 1024 * 1024 }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoToVideoScreen(projectId: String, onBack: () -> Unit, onFinish: () -> Unit) {
    val vm = containerViewModel(key = "photo-$projectId") { PhotoViewModel(it, projectId) }
    val project by vm.project.collectAsState()
    val jobs by vm.jobs.collectAsState()
    val caps by vm.caps.collectAsState()
    val prompt by vm.prompt.collectAsState()
    val confirm by vm.confirm.collectAsState()
    val message by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }

    // Android system photo picker: no storage permission needed.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::onPhotoPicked) }

    val p = project ?: return
    val scene = p.scenes.firstOrNull()
    val job = jobs.firstOrNull { it.kind == "photo_clip" }
    val consentOk = p.photoContainsPerson == false || (p.photoContainsPerson == true && p.likenessConsent)
    val busy = job?.isActive == true && job.status != "complete"

    Scaffold(
        topBar = { TopAppBar(title = { Text("Photo to Video") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (p.isDemo) DemoBanner()
            OfflineBanner(needsNetwork = !p.isDemo)

            SectionTitle("1. Photo")
            if (p.photoUri != null) {
                AsyncImage(
                    model = File(p.photoUri!!), contentDescription = "Selected photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(MaterialTheme.shapes.medium),
                )
                if (caps?.supportsImageFirstFrame == true) Text("Your photo will be used as the opening frame.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null); Spacer(Modifier.width(8.dp))
                Text(if (p.photoUri == null) "Choose photo" else "Change photo")
            }
            Text("JPEG, PNG or WebP, up to 20 MB.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (p.photoUri != null) {
                SectionTitle("2. Who's in it?")
                Text("Does this photo show a real person?")
                Row(Modifier.fillMaxWidth()) {
                    listOf(true to "Yes", false to "No").forEach { (value, label) ->
                        Row(
                            Modifier.selectable(selected = p.photoContainsPerson == value, onClick = { vm.setContainsPerson(value) }, role = Role.RadioButton).padding(end = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = p.photoContainsPerson == value, onClick = null)
                            Text(label)
                        }
                    }
                }
                if (p.photoContainsPerson == true) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = p.likenessConsent, onValueChange = vm::setConsent, role = Role.Checkbox),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = p.likenessConsent, onCheckedChange = null)
                        Text("I am this person, or I have their permission to animate their likeness. I won't use it to deceive or harass anyone.", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            SectionTitle("3. Motion")
            OutlinedTextField(prompt, vm::onPrompt, modifier = Modifier.fillMaxWidth(), minLines = 2,
                label = { Text("Describe the motion, expression or camera move") },
                placeholder = { Text("She smiles and turns toward the window as the camera slowly pushes in") })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhotoMotionPresets.ALL.forEach { preset ->
                    FilterChip(selected = p.photoPresetId == preset.id, onClick = { vm.setPreset(if (p.photoPresetId == preset.id) null else preset.id) }, label = { Text(preset.name) })
                }
            }

            SectionTitle("4. Format")
            caps?.let { c ->
                RatioPicker(c.imageToVideoRatios, p.aspectRatio, c, vm::setAspect)
                val d = scene?.durationSec ?: 5
                Text("Length: $d s")
                Slider(value = d.toFloat(), onValueChange = { vm.setDuration(it.toInt()) }, valueRange = c.minDurationSec.toFloat()..c.maxDurationSec.toFloat(),
                    steps = (c.maxDurationSec - c.minDurationSec - 1).coerceAtLeast(0), modifier = Modifier.semantics { contentDescription = "Clip length in seconds" })
            }

            job?.let { j ->
                JobStatusChip(j)
                if (j.status == "failed" || (j.status == "submitting" && j.errorMessage != null)) {
                    Text(j.errorMessage ?: "Generation failed.", color = MaterialTheme.colorScheme.error)
                }
            }
            scene?.clipUri?.let { path ->
                if (p.isDemo || job?.isSample == true) SampleBadge()
                VideoPlayer(listOf(path), p.aspectRatio, Modifier.heightIn(max = 420.dp), label = "Animated photo preview")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    busy -> OutlinedButton(onClick = { vm.cancel(job!!) }) { Text("Cancel") }
                    job?.status == "submitting" -> Button(onClick = { vm.retrySubmit(job) }) { Text("Retry sending") }
                    else -> Button(enabled = p.photoUri != null && consentOk, onClick = vm::requestGenerate) {
                        Text(if (scene?.clipUri == null) "Generate" else "Regenerate")
                    }
                }
                if (scene?.clipUri != null && !busy) {
                    FilledTonalButton(onClick = { vm.approve(); onFinish() }) { Text("Use this · Finish") }
                }
            }
            if (p.photoUri != null && !consentOk) {
                Text("Answer the question about real people above to continue.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    confirm?.let { cf ->
        ConfirmGenerateDialog("Animate this photo?", cf.estimate, cf.error, p.isDemo, vm::confirmGenerate, vm::dismissConfirm)
    }
}
