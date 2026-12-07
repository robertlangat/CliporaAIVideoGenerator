package com.clipora.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.clipora.app.ui.characters.CharacterEditorScreen
import com.clipora.app.ui.characters.CharactersScreen
import com.clipora.app.ui.create.CreateScreen
import com.clipora.app.ui.create.TemplatesScreen
import com.clipora.app.ui.editor.StoryboardEditorScreen
import com.clipora.app.ui.finish.FinishScreen
import com.clipora.app.ui.photo.PhotoToVideoScreen
import com.clipora.app.ui.projects.ProjectsScreen
import com.clipora.app.ui.settings.SettingsScreen
import com.clipora.core.model.CreationMode

object Routes {
    const val CREATE = "create"
    const val PROJECTS = "projects"
    const val SETTINGS = "settings"
    const val TEMPLATES = "templates"
    const val CHARACTERS = "characters"
    fun editor(id: String) = "editor/$id"
    fun photo(id: String) = "photo/$id"
    fun finish(id: String) = "finish/$id"
    fun character(id: String) = "character/$id"
    fun forProject(id: String, mode: CreationMode) = if (mode == CreationMode.PHOTO_TO_VIDEO) photo(id) else editor(id)
}

private data class TopDest(val route: String, val label: String, val icon: ImageVector)

private val topDestinations = listOf(
    TopDest(Routes.CREATE, "Create", Icons.Filled.AddCircle),
    TopDest(Routes.PROJECTS, "Projects", Icons.Filled.VideoLibrary),
    TopDest(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
)

@Composable
fun CliporaNavHost(openProjectId: String?, onOpenedProject: () -> Unit, nav: NavHostController = rememberNavController()) {
    val container = appContainer()
    LaunchedEffect(openProjectId) {
        val id = openProjectId ?: return@LaunchedEffect
        container.projects.getProject(id)?.let { p ->
            nav.navigate(if (p.finalVideoUri != null) Routes.finish(id) else Routes.forProject(id, p.mode))
        }
        onOpenedProject()
    }
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    Scaffold(
        bottomBar = {
            if (topDestinations.any { it.route == current }) {
                NavigationBar {
                    topDestinations.forEach { d ->
                        NavigationBarItem(
                            selected = current == d.route,
                            onClick = {
                                nav.navigate(d.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(d.icon, contentDescription = null) },
                            label = { Text(d.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Routes.CREATE, modifier = Modifier.padding(padding)) {
            composable(Routes.CREATE) {
                CreateScreen(
                    onOpenProject = { id, mode -> nav.navigate(Routes.forProject(id, mode)) },
                    onTemplates = { nav.navigate(Routes.TEMPLATES) },
                    onCharacters = { nav.navigate(Routes.CHARACTERS) },
                    onNewAvatar = { nav.navigate(Routes.character("new?avatar=1")) },
                )
            }
            composable(Routes.PROJECTS) {
                ProjectsScreen(onOpen = { id, mode -> nav.navigate(Routes.forProject(id, mode)) })
            }
            composable(Routes.SETTINGS) { SettingsScreen(onCharacters = { nav.navigate(Routes.CHARACTERS) }) }
            composable(Routes.TEMPLATES) {
                TemplatesScreen(onBack = { nav.popBackStack() }, onOpenProject = { id ->
                    nav.navigate(Routes.editor(id)) { popUpTo(Routes.CREATE) }
                })
            }
            composable("editor/{id}") { entry ->
                val id = entry.arguments?.getString("id")!!
                StoryboardEditorScreen(id, onBack = { nav.popBackStack() }, onFinish = { nav.navigate(Routes.finish(id)) },
                    onCharacters = { nav.navigate(Routes.CHARACTERS) })
            }
            composable("photo/{id}") { entry ->
                val id = entry.arguments?.getString("id")!!
                PhotoToVideoScreen(id, onBack = { nav.popBackStack() }, onFinish = { nav.navigate(Routes.finish(id)) })
            }
            composable("finish/{id}") { entry ->
                FinishScreen(entry.arguments?.getString("id")!!, onBack = { nav.popBackStack() })
            }
            composable(Routes.CHARACTERS) {
                CharactersScreen(onBack = { nav.popBackStack() }, onOpen = { nav.navigate(Routes.character(it)) })
            }
            composable(
                "character/{id}?avatar={avatar}",
                arguments = listOf(navArgument("avatar") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                CharacterEditorScreen(
                    characterId = entry.arguments?.getString("id")!!,
                    startWithAvatar = entry.arguments?.getString("avatar") == "1",
                    onBack = { nav.popBackStack() },
                )
            }
        }
    }
}
