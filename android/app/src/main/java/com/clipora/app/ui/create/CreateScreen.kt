package com.clipora.app.ui.create

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clipora.app.ui.appContainer
import com.clipora.app.ui.components.DemoBanner
import com.clipora.app.ui.theme.Coral
import com.clipora.app.ui.theme.Ink
import com.clipora.app.ui.theme.Sun
import com.clipora.app.ui.theme.Violet
import com.clipora.core.model.CreationMode
import com.clipora.core.model.StylePresets
import com.clipora.core.storyboard.StoryboardBuilder
import com.clipora.core.templates.StoryTemplates
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun CreateScreen(
    onOpenProject: (String, CreationMode) -> Unit,
    onTemplates: () -> Unit,
    onCharacters: () -> Unit,
    onNewAvatar: () -> Unit,
) {
    val container = appContainer()
    val settings by container.settings.settings.collectAsState()
    val scope = rememberCoroutineScope()
    fun start(mode: CreationMode, styleId: String? = null) = scope.launch {
        val p = container.projects.createProject(mode, isDemo = settings.demoMode, styleId = styleId)
        onOpenProject(p.id, mode)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Clipora", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
        Text("Turn ideas, scripts and photos into short animated videos.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (settings.demoMode) DemoBanner()

        HeroCard(
            title = "Text to Video",
            subtitle = "Type an idea or paste a full script. Get an editable storyboard, then generate scene by scene.",
            icon = Icons.Filled.TextFields,
            brush = Brush.linearGradient(listOf(Violet, Coral)),
            onClick = { start(CreationMode.TEXT_TO_VIDEO) },
        )
        HeroCard(
            title = "Photo to Video",
            subtitle = "Pick a photo and describe the motion. Portrait, pan, cartoon, retro and more.",
            icon = Icons.Filled.Image,
            brush = Brush.linearGradient(listOf(Coral, Sun)),
            onClick = { start(CreationMode.PHOTO_TO_VIDEO) },
        )

        Text("More ways to create", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SmallCard("Faceless story", "Narrated episodes with recurring characters", Icons.Filled.MenuBook, Modifier.weight(1f)) {
                start(CreationMode.FACELESS_STORY, StylePresets.STORYBOOK.id)
            }
            SmallCard("Explainer", "Clean animated lessons and product demos", Icons.Filled.Lightbulb, Modifier.weight(1f)) {
                start(CreationMode.EXPLAINER, StylePresets.EXPLAINER.id)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SmallCard("Templates", "Stories, sketches, tutorials, lessons", Icons.Filled.ViewQuilt, Modifier.weight(1f), onTemplates)
            SmallCard("Characters", "Save looks to reuse across episodes", Icons.Filled.Groups, Modifier.weight(1f), onCharacters)
        }
        SmallCard("Selfie to cartoon avatar", "Turn your selfie into a reusable character (your consent required)", Icons.Filled.Face, Modifier.fillMaxWidth(), onNewAvatar)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HeroCard(title: String, subtitle: String, icon: ImageVector, brush: Brush, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp),
    ) {
        Column(Modifier.fillMaxWidth().background(brush).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.headlineMedium, color = Color.White)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Color.White)
            }
            Spacer(Modifier.height(8.dp))
            // Dark ink text on the lighter end keeps contrast high across the gradient.
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = Color.White,
                modifier = Modifier.clip(MaterialTheme.shapes.small).background(Ink.copy(alpha = 0.35f)).padding(8.dp))
        }
    }
}

@Composable
private fun SmallCard(title: String, subtitle: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = modifier.heightIn(min = 112.dp)) {
        Column(Modifier.padding(14.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(onBack: () -> Unit, onOpenProject: (String) -> Unit) {
    val container = appContainer()
    val settings by container.settings.settings.collectAsState()
    val scope = rememberCoroutineScope()
    Scaffold(topBar = {
        TopAppBar(title = { Text("Storyboard templates") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        })
    }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StoryTemplates.ALL.forEach { t ->
                OutlinedCard(onClick = {
                    scope.launch {
                        val p = container.projects.createProject(t.mode, settings.demoMode, title = t.name, styleId = t.styleId)
                        val characters = container.projects.allCharacters()
                        val scenes = StoryboardBuilder({ UUID.randomUUID().toString() }).build(t.script, characters)
                        container.projects.save(p.copy(sourceText = t.script, scenes = scenes))
                        onOpenProject(p.id)
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(t.name, style = MaterialTheme.typography.titleMedium)
                        Text(t.summary + " · " + StylePresets.byId(t.styleId).name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
