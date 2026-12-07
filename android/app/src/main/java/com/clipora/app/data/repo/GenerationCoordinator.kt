package com.clipora.app.data.repo

import com.clipora.app.data.local.CliporaDatabase
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.remote.AssemblyClipDto
import com.clipora.app.data.remote.AssemblySpecDto
import com.clipora.app.data.remote.BackendException
import com.clipora.app.data.remote.CaptionCueDto
import com.clipora.app.data.remote.EstimateDto
import com.clipora.app.data.remote.GenerationBackend
import com.clipora.app.data.remote.JobRequestDto
import com.clipora.app.data.remote.NarrationLineDto
import com.clipora.app.work.WorkScheduler
import com.clipora.core.captions.CaptionBuilder
import com.clipora.core.jobs.IdempotencyKeys
import com.clipora.core.jobs.JobKind
import com.clipora.core.jobs.JobStatus
import com.clipora.core.model.Character
import com.clipora.core.model.Project
import com.clipora.core.model.ProviderCapabilities
import com.clipora.core.model.SceneStatus
import com.clipora.core.prompt.PromptComposer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A request frozen at the moment the user tapped Generate, plus local files still to upload. */
@Serializable
data class LocalJobRequest(
    val wire: JobRequestDto,
    val imageLocalPath: String? = null,
    val imageContainsPerson: Boolean = false,
    val references: List<LocalReference> = emptyList(),
)

@Serializable
data class LocalReference(val localPath: String, val tag: String, val containsPerson: Boolean, val consent: Boolean)

/**
 * Turns user intents into durable jobs. Each intent gets one idempotency key, recorded in Room
 * *before* any network call, and submission runs in WorkManager under a unique name equal to that
 * key. Double taps, process death and network retries therefore converge on the same server job.
 */
