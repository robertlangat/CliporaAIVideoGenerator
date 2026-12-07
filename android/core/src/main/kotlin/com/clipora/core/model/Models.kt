package com.clipora.core.model

import com.clipora.core.captions.CaptionCue
import kotlinx.serialization.Serializable

/**
 * Pure domain model shared by the Android app (UI, Room mapping, network mapping).
 * Nothing in this module depends on Android so it can be unit-tested on the JVM.
 */

enum class AspectRatio(val id: String, val label: String, val widthUnits: Int, val heightUnits: Int) {
    PORTRAIT_9_16("9:16", "9:16 Vertical", 9, 16),
    LANDSCAPE_16_9("16:9", "16:9 Landscape", 16, 9),
    SQUARE_1_1("1:1", "1:1 Square", 1, 1);

    companion object {
        val DEFAULT = PORTRAIT_9_16
        fun fromId(id: String?): AspectRatio = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class CreationMode(val id: String, val title: String) {
    TEXT_TO_VIDEO("text", "Text to Video"),
    PHOTO_TO_VIDEO("photo", "Photo to Video"),
    FACELESS_STORY("faceless", "Faceless Story"),
    EXPLAINER("explainer", "Animated Explainer");

    /** Modes that produce a multi-scene storyboard. */
    val usesStoryboard: Boolean get() = this != PHOTO_TO_VIDEO

    companion object {
        fun fromId(id: String?): CreationMode = entries.firstOrNull { it.id == id } ?: TEXT_TO_VIDEO
    }
}

enum class CameraMove(val id: String, val label: String, val promptHint: String) {
    STATIC("static", "Static", "locked-off static camera"),
    SLOW_PUSH_IN("push_in", "Slow push-in", "slow dolly push-in"),
    PULL_OUT("pull_out", "Pull out", "slow pull-out revealing the scene"),
    PAN_LEFT("pan_left", "Pan left", "smooth pan to the left"),
    PAN_RIGHT("pan_right", "Pan right", "smooth pan to the right"),
    TILT_UP("tilt_up", "Tilt up", "gentle tilt up"),
    ORBIT("orbit", "Orbit", "slow orbit around the subject"),
    HANDHELD("handheld", "Handheld", "subtle handheld movement"),
    CLOSE_UP("close_up", "Close-up", "close-up framing on the subject");

    companion object {
        fun fromId(id: String?): CameraMove = entries.firstOrNull { it.id == id } ?: STATIC
    }
}

enum class SceneStatus {
    /** Editable, never generated. */
    DRAFT,
    /** A generation request is pending or running. */
    GENERATING,
    /** A clip exists and is waiting for the user's approval. */
    READY,
    /** User approved this clip; it is locked against accidental regeneration. */
    APPROVED,
    FAILED;
}

@Serializable
data class Scene(
    val id: String,
    val order: Int,
    val description: String,
    val background: String = "",
    val characterIds: List<String> = emptyList(),
    val camera: CameraMove = CameraMove.STATIC,
    val narration: String = "",
    val durationSec: Int = 5,
    val seed: Long? = null,
    val status: SceneStatus = SceneStatus.DRAFT,
    /** Local file path or remote job id of the current clip. */
    val clipUri: String? = null,
    val clipJobId: String? = null,
    /** When true and a character has a reference image, generate a consistent keyframe first. */
    val useCharacterKeyframe: Boolean = false,
)

@Serializable
data class Character(
    val id: String,
    val name: String,
    val description: String,
    val outfit: String = "",
    val styleId: String = StylePresets.CARTOON_2D.id,
    /** Local content URI / file path of a reference image (e.g. a cartoon avatar). */
    val referenceImageUri: String? = null,
    /** Server upload id once the reference has been uploaded. */
    val referenceUploadId: String? = null,
    val seed: Long? = null,
    /** True when the reference depicts a real person and the user confirmed permission. */
    val likenessConsent: Boolean = false,
) {
    /** Tag usable in provider reference prompts: 3-16 chars, starts with a letter, [A-Za-z0-9_]. */
    val referenceTag: String
        get() {
            fun ascii(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
            val cleaned = name.filter { ascii(it) || it in '0'..'9' || it == '_' }.ifEmpty { "char" }
            val withLetter = if (ascii(cleaned.first())) cleaned else "c$cleaned"
            return withLetter.padEnd(3, 'x').take(16)
        }
}

enum class CaptionPosition { TOP, MIDDLE, BOTTOM }

@Serializable
data class CaptionSettings(
    val enabled: Boolean = true,
    val position: CaptionPosition = CaptionPosition.BOTTOM,
    val fontScale: Float = 1.0f,
    val highlightColorArgb: Long = 0xFFFFD43BL,
)

@Serializable
data class AudioSettings(
    val narrationEnabled: Boolean = true,
    val voiceId: String = "Maya",
    val musicTrackId: String? = "calm_pulse",
    val musicVolume: Float = 0.25f,
    val narrationVolume: Float = 1.0f,
    /** Lower music automatically while narration plays. */
    val duckMusic: Boolean = true,
)

@Serializable
data class Project(
    val id: String,
    val title: String,
    val mode: CreationMode,
    val aspectRatio: AspectRatio = AspectRatio.DEFAULT,
    val styleId: String = StylePresets.CARTOON_2D.id,
    val sourceText: String = "",
    val scenes: List<Scene> = emptyList(),
    val photoUri: String? = null,
    val photoUploadId: String? = null,
    val photoMotionPrompt: String = "",
    val photoPresetId: String? = null,
    val likenessConsent: Boolean = false,
    /** User's answer to "does this photo show a real person?"; null = not answered yet. */
    val photoContainsPerson: Boolean? = null,
    val captions: CaptionSettings = CaptionSettings(),
    /** User-edited caption cues; null means auto-generate from narration. */
    val captionCues: List<CaptionCue>? = null,
    val audio: AudioSettings = AudioSettings(),
    val finalVideoUri: String? = null,
    val finalJobId: String? = null,
    val isDemo: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val totalDurationSec: Int get() = scenes.sumOf { it.durationSec }
    val approvedScenes: List<Scene> get() = scenes.filter { it.status == SceneStatus.APPROVED }.sortedBy { it.order }
    val allScenesApproved: Boolean get() = scenes.isNotEmpty() && scenes.all { it.status == SceneStatus.APPROVED }
}
