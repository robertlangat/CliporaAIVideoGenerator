package com.clipora.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clipora.app.data.local.JobEntity
import com.clipora.app.ui.components.ConfirmGenerateDialog
import com.clipora.app.ui.components.DemoBanner
import com.clipora.app.ui.components.JobStatusChip
import com.clipora.app.ui.components.OfflineBanner
import com.clipora.app.ui.components.RatioPicker
import com.clipora.app.ui.components.SampleBadge
import com.clipora.app.ui.components.SectionTitle
import com.clipora.app.ui.components.StylePicker
import com.clipora.app.ui.components.VideoPlayer
import com.clipora.app.ui.containerViewModel
import com.clipora.core.model.CameraMove
import com.clipora.core.model.Character
import com.clipora.core.model.ProviderCapabilities
import com.clipora.core.model.Scene
import com.clipora.core.model.SceneStatus
import com.clipora.core.model.StylePresets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryboardEditorScreen(projectId: String, onBack: () -> Unit, onFinish: () -> Unit, onCharacters: () -> Unit) {
    val vm = containerViewModel(key = "editor-$projectId") { EditorViewModel(it, projectId) }
    val project by vm.project.collectAsState()
    val jobs by vm.jobs.collectAsState()
    val characters by vm.characters.collectAsState()
    val caps by vm.caps.collectAsState()
    val script by vm.script.collectAsState()
    val confirm by vm.confirm.collectAsState()
    val message by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<Scene?>(null) }
    var askReplace by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }

    val p = project ?: return
    val scenes = p.scenes.sortedBy { it.order }
    val latestJob: (String) -> JobEntity? = { id -> jobs.firstOrNull { it.sceneId == id } }
    val drafts = scenes.filter { it.status == SceneStatus.DRAFT || it.status == SceneStatus.FAILED }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = "Project title ${p.title}. Double tap rename button to change." }) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = { renaming = true }) { Icon(Icons.Filled.Edit, contentDescription = "Rename project") }
                    IconButton(onClick = onCharacters) { Icon(Icons.Filled.Groups, contentDescription = "Characters") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            BottomAppBar {
                val approved = scenes.count { it.status == SceneStatus.APPROVED }
                Text("$approved/${scenes.size} approved · ${p.totalDurationSec}s", modifier = Modifier.padding(start = 16.dp).weight(1f), style = MaterialTheme.typography.labelLarge)
                OutlinedButton(enabled = drafts.isNotEmpty(), onClick = { vm.requestGenerate(drafts.map { it.id }) }) { Text("Generate ${drafts.size}") }
                Spacer(Modifier.width(8.dp))
                Button(enabled = approved > 0, onClick = onFinish, modifier = Modifier.padding(end = 12.dp)) { Text("Finish") }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                if (p.isDemo) DemoBanner()
                OfflineBanner(needsNetwork = !p.isDemo, modifier = Modifier.padding(top = 8.dp))
            }
            item {
                SectionTitle("Idea or script")
                OutlinedTextField(
                    value = script, onValueChange = vm::onScriptChange,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                    placeholder = { Text("A shy robot opens a bakery…\n\nOr paste a script with \"Scene 1:\", \"Narrator:\" and \"Setting:\" lines.") },
                    label = { Text("Your idea or full script") },
                )
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = {
                        if (scenes.any { it.status == SceneStatus.APPROVED }) askReplace = true else vm.buildStoryboard(true)
                    }) { Text(if (scenes.isEmpty()) "Build storyboard" else "Rebuild storyboard") }
                    TextButton(onClick = { vm.addScene(scenes.lastIndex) }) { Icon(Icons.Filled.Add, null); Text("Add scene") }
                }
            }
            item {
                SectionTitle("Style")
                StylePicker(StylePresets.ALL, p.styleId, vm::setStyle)
                SectionTitle("Format")
                val c = caps
                if (c != null) {
                    RatioPicker(c.ratiosFor(p.mode), p.aspectRatio, c, vm::setAspect)
                    if (scenes.any { it.clipUri != null }) Text("Format is locked once clips exist, so all scenes match.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${c.displayName}: ${c.minDurationSec}–${c.maxDurationSec} s per scene", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text("Loading provider options…")
            }
            if (scenes.isNotEmpty()) item { SectionTitle("Storyboard · ${scenes.size} scenes") }
            itemsIndexed(scenes, key = { _, s -> s.id }) { index, scene ->
                SceneCard(
                    index = index, count = scenes.size, scene = scene, job = latestJob(scene.id),
                    characters = characters, isDemo = p.isDemo, aspect = p.aspectRatio,
                    onEdit = { editing = scene },
                    onGenerate = { vm.requestGenerate(listOf(scene.id)) },
                    onApprove = { vm.setApproved(scene.id, it) },
                    onMoveUp = { vm.move(index, index - 1) },
                    onMoveDown = { vm.move(index, index + 1) },
                    onDelete = { vm.removeScene(scene.id) },
                    onAddAfter = { vm.addScene(index) },
                    onCancel = { j -> vm.cancel(j) },
                    onRetry = { j -> if (j.remoteId == null) vm.retry(j) else vm.requestGenerate(listOf(scene.id)) },
                    onLockSeed = { vm.lockSeed(scene.id, it) },
                )
            }
        }
    }

    confirm?.let { cf ->
        ConfirmGenerateDialog(
            title = if (cf.sceneIds.size == 1) "Generate this scene?" else "Generate ${cf.sceneIds.size} scenes?",
            estimate = cf.estimate, estimateError = cf.error, isDemo = p.isDemo,
            onConfirm = vm::confirmGenerate, onDismiss = vm::dismissConfirm,
        )
    }
    editing?.let { s ->
        SceneEditorDialog(s, characters, caps, onDismiss = { editing = null }, onSave = { vm.saveScene(it); editing = null })
    }
    if (askReplace) AlertDialog(
        onDismissRequest = { askReplace = false },
        title = { Text("Rebuild storyboard?") },
        text = { Text("You have approved scenes. Keep them and add the new scenes after them, or replace everything?") },
        confirmButton = { TextButton(onClick = { askReplace = false; vm.buildStoryboard(false) }) { Text("Keep approved") } },
        dismissButton = { TextButton(onClick = { askReplace = false; vm.buildStoryboard(true) }) { Text("Replace all") } },
    )
    if (renaming) {
        var title by rememberSaveable { mutableStateOf(p.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename project") },
            text = { OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Title") }) },
            confirmButton = { TextButton(onClick = { vm.rename(title); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneCard(
    index: Int, count: Int, scene: Scene, job: JobEntity?, characters: List<Character>, isDemo: Boolean,
    aspect: com.clipora.core.model.AspectRatio,
    onEdit: () -> Unit, onGenerate: () -> Unit, onApprove: (Boolean) -> Unit, onMoveUp: () -> Unit, onMoveDown: () -> Unit,
    onDelete: () -> Unit, onAddAfter: () -> Unit, onCancel: (JobEntity) -> Unit, onRetry: (JobEntity) -> Unit, onLockSeed: (Boolean) -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Scene ${index + 1}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    when (scene.status) {
                        SceneStatus.DRAFT -> "Draft"; SceneStatus.GENERATING -> "In progress"; SceneStatus.READY -> "Ready to review"
                        SceneStatus.APPROVED -> "Approved ✓"; SceneStatus.FAILED -> "Needs retry"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (scene.status == SceneStatus.APPROVED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(scene.description, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            val cast = characters.filter { it.id in scene.characterIds }.joinToString { it.name }
            Text(
                listOfNotNull(
                    "${scene.durationSec}s", scene.camera.label,
                    scene.background.takeIf { it.isNotBlank() }, cast.takeIf { it.isNotBlank() }?.let { "with $it" },
                    scene.seed?.let { "seed locked" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (scene.narration.isNotBlank()) Text("🎙 ${scene.narration}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)

            if (job != null && (job.isActive || job.status == "failed")) {
                JobStatusChip(job)
                if (job.status == "failed" || job.errorMessage != null) {
                    Text(job.errorMessage ?: "Generation failed.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
            scene.clipUri?.let { path ->
                if (isDemo || job?.isSample == true) SampleBadge()
                VideoPlayer(listOf(path), aspect, Modifier.heightIn(max = 360.dp), label = "Scene ${index + 1} clip")
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = "Edit scene ${index + 1}") }
                IconButton(onClick = onMoveUp, enabled = index > 0) { Icon(Icons.Filled.ArrowUpward, contentDescription = "Move scene ${index + 1} up") }
                IconButton(onClick = onMoveDown, enabled = index < count - 1) { Icon(Icons.Filled.ArrowDownward, contentDescription = "Move scene ${index + 1} down") }
                IconButton(onClick = onAddAfter) { Icon(Icons.Filled.Add, contentDescription = "Add scene after scene ${index + 1}") }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete scene ${index + 1}") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val active = job?.isActive == true && job.status != "complete"
                when {
                    active -> OutlinedButton(onClick = { onCancel(job!!) }) { Text("Cancel") }
                    job?.status == "failed" -> Button(onClick = { onRetry(job) }) { Text("Retry") }
                    scene.clipUri == null -> Button(onClick = onGenerate) { Text("Generate") }
                    else -> OutlinedButton(onClick = onGenerate) { Text("Regenerate") }
                }
                if (scene.clipUri != null && !active) {
                    FilterChip(selected = scene.status == SceneStatus.APPROVED, onClick = { onApprove(scene.status != SceneStatus.APPROVED) },
                        label = { Text(if (scene.status == SceneStatus.APPROVED) "Approved" else "Approve") })
                }
                FilterChip(selected = scene.seed != null, onClick = { onLockSeed(scene.seed == null) }, label = { Text("Lock look (seed)") })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SceneEditorDialog(scene: Scene, characters: List<Character>, caps: ProviderCapabilities?, onDismiss: () -> Unit, onSave: (Scene) -> Unit) {
    var description by rememberSaveable { mutableStateOf(scene.description) }
    var background by rememberSaveable { mutableStateOf(scene.background) }
    var narration by rememberSaveable { mutableStateOf(scene.narration) }
    var duration by rememberSaveable { mutableStateOf(scene.durationSec.toFloat()) }
    var camera by rememberSaveable { mutableStateOf(scene.camera.id) }
    var cast by remember { mutableStateOf(scene.characterIds.toSet()) }
    var keyframe by rememberSaveable { mutableStateOf(scene.useCharacterKeyframe) }
    var cameraOpen by remember { mutableStateOf(false) }
    val minD = caps?.minDurationSec ?: 2
    val maxD = caps?.maxDurationSec ?: 10

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit scene") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(description, { description = it }, label = { Text("What happens (visuals)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(background, { background = it }, label = { Text("Background / setting") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(narration, { narration = it }, label = { Text("Narration") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                ExposedDropdownMenuBox(expanded = cameraOpen, onExpandedChange = { cameraOpen = it }) {
                    OutlinedTextField(
                        value = CameraMove.fromId(camera).label, onValueChange = {}, readOnly = true, label = { Text("Camera movement") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(cameraOpen) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                    )
                    ExposedDropdownMenu(expanded = cameraOpen, onDismissRequest = { cameraOpen = false }) {
                        CameraMove.entries.forEach { m -> DropdownMenuItem(text = { Text(m.label) }, onClick = { camera = m.id; cameraOpen = false }) }
                    }
                }
                Text("Duration: ${duration.toInt()} s (estimated from narration; ${minD}–${maxD} s supported)")
                Slider(value = duration, onValueChange = { duration = it }, valueRange = minD.toFloat()..maxD.toFloat(), steps = (maxD - minD - 1).coerceAtLeast(0),
                    modifier = Modifier.semantics { contentDescription = "Scene duration in seconds" })
                if (characters.isNotEmpty()) {
                    Text("Characters in this scene", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        characters.forEach { ch ->
                            FilterChip(selected = ch.id in cast, onClick = { cast = if (ch.id in cast) cast - ch.id else cast + ch.id }, label = { Text(ch.name) })
                        }
                    }
                    if (caps?.supportsCharacterReferenceImages == true && characters.any { it.id in cast && it.referenceImageUri != null }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = keyframe, onCheckedChange = { keyframe = it })
                            Spacer(Modifier.width(8.dp))
                            Text("Match reference images (creates a consistent keyframe first; +${caps.keyframeCredits} credits)", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(scene.copy(description = description.trim(), background = background.trim(), narration = narration.trim(),
                    durationSec = duration.toInt(), camera = CameraMove.fromId(camera), characterIds = cast.toList(), useCharacterKeyframe = keyframe))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
