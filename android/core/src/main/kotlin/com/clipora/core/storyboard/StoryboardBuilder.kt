package com.clipora.core.storyboard

import com.clipora.core.model.CameraMove
import com.clipora.core.model.Character
import com.clipora.core.model.Scene
import kotlin.math.ceil

/**
 * Turns a short idea or a full script into an editable storyboard, entirely on-device.
 *
 * Recognised structure, in priority order:
 *  1. Explicit scene headings ("Scene 1:", "SCENE 2 -", "INT. KITCHEN - DAY", "EXT. ...").
 *  2. Paragraphs separated by blank lines.
 *  3. Otherwise sentences grouped so each scene carries ~[targetWordsPerScene] words of narration.
 *
 * Inside a block, lines such as "Narrator: ..." / "VO: ..." become narration, "Setting: ..." or a
 * heading location becomes the background, and "Camera: ..." picks a camera move.
 */
class StoryboardBuilder(
    private val idFactory: () -> String,
    private val minDurationSec: Int = 2,
    private val maxDurationSec: Int = 10,
    private val wordsPerSecond: Double = 2.5,
    private val targetWordsPerScene: Int = 18,
    private val maxScenes: Int = 24,
) {
    data class Block(val heading: String?, val lines: List<String>)

    fun build(script: String, knownCharacters: List<Character> = emptyList()): List<Scene> {
        val text = script.replace("\r\n", "\n").trim()
        if (text.isEmpty()) return emptyList()
        val blocks = splitBlocks(text)
        return blocks.take(maxScenes).mapIndexed { index, block -> toScene(index, block, knownCharacters) }
    }

    internal fun splitBlocks(text: String): List<Block> {
        val lines = text.lines()
        if (lines.any { HEADING.matches(it.trim()) }) {
            val blocks = mutableListOf<Block>()
            var heading: String? = null
            var current = mutableListOf<String>()
            for (raw in lines) {
                val line = raw.trim()
                if (HEADING.matches(line)) {
                    if (heading != null || current.isNotEmpty()) blocks += Block(heading, current)
                    heading = line
                    current = mutableListOf()
                } else if (line.isNotEmpty()) {
                    current += line
                }
            }
            if (heading != null || current.isNotEmpty()) blocks += Block(heading, current)
            return blocks.filter { it.lines.isNotEmpty() || it.heading != null }
        }
        val paragraphs = text.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        if (paragraphs.size > 1) return paragraphs.map { Block(null, it.lines().map(String::trim).filter(String::isNotEmpty)) }

        // A single paragraph: group sentences.
        val sentences = SENTENCE_SPLIT.split(text.replace('\n', ' ')).map { it.trim() }.filter { it.isNotEmpty() }
        val groups = mutableListOf<MutableList<String>>()
        var words = 0
        for (s in sentences) {
            val w = wordCount(s)
            if (groups.isEmpty() || words + w > targetWordsPerScene && words > 0) {
                groups += mutableListOf(s); words = w
            } else {
                groups.last() += s; words += w
            }
        }
        return groups.map { Block(null, listOf(it.joinToString(" "))) }
    }

    private fun toScene(index: Int, block: Block, known: List<Character>): Scene {
        var background = block.heading?.let { headingLocation(it) } ?: ""
        var camera: CameraMove? = null
        val narration = mutableListOf<String>()
        val action = mutableListOf<String>()
        val speakers = mutableSetOf<String>()

        for (line in block.lines) {
            val label = LABELED.matchEntire(line)
            if (label != null) {
                val key = label.groupValues[1].trim()
                val value = label.groupValues[2].trim()
                when (key.lowercase()) {
                    "narrator", "narration", "vo", "voiceover", "voice over" -> narration += value
                    "setting", "background", "location" -> background = value
                    "camera", "shot" -> camera = detectCamera(value) ?: camera
                    "visual", "visuals", "action", "scene" -> action += value
                    else -> {
                        // Dialogue "NAME: line" — treat as narration spoken by that character.
                        speakers += key
                        narration += value
                    }
                }
            } else {
                action += line
            }
        }

        val description = action.joinToString(" ").ifBlank { narration.joinToString(" ") }
        val spoken = narration.joinToString(" ").ifBlank { if (block.heading == null) description else "" }
        val characterIds = known.filter { c ->
            val n = c.name.trim()
            n.isNotEmpty() && (speakers.any { it.equals(n, ignoreCase = true) } ||
                Regex("\\b${Regex.escape(n)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(description + " " + spoken))
        }.map { it.id }

        return Scene(
            id = idFactory(),
            order = index,
            description = description.take(800),
            background = background,
            characterIds = characterIds,
            camera = camera ?: detectCamera(description) ?: defaultCamera(index),
            narration = spoken,
            durationSec = estimateDuration(spoken),
        )
    }

    fun estimateDuration(narration: String): Int {
        val words = wordCount(narration)
        if (words == 0) return 5.coerceIn(minDurationSec, maxDurationSec)
        val seconds = ceil(words / wordsPerSecond).toInt() + 1 // breathing room
        return seconds.coerceIn(minDurationSec, maxDurationSec)
    }

    private fun headingLocation(heading: String): String {
        val m = INT_EXT.find(heading)
        if (m != null) return m.groupValues[2].trim().trimEnd('.', '-').trim()
        val afterColon = heading.substringAfter(':', "").substringAfter('-', "").trim()
        return afterColon
    }

    private fun defaultCamera(index: Int): CameraMove =
        listOf(CameraMove.SLOW_PUSH_IN, CameraMove.PAN_RIGHT, CameraMove.STATIC, CameraMove.PULL_OUT)[index % 4]

    companion object {
        private val HEADING = Regex("^(scene\\s*\\d+\\b.*|(INT|EXT|INT/EXT)\\.\\s+.+)$", RegexOption.IGNORE_CASE)
        private val INT_EXT = Regex("^(INT|EXT|INT/EXT)\\.\\s+(.+?)(\\s+-\\s+.*)?$", RegexOption.IGNORE_CASE)
        private val LABELED = Regex("^([A-Za-z][A-Za-z .'-]{0,24}):\\s*(.+)$")
        private val SENTENCE_SPLIT = Regex("(?<=[.!?])\\s+")

        fun wordCount(s: String): Int = s.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }

        fun detectCamera(text: String): CameraMove? {
            val t = text.lowercase()
            return when {
                "close-up" in t || "close up" in t || "closeup" in t -> CameraMove.CLOSE_UP
                "push in" in t || "push-in" in t || "zoom in" in t || "dolly in" in t -> CameraMove.SLOW_PUSH_IN
                "pull out" in t || "zoom out" in t || "pull back" in t -> CameraMove.PULL_OUT
                "pan left" in t -> CameraMove.PAN_LEFT
                "pan right" in t || "pans across" in t || "pan across" in t -> CameraMove.PAN_RIGHT
                "tilt up" in t -> CameraMove.TILT_UP
                "orbit" in t || "circles around" in t -> CameraMove.ORBIT
                "handheld" in t -> CameraMove.HANDHELD
                "static" in t || "locked" in t -> CameraMove.STATIC
                else -> null
            }
        }
    }
}

/** Pure list operations used by the storyboard editor; all return re-numbered copies. */
object StoryboardOps {
    fun renumber(scenes: List<Scene>) = scenes.mapIndexed { i, s -> if (s.order == i) s else s.copy(order = i) }

    fun move(scenes: List<Scene>, from: Int, to: Int): List<Scene> {
        if (from !in scenes.indices || to !in scenes.indices || from == to) return scenes
        val list = scenes.sortedBy { it.order }.toMutableList()
        val item = list.removeAt(from)
        list.add(to, item)
        return renumber(list)
    }

    fun insertAfter(scenes: List<Scene>, index: Int, scene: Scene): List<Scene> {
        val list = scenes.sortedBy { it.order }.toMutableList()
        list.add((index + 1).coerceIn(0, list.size), scene)
        return renumber(list)
    }

    fun remove(scenes: List<Scene>, id: String) = renumber(scenes.sortedBy { it.order }.filterNot { it.id == id })

    fun update(scenes: List<Scene>, id: String, transform: (Scene) -> Scene) =
        scenes.map { if (it.id == id) transform(it) else it }

    /**
     * Editing the content of a scene invalidates its clip unless it was approved. Approved scenes
     * keep their clip until the user explicitly asks to regenerate.
     */
    fun edit(scenes: List<Scene>, id: String, transform: (Scene) -> Scene) = update(scenes, id) { old ->
        val new = transform(old)
        val contentChanged = new.description != old.description || new.background != old.background ||
            new.camera != old.camera || new.characterIds != old.characterIds || new.durationSec != old.durationSec
        if (contentChanged && old.status == com.clipora.core.model.SceneStatus.READY) {
            new.copy(status = com.clipora.core.model.SceneStatus.DRAFT)
        } else new
    }
}
