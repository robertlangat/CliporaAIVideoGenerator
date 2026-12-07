package com.clipora.app.data.repo

import android.content.Context
import android.net.Uri
import com.clipora.app.data.local.CharacterEntity
import com.clipora.app.data.local.CliporaDatabase
import com.clipora.app.data.local.ProjectEntity
import com.clipora.core.model.AspectRatio
import com.clipora.core.model.Character
import com.clipora.core.model.CreationMode
import com.clipora.core.model.Project
import com.clipora.core.model.Scene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Local source of truth for drafts. Every edit is written straight to Room, so drafts survive the
 * app being closed or killed at any point.
 */
class ProjectRepository(
    private val context: Context,
    private val db: CliporaDatabase,
    private val json: Json,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val writeLock = Mutex()

    val mediaDir: File get() = File(context.filesDir, "media").apply { mkdirs() }

    fun observeProjects(): Flow<List<Project>> = db.projects().observeAll().map { list -> list.mapNotNull(::decode) }
    fun observeProject(id: String): Flow<Project?> = db.projects().observe(id).map { it?.let(::decode) }
    suspend fun getProject(id: String): Project? = db.projects().get(id)?.let(::decode)

    fun observeCharacters(): Flow<List<Character>> = db.characters().observeAll().map { list ->
        list.mapNotNull { runCatching { json.decodeFromString<Character>(it.payload) }.getOrNull() }
    }
    suspend fun allCharacters(): List<Character> = db.characters().all().mapNotNull { runCatching { json.decodeFromString<Character>(it.payload) }.getOrNull() }
    suspend fun getCharacter(id: String): Character? = db.characters().get(id)?.let { json.decodeFromString<Character>(it.payload) }

    suspend fun createProject(mode: CreationMode, isDemo: Boolean, title: String? = null, styleId: String? = null, aspect: AspectRatio = AspectRatio.DEFAULT): Project {
        val now = clock()
        val project = Project(
            id = UUID.randomUUID().toString(),
            title = title ?: defaultTitle(mode),
            mode = mode,
            aspectRatio = aspect,
            styleId = styleId ?: com.clipora.core.model.StylePresets.CARTOON_2D.id,
            isDemo = isDemo,
            createdAt = now,
            updatedAt = now,
        )
        save(project)
        return project
    }

    /** Atomic read-modify-write so concurrent workers and the editor never clobber each other. */
    suspend fun update(id: String, transform: (Project) -> Project): Project? = writeLock.withLock {
        val current = getProject(id) ?: return null
        val next = transform(current).copy(updatedAt = clock())
        saveUnlocked(next)
        next
    }

    suspend fun updateScene(projectId: String, sceneId: String, transform: (Scene) -> Scene) =
        update(projectId) { p -> p.copy(scenes = p.scenes.map { if (it.id == sceneId) transform(it) else it }) }

    suspend fun save(project: Project) = writeLock.withLock { saveUnlocked(project) }

    private suspend fun saveUnlocked(project: Project) {
        db.projects().upsert(ProjectEntity(project.id, project.title, project.mode.id, project.updatedAt, project.isDemo, json.encodeToString(project)))
    }

    suspend fun deleteProject(id: String) = writeLock.withLock {
        db.projects().delete(id)
        db.jobs().deleteForProject(id)
        withContext(Dispatchers.IO) { File(mediaDir, id).deleteRecursively() }
    }

    suspend fun saveCharacter(character: Character) {
        db.characters().upsert(CharacterEntity(character.id, character.name, clock(), json.encodeToString(character)))
    }

    suspend fun deleteCharacter(id: String) = db.characters().delete(id)

    /** Directory for one project's local media (photos, clips, exports). */
    fun projectDir(projectId: String) = File(mediaDir, projectId).apply { mkdirs() }

    /**
     * Copies a picked image into app storage. The photo picker grant can expire, so keeping our own
     * copy lets an interrupted upload resume later without asking the user to pick again.
     */
    suspend fun importImage(ownerDir: File, uri: Uri): File = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
        val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
        val dest = File(ownerDir.apply { mkdirs() }, "photo_${clock()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input -> dest.outputStream().use { input.copyTo(it) } }
            ?: error("Couldn't read the selected image")
        dest
    }

    private fun decode(e: ProjectEntity): Project? = runCatching { json.decodeFromString<Project>(e.payload) }.getOrNull()

    private fun defaultTitle(mode: CreationMode) = when (mode) {
        CreationMode.TEXT_TO_VIDEO -> "Untitled story"
        CreationMode.PHOTO_TO_VIDEO -> "Photo animation"
        CreationMode.FACELESS_STORY -> "Faceless episode"
        CreationMode.EXPLAINER -> "Explainer"
    }
}
