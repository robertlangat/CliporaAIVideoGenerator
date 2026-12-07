package com.clipora.app.work

import android.content.Context
import android.webkit.MimeTypeMap
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.clipora.app.CliporaApp
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.local.UploadEntity
import com.clipora.app.data.remote.BackendException
import com.clipora.app.data.remote.GenerationBackend
import com.clipora.app.data.remote.ReferenceImageDto
import com.clipora.app.data.repo.LocalJobRequest
import java.io.File

/**
 * Uploads any local images (once per file, cached) and creates the server job with the frozen
 * request and its idempotency key. Safe to run any number of times for the same key.
 */
class SubmitJobWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as CliporaApp).container
        val key = inputData.getString(KEY) ?: return Result.failure()
        val job = c.db.jobs().get(key) ?: return Result.success()
        if (job.remoteId != null || job.status != JobEntity.STATUS_SUBMITTING) {
            c.scheduler.ensureSync(); return Result.success()
        }
        val backend = c.backends.forJob(job)
        val request = c.json.decodeFromString(LocalJobRequest.serializer(), job.requestJson)
        return try {
            var wire = request.wire
            request.imageLocalPath?.let { path ->
                wire = wire.copy(imageUploadId = uploadOnce(c, backend, path, request.imageContainsPerson, wire.likenessConsent))
            }
            if (request.references.isNotEmpty()) {
                wire = wire.copy(referenceImages = request.references.map {
                    ReferenceImageDto(uploadOnce(c, backend, it.localPath, it.containsPerson, it.consent), it.tag)
                })
            }
            val snapshot = backend.createJob(wire)
            c.db.jobs().upsert(job.copy(remoteId = snapshot.id, status = snapshot.status.wire, progress = snapshot.progress,
                errorCode = null, errorMessage = null, updatedAt = System.currentTimeMillis()))
            c.scheduler.ensureSync()
            Result.success()
        } catch (e: BackendException) {
            if (e.retryable && runAttemptCount < MAX_ATTEMPTS) {
                c.db.jobs().upsert(job.copy(errorCode = e.code, errorMessage = "Waiting to retry: ${e.message}", retryable = true, updatedAt = System.currentTimeMillis()))
                Result.retry()
            } else {
                val failed = job.copy(status = "failed", errorCode = e.code, errorMessage = e.message, retryable = e.retryable, updatedAt = System.currentTimeMillis())
                c.db.jobs().upsert(failed)
                c.coordinator.revertScene(failed)
                c.notifier.jobFinished(failed, success = false)
                Result.failure()
            }
        }
    }

    private suspend fun uploadOnce(c: com.clipora.app.AppContainer, backend: GenerationBackend, path: String, containsPerson: Boolean, consent: Boolean): String {
        val local = path.removePrefix("file://")
        c.db.uploads().get(local, backend.id)?.let { return it.uploadId }
        val file = File(local)
        if (!file.exists()) throw BackendException("missing_file", "The original image is no longer on this device. Pick it again.", retryable = false)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "image/jpeg"
        val uploaded = backend.uploadImage(file, mime, containsPerson, consent)
        c.db.uploads().upsert(UploadEntity(local, uploaded.id, backend.id, System.currentTimeMillis()))
        return uploaded.id
    }

    companion object {
        const val KEY = "idempotency_key"
        const val MAX_ATTEMPTS = 8
    }
}
