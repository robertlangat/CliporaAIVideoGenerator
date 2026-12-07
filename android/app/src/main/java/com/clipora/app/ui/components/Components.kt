package com.clipora.app.ui.components

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.remote.EstimateDto
import com.clipora.core.jobs.JobStatus
import com.clipora.core.model.AspectRatio
import com.clipora.core.model.ProviderCapabilities
import com.clipora.core.model.StylePreset
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File

/** Media3 player for local MP4s (or a list played back-to-back as a rough storyboard preview). */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    files: List<String>,
    aspect: AspectRatio,
    modifier: Modifier = Modifier,
    label: String = "Video preview",
    autoPlay: Boolean = false,
) {
    val context = LocalContext.current
    val player = remember(files) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItems(files.map { MediaItem.fromUri(Uri.fromFile(File(it))) })
            prepare()
            playWhenReady = autoPlay
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        factory = { ctx -> PlayerView(ctx).apply { this.player = player; useController = true; setShowNextButton(files.size > 1); setShowPreviousButton(files.size > 1) } },
        update = { it.player = player },
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspect.widthUnits.toFloat() / aspect.heightUnits, matchHeightConstraintsFirst = aspect == AspectRatio.PORTRAIT_9_16)
            .clip(MaterialTheme.shapes.medium)
            .background(Color.Black)
            .semantics { contentDescription = label },
    )
}

/** Plays a bundled raw audio resource (music preview) or a local audio file. */
@Composable
fun rememberAudioPreviewPlayer(): ExoPlayer {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}

@Composable
fun SampleBadge(modifier: Modifier = Modifier, text: String = "DEMO · sample output") {
    Surface(color = MaterialTheme.colorScheme.tertiary, contentColor = MaterialTheme.colorScheme.onTertiary, shape = RoundedCornerShape(50), modifier = modifier) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Science, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun DemoBanner(modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f), shape = MaterialTheme.shapes.medium, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Science, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(10.dp))
            Text(
                "Demo mode: generations are simulated and every result is a labelled sample clip. No credits are used. Turn it off in Settings to use your Clipora server.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

fun connectivityFlow(context: Context) = callbackFlow {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    fun online() = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(online()) }
        override fun onLost(network: Network) { trySend(online()) }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(online()) }
    }
    trySend(online())
    cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
    awaitClose { cm.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

@Composable
fun OfflineBanner(needsNetwork: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val onlineFlow = remember(context) { connectivityFlow(context) }
    val online by onlineFlow.collectAsState(initial = true)
    if (!online && needsNetwork) {
        Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = MaterialTheme.shapes.medium, modifier = modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CloudOff, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text("You're offline. Edits are saved on this device; generation requests will send automatically when you're back online.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Status chip that only shows a percentage when the backend reports real progress. */
@Composable
fun JobStatusChip(job: JobEntity?, modifier: Modifier = Modifier) {
    if (job == null) return
    val (label, color) = when (job.status) {
        JobEntity.STATUS_SUBMITTING -> (if (job.errorMessage != null) "Waiting to send" else "Sending") to MaterialTheme.colorScheme.outline
        JobStatus.QUEUED.wire -> "Queued" to MaterialTheme.colorScheme.outline
        JobStatus.GENERATING.wire -> (job.progress?.let { "Generating ${(it * 100).toInt()}%" } ?: "Generating") to MaterialTheme.colorScheme.primary
        JobStatus.ASSEMBLING.wire -> "Assembling" to MaterialTheme.colorScheme.primary
        JobStatus.COMPLETE.wire -> (if (job.localPath == null) "Downloading" else "Complete") to Color(0xFF2BD4A4)
        JobStatus.FAILED.wire -> "Failed" to MaterialTheme.colorScheme.error
        JobStatus.CANCELLED.wire -> "Cancelled" to MaterialTheme.colorScheme.outline
        else -> job.status to MaterialTheme.colorScheme.outline
    }
    Column(modifier.semantics(mergeDescendants = true) { stateDescription = label }) {
        AssistChip(onClick = {}, label = { Text(label) }, colors = AssistChipDefaults.assistChipColors(labelColor = color))
        val active = job.isActive && job.status != JobStatus.COMPLETE.wire
        if (active) {
            val p = job.progress
            if (p != null) LinearProgressIndicator(progress = { p.toFloat() }, modifier = Modifier.width(140.dp))
            else LinearProgressIndicator(modifier = Modifier.width(140.dp))
        }
    }
}

@Composable
fun StylePicker(styles: List<StylePreset>, selectedId: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(styles, key = { it.id }) { style ->
            val selected = style.id == selectedId
            Column(
                Modifier
                    .width(112.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                    .clickable(role = Role.RadioButton) { onSelect(style.id) }
                    .semantics { stateDescription = if (selected) "Selected" else "Not selected" }
                    .padding(8.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(Brush.linearGradient(style.swatch.map { Color(it) })),
                )
                Spacer(Modifier.height(6.dp))
                Text(style.name, style = MaterialTheme.typography.labelLarge)
                Text(style.tagline, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Only the ratios the selected provider/mode supports are offered. */
@Composable
fun RatioPicker(supported: List<AspectRatio>, selected: AspectRatio, caps: ProviderCapabilities?, onSelect: (AspectRatio) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        supported.forEach { r ->
            FilterChip(
                selected = r == selected,
                onClick = { onSelect(r) },
                label = { Text(r.label + (caps?.resolutions?.get(r)?.let { " · ${it.first}×${it.second}" } ?: "")) },
            )
        }
    }
}

@Composable
fun ConfirmGenerateDialog(
    title: String,
    estimate: EstimateDto?,
    estimateError: String?,
    isDemo: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    estimate == null && estimateError == null -> { Text("Checking cost and quota…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    estimate == null -> Text("Couldn't get a cost estimate: $estimateError")
                    else -> {
                        Text("Duration: ${estimate.durationSec} s")
                        if (estimate.width != null && estimate.height != null) Text("Resolution: ${estimate.width}×${estimate.height}")
                        if (isDemo) Text("Cost: none (demo sample output)")
                        else {
                            Text("Cost: ${estimate.credits} credits (≈ $%.2f)".format(estimate.usd))
                            Text("Remaining this month: ${estimate.creditsRemaining} credits")
                        }
                        if (!estimate.allowed) Text(estimate.reason ?: "Not allowed", color = MaterialTheme.colorScheme.error)
                        else if (estimate.reason != null) Text(estimate.reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = estimate?.allowed == true) { Text("Generate") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
fun Dot(color: Color) = Box(Modifier.size(8.dp).clip(CircleShape).background(color))
