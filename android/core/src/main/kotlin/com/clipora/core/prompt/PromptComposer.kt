package com.clipora.core.prompt

import com.clipora.core.model.Character
import com.clipora.core.model.PhotoMotionPresets
import com.clipora.core.model.Scene
import com.clipora.core.model.StylePresets

/**
 * Composes the provider prompt for a scene. Character descriptions are repeated verbatim in every
 * scene so appearance stays consistent; when a keyframe is generated from reference images the
 * character is addressed by its @tag instead.
 */
object PromptComposer {
    fun scenePrompt(scene: Scene, styleId: String, characters: List<Character>, maxChars: Int = 1000, useTags: Boolean = false): String {
        val style = StylePresets.byId(styleId)
        val cast = characters.filter { it.id in scene.characterIds }.joinToString("; ") { c ->
            val who = if (useTags && c.referenceImageUri != null) "@${c.referenceTag}" else c.name
            listOf(who, c.description, c.outfit.takeIf { it.isNotBlank() }?.let { "wearing $it" })
                .filterNotNull().filter { it.isNotBlank() }.joinToString(", ")
        }
        val parts = listOfNotNull(
            scene.description.trim().takeIf { it.isNotEmpty() },
            cast.takeIf { it.isNotEmpty() }?.let { "Characters: $it." },
            scene.background.trim().takeIf { it.isNotEmpty() }?.let { "Setting: $it." },
            "Camera: ${scene.camera.promptHint}.",
            "Style: ${style.promptFragment}.",
        )
        return fit(parts.joinToString(" "), maxChars)
    }

    fun photoPrompt(userPrompt: String, presetId: String?, maxChars: Int = 1000): String {
        val preset = PhotoMotionPresets.byId(presetId)
        val text = listOfNotNull(userPrompt.trim().takeIf { it.isNotEmpty() }, preset?.promptFragment).joinToString(". ")
        return fit(text.ifEmpty { "subtle natural motion" }, maxChars)
    }

    /** Trims at a word boundary so the prompt never exceeds the provider limit. */
    fun fit(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val cut = text.take(maxChars)
        val space = cut.lastIndexOf(' ')
        return (if (space > maxChars / 2) cut.take(space) else cut).trimEnd(',', ';', ' ')
    }
}
