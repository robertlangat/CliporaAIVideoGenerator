package com.clipora.app.ui.finish

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import com.clipora.app.ui.components.ConfirmGenerateDialog
import com.clipora.app.ui.components.DemoBanner
import com.clipora.app.ui.components.JobStatusChip
import com.clipora.app.ui.components.OfflineBanner
import com.clipora.app.ui.components.SampleBadge
import com.clipora.app.ui.components.SectionTitle
import com.clipora.app.ui.components.VideoPlayer
import com.clipora.app.ui.components.rememberAudioPreviewPlayer
import com.clipora.app.ui.containerViewModel
import com.clipora.core.model.CaptionPosition
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FinishScreen(projectId: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "finish-$projectId") { FinishViewModel(it, projectId) }
    val project by vm.project.collectAsState()
    val jobs by vm.jobs.collectAsState()
    val confirm by vm.confirm.collectAsState()
    val message by vm.message.collectAsState()
    val info by vm.finalInfo.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }

    // --- Audio previews: bundled music via Media3; narration via on-device TTS (approximate voice). ---
    val musicPlayer = rememberAudioPreviewPlayer()
    var playingMusic by remember { mutableStateOf<String?>(null) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status -> if (status == TextToSpeech.SUCCESS) { engine?.setLanguage(Locale.getDefault()); tts = engine } }
        onDispose { engine?.stop(); engine?.shutdown() }
    }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.saveToGallery()
    }
    var editingCue by remember { mutableIntStateOf(-1) }
    var reporting by remember { mutableStateOf(false) }

    val p = project ?: return
    val approved = p.approvedScenes
    val assembleJob = jobs.firstOrNull { it.kind == "assemble" }
    val busy = assembleJob?.isActive == true && assembleJob.status != "complete"
    val cues = vm.cues(p)

    Scaffold(
        topBar = { TopAppBar(title = { Text("Finish & export") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (p.isDemo) DemoBanner()
            OfflineBanner(needsNetwork = !p.isDemo)

            SectionTitle("Approved scenes (${approved.size})")
            if (approved.isEmpty()) Text("Approve at least one generated scene in the storyboard first.")
            else {
                Text("Rough preview: approved clips play back-to-back without captions or audio.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                VideoPlayer(approved.mapNotNull { it.clipUri }, p.aspectRatio, Modifier.heightIn(max = 360.dp), label = "Approved scenes preview")
            }

            // Captions
            SectionTitle("Captions")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = p.captions.enabled, onCheckedChange = { vm.setCaptions(p.captions.copy(enabled = it)) },
                    modifier = Modifier.semantics { contentDescription = "Burn captions into the video" })
                Spacer(Modifier.width(8.dp)); Text("Burn captions into the video")
            }
            if (p.captions.enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaptionPosition.entries.forEach { pos ->
                        FilterChip(selected = p.captions.position == pos, onClick = { vm.setCaptionPosition(pos) }, label = { Text(pos.name.lowercase().replaceFirstChar { it.uppercase() }) })
                    }
                }
                if (cues.isEmpty()) Text("No narration yet, so there are no captions. Add narration to scenes or edit captions below.", style = MaterialTheme.typography.bodyMedium)
                cues.forEachIndexed { i, cue ->
                    ListItem(
                        headlineContent = { Text(cue.text) },
                        supportingContent = { Text("%.1fs – %.1fs".format(cue.startMs / 1000.0, cue.endMs / 1000.0)) },
                        trailingContent = { TextButton(onClick = { editingCue = i }) { Text("Edit") } },
                    )
                }
                if (p.captionCues != null) TextButton(onClick = vm::resetCues) { Text("Reset captions from narration") }
            }

            // Narration
            SectionTitle("Narration")
            val audio = p.audio
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = audio.narrationEnabled, onCheckedChange = { vm.setAudio(audio.copy(narrationEnabled = it)) },
                    modifier = Modifier.semantics { contentDescription = "Generate narration" })
                Spacer(Modifier.width(8.dp)); Text("Generate voice narration from scene narration")
            }
            if (audio.narrationEnabled) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FinishViewModel.VOICES.forEach { v -> FilterChip(selected = audio.voiceId == v, onClick = { vm.setAudio(audio.copy(voiceId = v)) }, label = { Text(v) }) }
                }
                val sample = approved.firstOrNull { it.narration.isNotBlank() }?.narration
                OutlinedButton(enabled = tts != null && sample != null, onClick = { tts?.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "preview") }) {
                    Icon(Icons.Filled.PlayArrow, null); Text("Preview narration text")
                }
                Text("Preview uses your phone's voice. The exported video uses the \"${audio.voiceId}\" voice.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Narration volume")
                Slider(audio.narrationVolume, { vm.setAudio(audio.copy(narrationVolume = it)) }, valueRange = 0f..1f, modifier = Modifier.semantics { contentDescription = "Narration volume" })
            }

            // Music
            SectionTitle("Background music")
            Column {
                (listOf<MusicTrack?>(null) + FinishViewModel.MUSIC).forEach { track ->
                    Row(Modifier.fillMaxWidth().selectable(selected = audio.musicTrackId == track?.id, role = Role.RadioButton, onClick = { vm.setAudio(audio.copy(musicTrackId = track?.id)) }),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = audio.musicTrackId == track?.id, onClick = null)
                        Text(track?.name ?: "No music", modifier = Modifier.weight(1f))
                        if (track != null) {
                            val playing = playingMusic == track.id
                            IconButton(onClick = {
                                if (playing) { musicPlayer.stop(); playingMusic = null } else {
                                    musicPlayer.setMediaItem(MediaItem.fromUri("android.resource://${context.packageName}/${track.rawRes}"))
                                    musicPlayer.volume = audio.musicVolume.coerceAtLeast(0.1f)
                                    musicPlayer.prepare(); musicPlayer.play(); playingMusic = track.id
                                }
                            }) { Icon(if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = if (playing) "Stop ${track.name}" else "Preview ${track.name}") }
                        }
                    }
                }
            }
            if (audio.musicTrackId != null) {
                Text("Music volume")
                Slider(audio.musicVolume, { vm.setAudio(audio.copy(musicVolume = it)); musicPlayer.volume = it }, valueRange = 0f..1f, modifier = Modifier.semantics { contentDescription = "Music volume" })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = audio.duckMusic, onCheckedChange = { vm.setAudio(audio.copy(duckMusic = it)) }, modifier = Modifier.semantics { contentDescription = "Lower music during narration" })
                    Spacer(Modifier.width(8.dp)); Text("Lower music during narration")
                }
            }

            // Assemble
            SectionTitle("Final video")
            assembleJob?.let { j ->
                JobStatusChip(j)
                if (j.status == "failed" || j.errorMessage != null) Text(j.errorMessage ?: "Assembly failed.", color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    busy -> OutlinedButton(onClick = { vm.cancel(assembleJob!!) }) { Text("Cancel") }
                    assembleJob?.status == "submitting" -> Button(onClick = { vm.retry(assembleJob) }) { Text("Retry sending") }
                    else -> Button(enabled = approved.isNotEmpty(), onClick = vm::requestAssemble) { Text(if (p.finalVideoUri == null) "Assemble video" else "Re-assemble with changes") }
                }
            }

            p.finalVideoUri?.let { path ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (p.isDemo || assembleJob?.isSample == true) SampleBadge(text = "DEMO · sample output, not your generated video")
                        VideoPlayer(listOf(path), p.aspectRatio, Modifier.heightIn(max = 460.dp), label = "Final video preview with audio")
                        info?.let { Text("MP4 · ${it.resolutionLabel} · ${it.durationLabel} · ${it.sizeBytes / 1024} KB", style = MaterialTheme.typography.labelLarge) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = {
                                val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                                if (needsPermission) storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else vm.saveToGallery()
                            }) { Icon(Icons.Filled.SaveAlt, null); Spacer(Modifier.width(6.dp)); Text("Save to gallery") }
                            Button(onClick = { vm.shareIntent()?.let(context::startActivity) }) { Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text("Share") }
                            TextButton(onClick = { reporting = true }) { Icon(Icons.Filled.Flag, null); Text("Report") }
                        }
                    }
                }
            }
        }
    }

    confirm?.let { ConfirmGenerateDialog("Assemble final video?", it.estimate, it.error, p.isDemo, vm::confirmAssemble, vm::dismissConfirm) }

    if (editingCue in cues.indices) {
        var text by rememberSaveable(editingCue) { mutableStateOf(cues[editingCue].text) }
        AlertDialog(
            onDismissRequest = { editingCue = -1 },
            title = { Text("Edit caption") },
            text = { OutlinedTextField(text, { text = it.take(200) }, label = { Text("Caption text (leave empty to remove)") }) },
            confirmButton = { TextButton(onClick = { vm.editCue(editingCue, text); editingCue = -1 }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editingCue = -1 }) { Text("Cancel") } },
        )
    }
    if (reporting) {
        var reason by rememberSaveable { mutableStateOf(FinishViewModel.REPORT_REASONS.first()) }
        var details by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reporting = false },
            title = { Text("Report this video") },
            text = {
                Column {
                    FinishViewModel.REPORT_REASONS.forEach { r ->
                        Row(Modifier.fillMaxWidth().selectable(reason == r, role = Role.RadioButton) { reason = r }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = reason == r, onClick = null); Text(r)
                        }
                    }
                    OutlinedTextField(details, { details = it }, label = { Text("Details (optional)") })
                }
            },
            confirmButton = { TextButton(onClick = { vm.report(reason, details); reporting = false }) { Text("Send report") } },
            dismissButton = { TextButton(onClick = { reporting = false }) { Text("Cancel") } },
        )
    }
}
