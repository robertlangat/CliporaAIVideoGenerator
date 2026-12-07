package com.clipora.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.clipora.app.AppContainer
import com.clipora.app.CliporaApp
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.remote.BackendException
import com.clipora.core.jobs.JobKind
import com.clipora.core.jobs.JobSnapshot
import com.clipora.core.jobs.JobStatus
import com.clipora.core.model.SceneStatus
import kotlinx.coroutines.delay
import java.io.File

/**
 * Follows every active job until it finishes, downloads outputs into app storage and applies them
 * to the draft. Runs in the background, so the user can keep using the app (or close it); on the
 * next launch CliporaApp re-arms it for any job still in flight.
 */
class JobSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as CliporaApp).container
        val deadline = System.currentTimeMillis() + 8 * 60_000L
        while (true) {
            val active = c.db.jobs().active().filter { it.remoteId != null }
            if (active.isEmpty()) return Result.success()
            for (job in active) syncOne(c, job)
            if (System.currentTimeMillis() > deadline) {
                c.scheduler.ensureSync(delaySeconds = 5) // hand over to a fresh worker (10 min execution limit)
                return Result.success()
            }
            delay(POLL_MS)
        }
    }

    private suspend fun syncOne(c: AppContainer, job: JobEntity) {
        val backend = c.backends.forJob(job)
        val snapshot: JobSnapshot = try {
            backend.getJob(job.remoteId!!)
        } catch (e: BackendException) {
            if (!e.retryable && e.httpStatus == 404) {
                val gone = job.copy(status = JobStatus.FAILED.wire, errorCode = "not_found", errorMessage = "This job no longer exists on the server.", updatedAt = now())
                c.db.jobs().upsert(gone); c.coordinator.revertScene(gone)
            }
            return
        }
        var updated = job.copy(
            status = snapshot.status.wire, progress = snapshot.progress, errorCode = snapshot.errorCode,
            errorMessage = snapshot.errorMessage, retryable = snapshot.retryable, outputUrl = snapshot.outputUrl,
            outputWidth = snapshot.outputWidth, outputHeight = snapshot.outputHeight,
            outputDurationSec = snapshot.outputDurationSec, isSample = snapshot.isSample || job.isDemo, updatedAt = now(),
        )
        c.db.jobs().upsert(updated)
        when (snapshot.status) {
            JobStatus.COMPLETE -> if (updated.localPath == null) {
                val dest = destinationFor(c, updated)
                try {
                    backend.download(snapshot, dest)
                } catch (e: BackendException) {
                    c.db.jobs().upsert(updated.copy(errorMessage = "Downloading… ${e.message}"))
                    return // stays active (complete without localPath) and is retried next loop
                }
                updated = updated.copy(localPath = dest.absolutePath, errorMessage = null)
                c.db.jobs().upsert(updated)
                apply(c, updated)
                c.notifier.jobFinished(updated, success = true)
            }
            JobStatus.FAILED, JobStatus.CANCELLED -> {
                c.coordinator.revertScene(updated)
                if (snapshot.status == JobStatus.FAILED) c.notifier.jobFinished(updated, success = false)
            }
            else -> Unit
        }
    }

    private fun destinationFor(c: AppContainer, job: JobEntity): File {
        val ext = if (JobKind.fromWire(job.kind) == JobKind.AVATAR) "png" else "mp4"
        val dir = File(c.projects.projectDir(job.projectId), if (job.kind == JobKind.ASSEMBLE.wire) "exports" else "clips").apply { mkdirs() }
        return File(dir, "${job.kind}_${job.idempotencyKey.hashCode().toUInt()}.$ext")
    }

    /** Only the newest job for a scene/project may change the draft; older stragglers are ignored. */
    private suspend fun apply(c: AppContainer, job: JobEntity) {
        val path = job.localPath ?: return
        when (JobKind.fromWire(job.kind)) {
            JobKind.SCENE_CLIP, JobKind.PHOTO_CLIP -> {
                val sceneId = job.sceneId ?: return
                val newest = c.db.jobs().forScene(job.projectId, sceneId).firstOrNull()
                if (newest?.idempotencyKey != job.idempotencyKey) return
                c.projects.updateScene(job.projectId, sceneId) {
                    it.copy(status = SceneStatus.READY, clipUri = path, clipJobId = job.remoteId)
                }
            }
            JobKind.ASSEMBLE -> {
                val newest = c.db.jobs().forKind(job.projectId, JobKind.ASSEMBLE.wire).firstOrNull()
                if (newest?.idempotencyKey != job.idempotencyKey) return
                c.projects.update(job.projectId) { it.copy(finalVideoUri = path, finalJobId = job.remoteId) }
            }
            JobKind.AVATAR -> {
                val characterId = job.characterId ?: return
                val character = c.projects.getCharacter(characterId) ?: return
                c.projects.saveCharacter(character.copy(referenceImageUri = path, referenceUploadId = null))
            }
        }
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        const val POLL_MS = 3_000L
    }
}