class GenerationCoordinator(
    private val db: CliporaDatabase,
    private val projects: ProjectRepository,
    private val backends: BackendProvider,
    private val scheduler: WorkScheduler,
    private val json: Json,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val intentLock = Mutex()

    suspend fun capabilities(project: Project?): ProviderCapabilities =
        runCatching { backends.forProject(project).capabilities() }.getOrElse {
            if (project?.isDemo == true || backends.demoModeOn) ProviderCapabilities.DEMO else ProviderCapabilities.RUNWAY_GEN45
        }

    // ---- Request builders -------------------------------------------------------------------

    private fun sceneRequest(project: Project, sceneId: String, characters: List<Character>, caps: ProviderCapabilities, key: String): LocalJobRequest {
        val scene = project.scenes.first { it.id == sceneId }
        val cast = characters.filter { it.id in scene.characterIds }
        val refs = if (scene.useCharacterKeyframe && caps.supportsCharacterReferenceImages)
            cast.filter { it.referenceImageUri != null }.take(3) else emptyList()
        val seed = scene.seed ?: cast.firstNotNullOfOrNull { it.seed }
        return LocalJobRequest(
            wire = JobRequestDto(
                idempotencyKey = key, kind = JobKind.SCENE_CLIP.wire, projectId = project.id, projectTitle = project.title,
                sceneId = scene.id,
                prompt = PromptComposer.scenePrompt(scene, project.styleId, characters, caps.maxPromptChars, useTags = refs.isNotEmpty()),
                durationSec = caps.clampDuration(scene.durationSec), aspectRatio = project.aspectRatio.id,
                seed = if (caps.supportsSeed) seed else null, useKeyframe = refs.isNotEmpty(), styleId = project.styleId,
                likenessConsent = refs.all { it.likenessConsent },
            ),
            references = refs.map { LocalReference(it.referenceImageUri!!, it.referenceTag, it.likenessConsent, it.likenessConsent) },
        )
    }

    private fun photoRequest(project: Project, caps: ProviderCapabilities, key: String, containsPerson: Boolean): LocalJobRequest {
        val scene = project.scenes.firstOrNull()
        return LocalJobRequest(
            wire = JobRequestDto(
                idempotencyKey = key, kind = JobKind.PHOTO_CLIP.wire, projectId = project.id, projectTitle = project.title,
                sceneId = scene?.id, prompt = PromptComposer.photoPrompt(project.photoMotionPrompt, project.photoPresetId, caps.maxPromptChars),
                durationSec = caps.clampDuration(scene?.durationSec ?: 5), aspectRatio = project.aspectRatio.id,
                likenessConsent = project.likenessConsent, styleId = project.photoPresetId,
            ),
            imageLocalPath = project.photoUri, imageContainsPerson = containsPerson,
        )
    }

    fun assemblySpec(project: Project): AssemblySpecDto {
        val scenes = project.approvedScenes
        val cues = project.captionCues ?: CaptionBuilder.fromScenes(scenes)
        return AssemblySpecDto(
            clips = scenes.map { AssemblyClipDto(it.clipJobId!!, it.id, it.durationSec) },
            captions = if (project.captions.enabled) cues.map { CaptionCueDto(it.startMs, it.endMs, it.text) } else emptyList(),
            captionPosition = project.captions.position.name.lowercase(),
            narration = if (project.audio.narrationEnabled) scenes.filter { it.narration.isNotBlank() }.map { NarrationLineDto(it.id, it.narration) } else emptyList(),
            voiceId = project.audio.voiceId.takeIf { project.audio.narrationEnabled },
            musicTrackId = project.audio.musicTrackId,
            musicVolume = project.audio.musicVolume, narrationVolume = project.audio.narrationVolume, duckMusic = project.audio.duckMusic,
        )
    }

    // ---- Estimates ---------------------------------------------------------------------------

    suspend fun estimateScenes(project: Project, sceneIds: List<String>): EstimateDto {
        val caps = capabilities(project)
        val characters = projects.allCharacters()
        val reqs = sceneIds.map { sceneRequest(project, it, characters, caps, "estimate").wire }
        return backends.forProject(project).estimate(reqs)
    }

    suspend fun estimatePhoto(project: Project): EstimateDto {
        val caps = capabilities(project)
        return backends.forProject(project).estimate(listOf(photoRequest(project, caps, "estimate", false).wire))
    }

    suspend fun estimateAssembly(project: Project): EstimateDto {
        val wire = JobRequestDto("estimate", JobKind.ASSEMBLE.wire, project.id, aspectRatio = project.aspectRatio.id, assembly = assemblySpec(project))
        return backends.forProject(project).estimate(listOf(wire))
    }

    // ---- Intents -----------------------------------------------------------------------------

    /** Returns the existing active job for the scene, or records and schedules a new one. */
    suspend fun generateScene(projectId: String, sceneId: String): JobEntity = intentLock.withLock {
        val project = projects.getProject(projectId) ?: throw BackendException("missing", "Project not found", false)
        val previous = db.jobs().forScene(projectId, sceneId)
        previous.firstOrNull { it.isActive && it.kind == JobKind.SCENE_CLIP.wire }?.let { return@withLock it }
        val caps = capabilities(project)
        val key = IdempotencyKeys.forScene(projectId, sceneId, previous.size + 1)
        val request = sceneRequest(project, sceneId, projects.allCharacters(), caps, key)
        val job = record(project, key, JobKind.SCENE_CLIP, request, sceneId = sceneId)
        // An approved scene that is regenerated becomes unapproved; its old clip stays until the new one lands.
        projects.updateScene(projectId, sceneId) { it.copy(status = SceneStatus.GENERATING) }
        job
    }

    suspend fun generatePhoto(projectId: String, containsPerson: Boolean): JobEntity = intentLock.withLock {
        val project = projects.getProject(projectId) ?: throw BackendException("missing", "Project not found", false)
        if (project.photoUri == null) throw BackendException("no_photo", "Choose a photo first.", false)
        if (containsPerson && !project.likenessConsent) throw BackendException("likeness_consent_required", "Confirm you have permission to animate this person.", false)
        val previous = db.jobs().forKind(projectId, JobKind.PHOTO_CLIP.wire)
        previous.firstOrNull { it.isActive }?.let { return@withLock it }
        val key = IdempotencyKeys.forPhoto(projectId, previous.size + 1)
        val job = record(project, key, JobKind.PHOTO_CLIP, photoRequest(project, capabilities(project), key, containsPerson), sceneId = project.scenes.firstOrNull()?.id)
        project.scenes.firstOrNull()?.let { s -> projects.updateScene(projectId, s.id) { it.copy(status = SceneStatus.GENERATING) } }
        job
    }

    suspend fun assemble(projectId: String): JobEntity = intentLock.withLock {
        val project = projects.getProject(projectId) ?: throw BackendException("missing", "Project not found", false)
        val approved = project.approvedScenes
        if (approved.isEmpty() || approved.any { it.clipJobId == null }) {
            throw BackendException("nothing_approved", "Approve at least one generated scene first.", false)
        }
        val previous = db.jobs().forKind(projectId, JobKind.ASSEMBLE.wire)
        previous.firstOrNull { it.isActive }?.let { return@withLock it }
        val key = IdempotencyKeys.forAssembly(projectId, previous.size + 1)
        val wire = JobRequestDto(key, JobKind.ASSEMBLE.wire, project.id, project.title, aspectRatio = project.aspectRatio.id, assembly = assemblySpec(project))
        record(project, key, JobKind.ASSEMBLE, LocalJobRequest(wire))
    }

    suspend fun generateAvatar(character: Character, selfiePath: String, styleId: String, isDemo: Boolean): JobEntity = intentLock.withLock {
        if (!character.likenessConsent) throw BackendException("likeness_consent_required", "Confirm this selfie is you or that you have permission.", false)
        val previous = db.jobs().forCharacter(character.id)
        previous.firstOrNull { it.isActive }?.let { return@withLock it }
        val key = IdempotencyKeys.forAvatar(character.id, previous.size + 1)
        val style = com.clipora.core.model.StylePresets.byId(styleId)
        val wire = JobRequestDto(
            idempotencyKey = key, kind = JobKind.AVATAR.wire, projectId = "avatar-${character.id}", projectTitle = "Avatar: ${character.name}",
            prompt = "@selfie as a reusable character: ${character.description}. ${style.promptFragment}. Full face, friendly expression, plain background.",
            aspectRatio = "1:1", likenessConsent = true, styleId = styleId,
        )
        val request = LocalJobRequest(wire, references = listOf(LocalReference(selfiePath, "selfie", true, true)))
        val now = clock()
        val entity = newEntity(key, "avatar-${character.id}", JobKind.AVATAR, request, isDemo, now, characterId = character.id)
        db.jobs().insertIfAbsent(entity)
        scheduler.enqueueSubmit(key, isDemo)
        db.jobs().get(key)!!
    }

    private suspend fun record(project: Project, key: String, kind: JobKind, request: LocalJobRequest, sceneId: String? = null): JobEntity {
        val entity = newEntity(key, project.id, kind, request, project.isDemo, clock(), sceneId = sceneId)
        db.jobs().insertIfAbsent(entity) // IGNORE on conflict: the first intent wins
        scheduler.enqueueSubmit(key, project.isDemo)
        return db.jobs().get(key)!!
    }

    private fun newEntity(key: String, projectId: String, kind: JobKind, request: LocalJobRequest, isDemo: Boolean, now: Long, sceneId: String? = null, characterId: String? = null) =
        JobEntity(
            idempotencyKey = key, remoteId = null, projectId = projectId, sceneId = sceneId, characterId = characterId, kind = kind.wire,
            status = JobEntity.STATUS_SUBMITTING, progress = null, errorCode = null, errorMessage = null, retryable = false,
            outputUrl = null, localPath = null, outputWidth = null, outputHeight = null, outputDurationSec = null,
            isDemo = isDemo, isSample = isDemo, createdAt = now, updatedAt = now, requestJson = json.encodeToString(request),
        )

    /** Cancels on the server when supported; the draft and other scenes are untouched. */
    suspend fun cancel(key: String) {
        val job = db.jobs().get(key) ?: return
        scheduler.cancelSubmit(key)
        val remote = job.remoteId
        val snapshot = if (remote != null) runCatching { backends.forJob(job).cancelJob(remote) }.getOrNull() else null
        val status = snapshot?.status?.wire ?: JobStatus.CANCELLED.wire
        db.jobs().upsert(job.copy(status = status, updatedAt = clock()))
        if (status == JobStatus.CANCELLED.wire) revertScene(job)
    }

    /**
     * Retry after a failure. If the server never accepted the request we resubmit the same key;
     * if the server job itself failed, a new attempt (new key) is recorded.
     */
    suspend fun retry(key: String): JobEntity? {
        val job = db.jobs().get(key) ?: return null
        if (job.remoteId == null) {
            db.jobs().upsert(job.copy(status = JobEntity.STATUS_SUBMITTING, errorCode = null, errorMessage = null, updatedAt = clock()))
            scheduler.enqueueSubmit(key, job.isDemo)
            return db.jobs().get(key)
        }
        return when (JobKind.fromWire(job.kind)) {
            JobKind.SCENE_CLIP -> generateScene(job.projectId, job.sceneId!!)
            JobKind.PHOTO_CLIP -> {
                val req = json.decodeFromString(LocalJobRequest.serializer(), job.requestJson)
                generatePhoto(job.projectId, req.imageContainsPerson)
            }
            JobKind.ASSEMBLE -> assemble(job.projectId)
            JobKind.AVATAR -> null
        }
    }

    suspend fun revertScene(job: JobEntity) {
        val sceneId = job.sceneId ?: return
        val newest = db.jobs().forScene(job.projectId, sceneId).firstOrNull()
        if (newest != null && newest.idempotencyKey != job.idempotencyKey) return // a newer attempt owns the scene
        projects.updateScene(job.projectId, sceneId) { s ->
            s.copy(status = when {
                s.status != SceneStatus.GENERATING -> s.status
                s.clipUri != null -> SceneStatus.READY
                job.status == JobStatus.FAILED.wire -> SceneStatus.FAILED
                else -> SceneStatus.DRAFT
            })
        }
    }
}
