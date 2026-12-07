package com.clipora.core.cost

import com.clipora.core.model.ProviderCapabilities
import com.clipora.core.model.Scene
import kotlin.math.ceil
import kotlin.math.max

data class CostEstimate(
    val clipSeconds: Int,
    val clipCredits: Int,
    val keyframeCredits: Int,
    val narrationCredits: Int,
) {
    val totalCredits: Int get() = clipCredits + keyframeCredits + narrationCredits
    fun usd(caps: ProviderCapabilities): Double = totalCredits * caps.usdPerCredit
}

/**
 * Client-side preview of what a generation will cost. The backend recomputes the same numbers
 * authoritatively (and enforces quota) before submitting any paid job; the UI shows the server's
 * figure when online and falls back to this estimate offline.
 */
object CostEstimator {
    fun forScenes(caps: ProviderCapabilities, scenes: List<Scene>, includeNarration: Boolean, hasCharacterRefs: (Scene) -> Boolean = { false }): CostEstimate {
        val secs = scenes.sumOf { caps.clampDuration(it.durationSec) }
        val keyframes = scenes.count { it.useCharacterKeyframe && hasCharacterRefs(it) } * caps.keyframeCredits
        val narrationChars = if (includeNarration) scenes.sumOf { it.narration.length } else 0
        return CostEstimate(secs, secs * caps.creditsPerSecond, keyframes, narrationCredits(caps, narrationChars))
    }

    fun forPhoto(caps: ProviderCapabilities, durationSec: Int): CostEstimate {
        val secs = caps.clampDuration(durationSec)
        return CostEstimate(secs, secs * caps.creditsPerSecond, 0, 0)
    }

    fun narrationCredits(caps: ProviderCapabilities, chars: Int): Int =
        if (chars <= 0) 0 else max(1, ceil(chars / 1000.0 * caps.narrationCreditsPer1000Chars).toInt())
}
