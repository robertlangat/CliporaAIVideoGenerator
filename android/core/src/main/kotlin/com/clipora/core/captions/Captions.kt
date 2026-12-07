package com.clipora.core.captions

import com.clipora.core.model.Scene
import kotlinx.serialization.Serializable
import kotlin.math.max

@Serializable
data class CaptionCue(val startMs: Long, val endMs: Long, val text: String)

/**
 * Builds caption cues from scene narration. Timing is distributed by word count inside each scene
 * so captions stay in sync with the scene cut points even before real narration audio exists.
 * Users can edit any cue; edited cues are passed to the backend verbatim.
 */
object CaptionBuilder {
    const val MAX_CHARS_PER_CUE = 42

    fun fromScenes(scenes: List<Scene>): List<CaptionCue> {
        val cues = mutableListOf<CaptionCue>()
        var offset = 0L
        for (scene in scenes.sortedBy { it.order }) {
            val durationMs = scene.durationSec * 1000L
            cues += splitTimed(scene.narration, offset, durationMs)
            offset += durationMs
        }
        return cues
    }

    fun splitTimed(text: String, startMs: Long, durationMs: Long): List<CaptionCue> {
        val chunks = chunk(text)
        if (chunks.isEmpty()) return emptyList()
        val totalWords = chunks.sumOf { words(it) }.coerceAtLeast(1)
        var t = startMs
        return chunks.mapIndexed { i, c ->
            val share = durationMs * words(c) / totalWords
            val end = if (i == chunks.lastIndex) startMs + durationMs else t + max(share, 400L)
            CaptionCue(t, end, c).also { t = end }
        }
    }

    /** Greedy word wrap into cues of at most [MAX_CHARS_PER_CUE] characters, breaking at sentence ends. */
    fun chunk(text: String): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (w in words) {
            if (current.isNotEmpty() && current.length + 1 + w.length > MAX_CHARS_PER_CUE) {
                out += current.toString(); current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(w)
            if (w.endsWith('.') || w.endsWith('!') || w.endsWith('?')) {
                out += current.toString(); current.clear()
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    private fun words(s: String) = s.split(' ').count { it.isNotBlank() }

    fun toSrt(cues: List<CaptionCue>): String = buildString {
        cues.forEachIndexed { i, c ->
            append(i + 1).append('\n')
            append(ts(c.startMs)).append(" --> ").append(ts(c.endMs)).append('\n')
            append(c.text).append("\n\n")
        }
    }

    private fun ts(ms: Long): String {
        val h = ms / 3_600_000; val m = ms / 60_000 % 60; val s = ms / 1000 % 60; val milli = ms % 1000
        return "%02d:%02d:%02d,%03d".format(h, m, s, milli)
    }
}
