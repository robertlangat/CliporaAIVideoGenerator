package com.clipora.app.data.remote

import com.clipora.core.jobs.JobKind
import com.clipora.core.jobs.JobSnapshot
import com.clipora.core.jobs.JobStatus
import com.clipora.core.model.AspectRatio
import com.clipora.core.model.ProviderCapabilities
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Wire format of the Clipora backend (see backend/clipora/schemas.py). snake_case on the wire. */

@Serializable
data class DeviceAuthRequest(@SerialName("device_id") val deviceId: String)

@Serializable
data class DeviceAuthResponse(@SerialName("user_id") val userId: String, val token: String)

@Serializable
data class CapabilitiesDto(
    val provider: String,
    val model: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("text_to_video_ratios") val textToVideoRatios: List<String>,
    @SerialName("image_to_video_ratios") val imageToVideoRatios: List<String>,
    @SerialName("min_duration_sec") val minDurationSec: Int,
    @SerialName("max_duration_sec") val maxDurationSec: Int,
    @SerialName("supports_seed") val supportsSeed: Boolean,
    @SerialName("supports_image_first_frame") val supportsImageFirstFrame: Boolean,
    @SerialName("supports_character_reference_images") val supportsCharacterReferenceImages: Boolean,
    @SerialName("supports_cancel") val supportsCancel: Boolean,
    @SerialName("reports_progress") val reportsProgress: Boolean,
    @SerialName("supports_video_to_video") val supportsVideoToVideo: Boolean,
    @SerialName("supports_narration") val supportsNarration: Boolean,
    @SerialName("credits_per_second") val creditsPerSecond: Int,
    @SerialName("keyframe_credits") val keyframeCredits: Int,
    @SerialName("narration_credits_per_1000_chars") val narrationCreditsPer1000Chars: Double,
    @SerialName("usd_per_credit") val usdPerCredit: Double,
    @SerialName("max_prompt_chars") val maxPromptChars: Int,
    val resolutions: Map<String, List<Int>>,
    @SerialName("is_demo") val isDemo: Boolean,
) {
    fun toDomain() = ProviderCapabilities(
        providerId = provider, modelId = model, displayName = displayName,
        textToVideoRatios = textToVideoRatios.mapNotNull { r -> AspectRatio.entries.firstOrNull { it.id == r } },
        imageToVideoRatios = imageToVideoRatios.mapNotNull { r -> AspectRatio.entries.firstOrNull { it.id == r } },
        minDurationSec = minDurationSec, maxDurationSec = maxDurationSec,
        supportsSeed = supportsSeed, supportsImageFirstFrame = supportsImageFirstFrame,
        supportsCharacterReferenceImages = supportsCharacterReferenceImages, supportsCancel = supportsCancel,
        reportsProgress = reportsProgress, supportsVideoToVideo = supportsVideoToVideo, supportsNarration = supportsNarration,
        creditsPerSecond = creditsPerSecond, keyframeCredits = keyframeCredits,
        narrationCreditsPer1000Chars = narrationCreditsPer1000Chars, usdPerCredit = usdPerCredit,
        maxPromptChars = maxPromptChars,
        resolutions = resolutions.mapNotNull { (k, v) ->
            val ratio = AspectRatio.entries.firstOrNull { it.id == k } ?: return@mapNotNull null
            if (v.size == 2) ratio to (v[0] to v[1]) else null
        }.toMap(),
        isDemo = isDemo,
    )
}

@Serializable
data class UploadResponse(
    val id: String,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("size_bytes") val sizeBytes: Long = 0,
)

@Serializable
data class ReferenceImageDto(@SerialName("upload_id") val uploadId: String, val tag: String)

@Serializable
data class CaptionCueDto(@SerialName("start_ms") val startMs: Long, @SerialName("end_ms") val endMs: Long, val text: String)

