package com.clipora.app.data.remote

import com.clipora.core.jobs.JobSnapshot
import com.clipora.core.model.ProviderCapabilities
import java.io.File

/** Errors the UI can explain. [retryable] = safe to retry the same request (same idempotency key). */
class BackendException(
    val code: String,
    override val message: String,
    val retryable: Boolean,
    val httpStatus: Int? = null,
) : Exception(message)

/**
 * Everything the app needs from a generation service. Two implementations:
 *  - [ApiBackend]: the Clipora FastAPI backend (real provider behind it, or its server-side demo provider).
 *  - [DemoBackend]: fully on-device simulation with bundled sample clips, no network needed.
 */
interface GenerationBackend {
    val id: String
    val isDemo: Boolean

    suspend fun capabilities(): ProviderCapabilities
    suspend fun uploadImage(file: File, mimeType: String, containsRealPerson: Boolean, likenessConsent: Boolean): UploadResponse
    suspend fun estimate(requests: List<JobRequestDto>): EstimateDto
    suspend fun createJob(request: JobRequestDto): JobSnapshot
    suspend fun getJob(remoteId: String): JobSnapshot
    suspend fun cancelJob(remoteId: String): JobSnapshot
    suspend fun download(job: JobSnapshot, destination: File)
    suspend fun usage(): UsageDto?
    suspend fun deleteProject(projectId: String)
    suspend fun report(request: ReportRequest)
}
