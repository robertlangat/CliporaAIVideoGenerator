package com.clipora.core.model

/**
 * Clipora's own visual style presets. The prompt fragments describe generic aesthetics only;
 * they never reference specific studios, franchises or artists.
 */
data class StylePreset(
    val id: String,
    val name: String,
    val tagline: String,
    val promptFragment: String,
    /** ARGB colors used to draw the preset swatch in the app. */
    val swatch: List<Long>,
)

object StylePresets {
    val CARTOON_2D = StylePreset(
        "cartoon_2d", "Toon Pop", "Bold 2D cartoon",
        "flat 2D cartoon animation, clean bold outlines, bright saturated colors, expressive simple shapes",
        listOf(0xFFFF6B6BL, 0xFFFFD43BL, 0xFF4DABF7L),
    )
    val STYLIZED_3D = StylePreset(
        "stylized_3d", "Clay Lab", "Soft stylized 3D",
        "stylized 3D animation, soft rounded forms, subsurface lighting, playful toy-like materials",
        listOf(0xFFB197FCL, 0xFF63E6BEL, 0xFFFFA94DL),
    )
    val MANGA_INSPIRED = StylePreset(
        "manga_ink", "Ink Rush", "Manga-inspired motion",
        "hand-inked manga-inspired animation, dynamic speed lines, cel shading, dramatic angles",
        listOf(0xFF212529L, 0xFFF8F9FAL, 0xFFE03131L),
    )
    val EXPLAINER = StylePreset(
        "clean_explainer", "Clarity", "Clean animated explainer",
        "clean vector explainer animation, minimal geometric shapes, generous whitespace, smooth motion graphics",
        listOf(0xFF1C7ED6L, 0xFFF1F3F5L, 0xFF20C997L),
    )
    val CINEMATIC = StylePreset(
        "cinematic", "Silver Screen", "Cinematic realism",
        "cinematic shot, shallow depth of field, natural film grain, motivated lighting",
        listOf(0xFF343A40L, 0xFFE9C46AL, 0xFF2A9D8FL),
    )
    val STORYBOOK = StylePreset(
        "storybook", "Paper Tale", "Painted storybook",
        "painted storybook illustration in motion, textured paper, warm watercolor palette",
        listOf(0xFFF4A261L, 0xFFE76F51L, 0xFF2A9D8FL),
    )

    val ALL = listOf(CARTOON_2D, STYLIZED_3D, MANGA_INSPIRED, EXPLAINER, CINEMATIC, STORYBOOK)

    fun byId(id: String?): StylePreset = ALL.firstOrNull { it.id == id } ?: CARTOON_2D
}

/** Motion presets for Photo to Video. */
data class PhotoMotionPreset(val id: String, val name: String, val promptFragment: String)

object PhotoMotionPresets {
    val ALL = listOf(
        PhotoMotionPreset("subtle_portrait", "Subtle portrait", "subtle natural portrait motion, gentle blink and breathing, soft hair movement, camera nearly still"),
        PhotoMotionPreset("cinematic_pan", "Cinematic pan", "slow cinematic pan across the scene with gentle parallax depth"),
        PhotoMotionPreset("cartoon", "Cartoon", "transform into a lively 2D cartoon animation with bouncy expressive motion"),
        PhotoMotionPreset("anime_inspired", "Anime-inspired", "anime-inspired cel-shaded animation with wind-swept motion and sparkling light"),
        PhotoMotionPreset("vintage", "Vintage", "vintage film look, warm faded colors, light flicker and grain, gentle motion"),
        PhotoMotionPreset("retro", "Retro", "retro 1980s video look, VHS color bleed, neon glow, playful motion"),
    )

    fun byId(id: String?): PhotoMotionPreset? = ALL.firstOrNull { it.id == id }
}
