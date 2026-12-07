package com.clipora.app.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clipora.app.BuildConfig
import com.clipora.app.data.remote.UsageDto
import com.clipora.app.ui.appContainer
import com.clipora.app.ui.components.SectionTitle
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onCharacters: () -> Unit) {
    val c = appContainer()
    val settings by c.settings.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var url by rememberSaveable(settings.apiBaseUrl) { mutableStateOf(settings.apiBaseUrl) }
    var usage by remember { mutableStateOf<UsageDto?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        c.settings.setNotificationsEnabled(granted)
        if (!granted) status = "Notifications are off. You can allow them in system settings."
    }

    LaunchedEffect(settings.demoMode, settings.apiBaseUrl) {
        usage = null
        if (!settings.demoMode) {
            status = try { usage = c.backends.api.usage(); null } catch (e: Exception) { "Server: ${e.message}" }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })

        SectionTitle("Generation")
        ListItem(
            headlineContent = { Text("Demo mode") },
            supportingContent = { Text("Simulated jobs with bundled, clearly labelled sample clips. No server or credits needed. Existing projects keep the mode they were created in.") },
            trailingContent = { Switch(checked = settings.demoMode, onCheckedChange = c.settings::setDemoMode) },
        )
        if (!settings.demoMode) {
            OutlinedTextField(url, { url = it }, label = { Text("Clipora server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { c.settings.setApiBaseUrl(url) }) { Text("Save URL") }
                TextButton(onClick = {
                    scope.launch {
                        status = try { val caps = c.backends.api.capabilities(); "Connected: ${caps.displayName}" + if (caps.isDemo) " (server demo provider)" else "" }
                        catch (e: Exception) { "Couldn't connect: ${e.message}" }
                    }
                }) { Text("Test connection") }
            }
            usage?.let { u ->
                Text("Credits this period: ${u.creditsUsed} used, ${u.creditsReserved} reserved of ${u.creditsLimit} (resets ${u.periodEnd.take(10)})")
                Text("Server keeps uploads ${u.retentionDaysUploads} days and generated videos ${u.retentionDaysOutputs} days.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }

        HorizontalDivider()
        SectionTitle("Notifications")
        ListItem(
            headlineContent = { Text("Tell me when a video is ready") },
            supportingContent = { Text("Only while Clipora is in the background.") },
            trailingContent = {
                Switch(checked = settings.notificationsEnabled, onCheckedChange = { on ->
                    if (on && Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else c.settings.setNotificationsEnabled(on)
                })
            },
        )

        HorizontalDivider()
        SectionTitle("Library")
        FilledTonalButton(onClick = onCharacters) { Text("Manage characters") }

        HorizontalDivider()
        SectionTitle("Privacy & content")
        Text(
            "• Drafts live on this device until you delete them.\n" +
                "• Uploaded photos and generated videos are stored on the Clipora server for a limited time (shown above) and deleted with the project.\n" +
                "• Prompts and uploads are checked against our content policy. Animating a real person requires their permission.\n" +
                "• Use Report on any finished video to flag a problem.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("Clipora ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
    }
}
