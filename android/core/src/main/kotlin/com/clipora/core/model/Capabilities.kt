package com.clipora.core.model

/**
 * What the currently selected provider/model can actually do. The app fetches this from
 * `GET /v1/capabilities` and only offers options listed here. [DEMO] mirrors the real
 * Runway gen4.5 limits so demo projects behave like live ones.
 */
data class ProviderCapabilities(
    val providerId: String,
    val modelId: String,
    val displayName: String,
    val textToVideoRatios: List<AspectRatio>,
    val imageToVideoRatios: List<AspectRatio>,
    val minDurationSec: Int,
    val maxDurationSec: Int,
    val supportsSeed: Boolean,
    val supportsImageFirstFrame: Boolean,
    val supportsCharacterReferenceImages: Boolean,
    val supportsCancel: Boolean,
    val reportsProgress: Boolean,
    val supportsVideoToVideo: Boolean,
    val supportsNarration: Boolean,
    val creditsPerSecond: Int,
    val keyframeCredits: Int,
    val narrationCreditsPer1000Chars: Double,
    val usdPerCredit: Double,
    val maxPromptChars: Int,
    /** Output pixel size per ratio, e.g. "9:16" -> 720x1280. */
    val resolutions: Map<AspectRatio, Pair<Int, Int>>,
    val isDemo: Boolean,
) {
    fun ratiosFor(mode: CreationMode): List<AspectRatio> =
        if (mode == CreationMode.PHOTO_TO_VIDEO) imageToVideoRatios else textToVideoRatios

    fun clampDuration(sec: Int): Int = sec.coerceIn(minDurationSec, maxDurationSec)

    fun resolutionLabel(ratio: AspectRatio): String =
        resolutions[ratio]?.let { "${it.first}×${it.second}" } ?: "Not supported"

    companion object {
        private val RUNWAY_RES = mapOf(
            AspectRatio.PORTRAIT_9_16 to (720 to 1280),
            AspectRatio.LANDSCAPE_16_9 to (1280 to 720),
            AspectRatio.SQUARE_1_1 to (960 to 960),
        )

        /** Runway gen4.5 values verified against docs.dev.runwayml.com (Dec 2026). */
        val RUNWAY_GEN45 = ProviderCapabilities(
            providerId = "runway", modelId = "gen4.5", displayName = "Runway Gen-4.5",
            textToVideoRatios = listOf(AspectRatio.PORTRAIT_9_16, AspectRatio.LANDSCAPE_16_9),
            imageToVideoRatios = listOf(AspectRatio.PORTRAIT_9_16, AspectRatio.LANDSCAPE_16_9, AspectRatio.SQUARE_1_1),
            minDurationSec = 2, maxDurationSec = 10,
            supportsSeed = true, supportsImageFirstFrame = true, supportsCharacterReferenceImages = true,
            supportsCancel = true, reportsProgress = true, supportsVideoToVideo = false,
            supportsNarration = true,
            creditsPerSecond = 12, keyframeCredits = 5, narrationCreditsPer1000Chars = 5.0,
            usdPerCredit = 0.01, maxPromptChars = 1000,
            resolutions = RUNWAY_RES, isDemo = false,
        )

        val DEMO = RUNWAY_GEN45.copy(
            providerId = "demo", modelId = "demo-sample", displayName = "Demo (sample clips)",
            reportsProgress = true, isDemo = true,
        )
    }
}
