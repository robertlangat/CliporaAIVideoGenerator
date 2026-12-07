package com.clipora.app.ui.characters

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.clipora.app.AppContainer
import com.clipora.app.data.remote.BackendException
import com.clipora.app.ui.components.JobStatusChip
import com.clipora.app.ui.components.SampleBadge
import com.clipora.app.ui.components.SectionTitle
import com.clipora.app.ui.components.StylePicker
import com.clipora.app.ui.containerViewModel
import com.clipora.core.model.Character
import com.clipora.core.model.StylePresets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.random.Random

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharactersScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val c = com.clipora.app.ui.appContainer()
    val characterFlow = remember(c) { c.projects.observeCharacters() }
    val characters by characterFlow.collectAsState(initial = emptyList())
    Scaffold(
        topBar = { TopAppBar(title = { Text("Characters") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { onOpen("new") }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New character") }) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Saved characters keep the same description, outfit, style, seed and reference image across scenes and episodes. Mention a character by name in your script and Clipora adds them to the scene.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(characters, key = { it.id }) { ch ->
                OutlinedCard(onClick = { onOpen(ch.id) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (ch.referenceImageUri != null) {
                            AsyncImage(File(ch.referenceImageUri!!), contentDescription = "${ch.name} reference", contentScale = ContentScale.Crop,
                                modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.small))
                        } else Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(56.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ch.name, style = MaterialTheme.typography.titleMedium)
                            Text(ch.description, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                            Text(StylePresets.byId(ch.styleId).name + (ch.seed?.let { " · seed locked" } ?: ""), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

class CharacterViewModel(private val c: AppContainer, id: String) : ViewModel() {
    private val _character = MutableStateFlow<Character?>(null)
    val character = _character.asStateFlow()
    private val _message = MutableStateFlow<String?>(null); val message = _message.asStateFlow()
    private val characterId = if (id == "new") UUID.randomUUID().toString() else id
    val avatarJob = c.db.jobs().observeAll().map { all -> all.firstOrNull { it.characterId == characterId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private var selfiePath: String? = null
    private val _selfie = MutableStateFlow<String?>(null); val selfie = _selfie.asStateFlow()

    init {
        viewModelScope.launch {
            _character.value = c.projects.getCharacter(characterId) ?: Character(characterId, "", "", seed = Random.nextLong(0, 4_294_967_295L))
        }
        // Pick up the avatar image when the background job lands it.
        viewModelScope.launch {
            avatarJob.collect { job ->
                if (job?.localPath != null) c.projects.getCharacter(characterId)?.let { _character.value = it }
            }
        }
    }

    fun edit(t: (Character) -> Character) { _character.value = _character.value?.let(t) }
    fun clearMessage() { _message.value = null }

    fun save(onDone: () -> Unit) = viewModelScope.launch {
        val ch = _character.value ?: return@launch
        if (ch.name.isBlank()) { _message.value = "Give the character a name."; return@launch }
        c.projects.saveCharacter(ch); onDone()
    }

    fun delete(onDone: () -> Unit) = viewModelScope.launch { c.projects.deleteCharacter(characterId); onDone() }

    fun onReferencePicked(uri: android.net.Uri, asSelfie: Boolean) = viewModelScope.launch {
        val dir = File(c.projects.mediaDir, "characters/$characterId")
        val file = runCatching { c.projects.importImage(dir, uri) }.getOrElse { _message.value = "Couldn't read that image."; return@launch }
        if (asSelfie) { selfiePath = file.absolutePath; _selfie.value = file.absolutePath }
        else edit { it.copy(referenceImageUri = file.absolutePath, referenceUploadId = null) }
    }

    fun generateAvatar() = viewModelScope.launch {
        val ch = _character.value ?: return@launch
        val path = selfiePath ?: run { _message.value = "Choose a selfie first."; return@launch }
        if (ch.name.isBlank()) { _message.value = "Give the character a name first."; return@launch }
        c.projects.saveCharacter(ch)
        try {
            c.coordinator.generateAvatar(ch, path, ch.styleId, isDemo = c.settings.settings.value.demoMode)
        } catch (e: BackendException) { _message.value = e.message }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterEditorScreen(characterId: String, startWithAvatar: Boolean, onBack: () -> Unit) {
    val vm = containerViewModel(key = "character-$characterId") { CharacterViewModel(it, characterId) }
    val character by vm.character.collectAsState()
    val job by vm.avatarJob.collectAsState()
    val selfie by vm.selfie.collectAsState()
    val message by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var pickingSelfie by remember { mutableStateOf(false) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.onReferencePicked(it, pickingSelfie) } }
    fun pick(selfieMode: Boolean) { pickingSelfie = selfieMode; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    val ch = character ?: return
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (ch.name.isBlank()) "New character" else ch.name) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = { if (characterId != "new") IconButton(onClick = { vm.delete(onBack) }) { Icon(Icons.Filled.Delete, contentDescription = "Delete character") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(ch.name, { v -> vm.edit { it.copy(name = v) } }, label = { Text("Name (use it in scripts)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(ch.description, { v -> vm.edit { it.copy(description = v) } }, label = { Text("Look: face, hair, body, age range") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(ch.outfit, { v -> vm.edit { it.copy(outfit = v) } }, label = { Text("Outfit") }, modifier = Modifier.fillMaxWidth())
            SectionTitle("Visual style")
            StylePicker(StylePresets.ALL, ch.styleId, { id -> vm.edit { it.copy(styleId = id) } })

            SectionTitle("Reference image")
            ch.referenceImageUri?.let {
                AsyncImage(File(it), contentDescription = "${ch.name} reference image", modifier = Modifier.size(180.dp).clip(MaterialTheme.shapes.medium))
                if (job?.isSample == true && job?.localPath == it) SampleBadge(text = "DEMO · sample avatar")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pick(false) }) { Text(if (ch.referenceImageUri == null) "Add reference image" else "Replace image") }
            }
            Row(Modifier.fillMaxWidth().toggleable(ch.likenessConsent, role = Role.Checkbox, onValueChange = { v -> vm.edit { it.copy(likenessConsent = v) } }), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = ch.likenessConsent, onCheckedChange = null)
                Text("If this reference shows a real person, it's me or I have their permission to use their likeness.", style = MaterialTheme.typography.bodyMedium)
            }
            Text("Seed: ${ch.seed ?: "random"} — reused for every scene with this character so their look stays consistent. If a scene drifts, regenerate just that scene.",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionTitle(if (startWithAvatar) "Selfie → cartoon avatar" else "Make a cartoon avatar from a selfie")
            Text("Clipora turns your selfie into a stylised character in the style above and saves it as this character's reference image.", style = MaterialTheme.typography.bodyMedium)
            selfie?.let { AsyncImage(File(it), contentDescription = "Selected selfie", modifier = Modifier.size(120.dp).clip(MaterialTheme.shapes.medium)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { pick(true) }) { Text(if (selfie == null) "Choose selfie" else "Change selfie") }
                Button(enabled = selfie != null && ch.likenessConsent && job?.isActive != true, onClick = vm::generateAvatar) { Text("Create avatar") }
            }
            if (!ch.likenessConsent) Text("Tick the permission box above to create an avatar from a real photo.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            JobStatusChip(job)
            job?.takeIf { it.status == "failed" }?.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Button(onClick = { vm.save(onBack) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Save character") }
        }
    }
}

