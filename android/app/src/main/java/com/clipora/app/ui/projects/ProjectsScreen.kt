package com.clipora.app.ui.projects

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clipora.app.AppContainer
import com.clipora.app.data.local.JobEntity
import com.clipora.app.ui.components.SampleBadge
import com.clipora.app.ui.containerViewModel
import com.clipora.core.model.CreationMode
import com.clipora.core.model.Project
import com.clipora.core.model.SceneStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProjectsViewModel(private val c: AppContainer) : ViewModel() {
    val projects = c.projects.observeProjects().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val jobs = c.db.jobs().observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _message = MutableStateFlow<String?>(null); val message = _message.asStateFlow()

    /** Deletes server-side media first (if any), then the local draft and files. */
    fun delete(p: Project) = viewModelScope.launch {
        val serverOk = runCatching { c.backends.forProject(p).deleteProject(p.id) }.isSuccess
        c.projects.deleteProject(p.id)
        _message.value = if (serverOk || p.isDemo) "Deleted" else "Deleted on this device. Server copies will be removed by retention, or retry from Settings when online."
    }
}

@Composable
fun ProjectsScreen(onOpen: (String, CreationMode) -> Unit) {
    val vm = containerViewModel { ProjectsViewModel(it) }
    val projects by vm.projects.collectAsState()
    val jobs by vm.jobs.collectAsState()
    var deleting by remember { mutableStateOf<Project?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Projects", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (projects.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No projects yet. Start one from Create — drafts save automatically.", style = MaterialTheme.typography.bodyLarge)
            }
            return
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
            items(projects, key = { it.id }) { p ->
                val active = jobs.filter { it.projectId == p.id && it.isActive }
                OutlinedCard(onClick = { onOpen(p.id, p.mode) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(p.title, style = MaterialTheme.typography.titleMedium)
                            Text("${p.mode.title} · ${p.aspectRatio.id} · ${DateUtils.getRelativeTimeSpanString(p.updatedAt)}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(statusLine(p, active), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            if (p.isDemo) SampleBadge(text = "Demo project")
                        }
                        IconButton(onClick = { deleting = p }) { Icon(Icons.Filled.Delete, contentDescription = "Delete ${p.title}") }
                    }
                }
            }
        }
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${p.title}\"?") },
            text = { Text("This removes the draft, its clips and exports from this device and asks the server to delete its uploads and generated videos. Videos you already saved to your gallery stay.") },
            confirmButton = { TextButton(onClick = { vm.delete(p); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private fun statusLine(p: Project, active: List<JobEntity>): String = when {
    active.any { it.kind == "assemble" } -> "Assembling…"
    active.isNotEmpty() -> "${active.size} generating"
    p.finalVideoUri != null -> "Video ready"
    p.scenes.isEmpty() -> "Draft"
    else -> "${p.scenes.count { it.status == SceneStatus.APPROVED }}/${p.scenes.size} scenes approved"
}