@Serializable
data class AssemblyClipDto(@SerialName("job_id") val jobId: String, @SerialName("scene_id") val sceneId: String, @SerialName("duration_sec") val durationSec: Int)

@Serializable
data class NarrationLineDto(@SerialName("scene_id") val sceneId: String, val text: String)

@Serializable
data class AssemblySpecDto(
    val clips: List<AssemblyClipDto>,
    val captions: List<CaptionCueDto> = emptyList(),
    @SerialName("caption_position") val captionPosition: String = "bottom",
    val narration: List<NarrationLineDto> = emptyList(),
    @SerialName("voice_id") val voiceId: String? = null,
    @SerialName("music_track_id") val musicTrackId: String? = null,
    @SerialName("music_volume") val musicVolume: Float = 0.25f,
    @SerialName("narration_volume") val narrationVolume: Float = 1f,
    @SerialName("duck_music") val duckMusic: Boolean = true,
)

@Serializable
data class JobRequestDto(
    @SerialName("idempotency_key") val idempotencyKey: String,
    val kind: String,
    @SerialName("project_id") val projectId: String,
    @SerialName("project_title") val projectTitle: String = "",
    @SerialName("scene_id") val sceneId: String? = null,
    val prompt: String = "",
    @SerialName("duration_sec") val durationSec: Int = 5,
    @SerialName("aspect_ratio") val aspectRatio: String = "9:16",
    val seed: Long? = null,
    @SerialName("image_upload_id") val imageUploadId: String? = null,
    @SerialName("reference_images") val referenceImages: List<ReferenceImageDto> = emptyList(),
    @SerialName("use_keyframe") val useKeyframe: Boolean = false,
    @SerialName("likeness_consent") val likenessConsent: Boolean = false,
    @SerialName("style_id") val styleId: String? = null,
    val assembly: AssemblySpecDto? = null,
)

@Serializable
data class JobDto(
    val id: String,
    val kind: String,
    val status: String,
    val progress: Double? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
    val retryable: Boolean = false,
    @SerialName("output_url") val outputUrl: String? = null,
    @SerialName("output_width") val outputWidth: Int? = null,
    @SerialName("output_height") val outputHeight: Int? = null,
    @SerialName("output_duration_sec") val outputDurationSec: Double? = null,
    @SerialName("is_sample") val isSample: Boolean = false,
    @SerialName("credits_estimated") val creditsEstimated: Int = 0,
) {
    fun toSnapshot() = JobSnapshot(
        id = id, kind = JobKind.fromWire(kind), status = JobStatus.fromWire(status), progress = progress,
        errorCode = errorCode, errorMessage = errorMessage, retryable = retryable, outputUrl = outputUrl,
        outputWidth = outputWidth, outputHeight = outputHeight, outputDurationSec = outputDurationSec, isSample = isSample,
    )
}

@Serializable
data class EstimateRequest(val jobs: List<JobRequestDto>)

@Serializable
data class EstimateDto(
    val credits: Int,
    @SerialName("usd") val usd: Double,
    @SerialName("duration_sec") val durationSec: Int,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("credits_remaining") val creditsRemaining: Int,
    @SerialName("allowed") val allowed: Boolean,
    val reason: String? = null,
)

@Serializable
data class UsageDto(
    @SerialName("credits_limit") val creditsLimit: Int,
    @SerialName("credits_used") val creditsUsed: Int,
    @SerialName("credits_reserved") val creditsReserved: Int,
    @SerialName("period_end") val periodEnd: String,
    @SerialName("retention_days_uploads") val retentionDaysUploads: Int,
    @SerialName("retention_days_outputs") val retentionDaysOutputs: Int,
)

@Serializable
data class ReportRequest(
    @SerialName("job_id") val jobId: String?,
    @SerialName("project_id") val projectId: String?,
    val reason: String,
    val details: String = "",
)

@Serializable
data class ErrorDto(val code: String = "error", val message: String = "Something went wrong", val retryable: Boolean = false)
