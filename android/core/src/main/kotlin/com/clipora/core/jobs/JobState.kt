package com.clipora.core.jobs

/** Mirrors backend `JobStatus`. */
enum class JobStatus(val wire: String, val label: String) {
    QUEUED("queued", "Queued"),
    GENERATING("generating", "Generating"),
    ASSEMBLING("assembling", "Assembling"),
    COMPLETE("complete", "Complete"),
    FAILED("failed", "Failed"),
    CANCELLED("cancelled", "Cancelled");

    val isTerminal: Boolean get() = this == COMPLETE || this == FAILED || this == CANCELLED

    companion object {
        fun fromWire(s: String?): JobStatus = entries.firstOrNull { it.wire == s } ?: QUEUED
    }
}

enum class JobKind(val wire: String) {
    SCENE_CLIP("scene_clip"), PHOTO_CLIP("photo_clip"), ASSEMBLE("assemble"), AVATAR("avatar");

    companion object {
        fun fromWire(s: String?) = entries.firstOrNull { it.wire == s } ?: SCENE_CLIP
    }
}

data class JobSnapshot(
    val id: String,
    val kind: JobKind,
    val status: JobStatus,
    /** 0..1 only when the backend has reliable progress; null otherwise. */
    val progress: Double?,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val retryable: Boolean = false,
    val outputUrl: String? = null,
    val outputWidth: Int? = null,
    val outputHeight: Int? = null,
    val outputDurationSec: Double? = null,
    val isSample: Boolean = false,
) {
    /** Text for the status chip. Shows a percentage only when progress is real. */
    fun statusText(): String = when {
        status == JobStatus.GENERATING && progress != null -> "Generating ${(progress.coerceIn(0.0, 1.0) * 100).toInt()}%"
        status == JobStatus.FAILED && errorMessage != null -> "Failed: $errorMessage"
        else -> status.label
    }
}

/**
 * Builds stable idempotency keys. A key is created once per user "Generate" intent and stored in
 * the local draft before the network call, so double taps and network retries reuse it and the
 * server returns the existing job instead of creating another paid generation.
 */
object IdempotencyKeys {
    fun forScene(projectId: String, sceneId: String, attempt: Int) = "scene:$projectId:$sceneId:$attempt"
    fun forPhoto(projectId: String, attempt: Int) = "photo:$projectId:$attempt"
    fun forAssembly(projectId: String, attempt: Int) = "assemble:$projectId:$attempt"
    fun forAvatar(characterId: String, attempt: Int) = "avatar:$characterId:$attempt"
}
