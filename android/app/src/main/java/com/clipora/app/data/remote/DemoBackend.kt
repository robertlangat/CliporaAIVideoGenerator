package com.clipora.app.data.remote

import com.clipora.app.R
import com.clipora.core.jobs.JobKind
import com.clipora.core.jobs.JobSnapshot
import com.clipora.core.jobs.JobStatus
import com.clipora.core.model.AspectRatio
import com.clipora.core.model.ProviderCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * On-device demo. Nothing is generated and nothing is charged: every output is a bundled sample clip
 * stamped "SAMPLE OUTPUT". Job state is a pure function of the time encoded in the job id, so jobs
 * keep "running" across app restarts exactly like real backend jobs.
 *
 * Put `#fail` anywhere in a prompt to simulate a provider failure and exercise the recovery flow.
 */
class DemoBackend(
    private val openRaw: (Int) -> java.io.InputStream,
    private val clock: () -> Long = System::currentTimeMillis,
) : GenerationBackend {
    override val id = "demo"
    override val isDemo = true

    override suspend fun capabilities() = ProviderCapabilities.DEMO

    override suspend fun uploadImage(file: File, mimeType: String, containsRealPerson: Boolean, likenessConsent: Boolean): UploadResponse {
        if (containsRealPerson && !likenessConsent) {
            throw BackendException("likeness_consent_required", "Confirm you have permission to animate this person.", retryable = false)
        }
        return UploadResponse(id = "demo-upload-" + UUID.randomUUID(), sizeBytes = file.length())
    }

    override suspend fun estimate(requests: List<JobRequestDto>): EstimateDto {
        val caps = ProviderCapabilities.DEMO
        val secs = requests.sumOf { request -> if (request.kind == JobKind.ASSEMBLE.wire) request.assembly?.clips?.sumOf { it.durationSec } ?: 0 else caps.clampDuration(request.durationSec) }
        val ratio = AspectRatio.fromId(requests.firstOrNull()?.aspectRatio)
        val res = caps.resolutions[ratio]
        return EstimateDto(credits = 0, usd = 0.0, durationSec = secs, width = res?.first, height = res?.second, creditsRemaining = 9999, allowed = true, reason = "Demo mode: sample clips, no credits used")
    }

    override suspend fun createJob(request: JobRequestDto): JobSnapshot {
        val fail = request.prompt.contains("#fail", ignoreCase = true)
        val ratio = AspectRatio.fromId(request.aspectRatio)
        val duration = if (request.kind == JobKind.ASSEMBLE.wire) request.assembly?.clips?.sumOf { it.durationSec } ?: 4 else request.durationSec
        val jobId = listOf("demo", request.kind, ratio.name, clock().toString(), if (fail) "F" else "S", duration.toString(), UUID.randomUUID().toString().take(8)).joinToString("~")
        return getJob(jobId)
    }

    override suspend fun getJob(remoteId: String): JobSnapshot {
        val p = remoteId.split("~")
        require(p.size >= 7 && p[0] == "demo") { "Not a demo job id" }
        val kind = JobKind.fromWire(p[1])
        val ratio = AspectRatio.valueOf(p[2])
        val created = p[3].toLong()
        val fail = p[4] == "F"
        val elapsed = clock() - created
        val (w, h) = ProviderCapabilities.DEMO.resolutions.getValue(ratio)
        val queuedMs = 1_500L
        val runMs = if (kind == JobKind.ASSEMBLE) 4_000L else 7_000L
        return when {
            elapsed < queuedMs -> JobSnapshot(remoteId, kind, JobStatus.QUEUED, null, isSample = true)
            elapsed < queuedMs + runMs -> {
                val status = if (kind == JobKind.ASSEMBLE) JobStatus.ASSEMBLING else JobStatus.GENERATING
                val progress = if (kind == JobKind.ASSEMBLE) null else (elapsed - queuedMs).toDouble() / runMs
                JobSnapshot(remoteId, kind, status, progress, isSample = true)
            }
            fail -> JobSnapshot(remoteId, kind, JobStatus.FAILED, null, errorCode = "demo_simulated_failure",
                errorMessage = "Simulated failure (#fail in prompt). Your draft is safe — edit and retry.", retryable = true, isSample = true)
            else -> JobSnapshot(remoteId, kind, JobStatus.COMPLETE, 1.0, outputUrl = "demo://$remoteId",
                outputWidth = w, outputHeight = h, outputDurationSec = 4.0, isSample = true)
        }
    }

    override suspend fun cancelJob(remoteId: String): JobSnapshot =
        getJob(remoteId).let { if (it.status.isTerminal) it else it.copy(status = JobStatus.CANCELLED, progress = null) }

    override suspend fun download(job: JobSnapshot, destination: File) = withContext(Dispatchers.IO) {
        val ratio = AspectRatio.valueOf(job.id.split("~")[2])
        val res = if (job.kind == JobKind.AVATAR) R.raw.sample_avatar else when (ratio) {
            AspectRatio.PORTRAIT_9_16 -> R.raw.sample_portrait
            AspectRatio.LANDSCAPE_16_9 -> R.raw.sample_landscape
            AspectRatio.SQUARE_1_1 -> R.raw.sample_square
        }
        openRaw(res).use { input -> destination.outputStream().use { input.copyTo(it) } }
        Unit
    }

    override suspend fun usage(): UsageDto? = null
    override suspend fun deleteProject(projectId: String) = Unit
    override suspend fun report(request: ReportRequest) = Unit
}
