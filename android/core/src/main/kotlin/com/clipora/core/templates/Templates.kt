package com.clipora.core.templates

import com.clipora.core.model.CreationMode
import com.clipora.core.model.StylePresets

/** Starter storyboards. Each template is a script that StoryboardBuilder turns into scenes. */
data class StoryTemplate(
    val id: String,
    val name: String,
    val summary: String,
    val mode: CreationMode,
    val styleId: String,
    val script: String,
)

object StoryTemplates {
    val ALL = listOf(
        StoryTemplate(
            "short_story", "Short story", "Three-beat story with a twist", CreationMode.FACELESS_STORY, StylePresets.STORYBOOK.id,
            """
            Scene 1: Setup
            Setting: a quiet lighthouse on a stormy cliff
            A small fox keeper climbs the spiral stairs with a lantern.
            Narrator: Every night, Pip the fox kept the lighthouse burning.
            Scene 2: Trouble
            Setting: the lamp room, wind howling
            The great lamp flickers and goes dark. Close-up on Pip's worried face.
            Narrator: But tonight, the light went out.
            Scene 3: Twist
            Setting: the cliff edge at night
            Hundreds of fireflies rise from the grass and circle the tower. Camera pulls out.
            Narrator: So Pip asked the fireflies for help, and they answered.
            """.trimIndent(),
        ),
        StoryTemplate(
            "comedy_sketch", "Comedy sketch", "Setup, escalation, punchline", CreationMode.FACELESS_STORY, StylePresets.CARTOON_2D.id,
            """
            Scene 1: Setup
            Setting: a tiny office cubicle
            A cat in a tie stares at a printer. Static shot.
            Narrator: Office cat Biscuit had one job: print the report.
            Scene 2: Escalation
            Setting: the same cubicle, paper everywhere
            The printer shoots paper like confetti while Biscuit dodges. Handheld camera.
            Narrator: The printer had other plans.
            Scene 3: Punchline
            Setting: the cubicle, calm again
            Biscuit naps in the paper tray, report forgotten. Slow push in.
            Narrator: Biscuit found a better use for it.
            """.trimIndent(),
        ),
        StoryTemplate(
            "tutorial", "Tutorial", "Hook, three steps, recap", CreationMode.EXPLAINER, StylePresets.EXPLAINER.id,
            """
            Scene 1: Hook
            Visual: a messy desk transforms into a tidy one
            Narrator: Here is how to clear your desk in three minutes.
            Scene 2: Step one
            Visual: an animated timer and a box labelled keep
            Narrator: Step one. Set a timer and grab one box.
            Scene 3: Step two
            Visual: items sliding into keep, move and toss piles
            Narrator: Step two. Sort everything into keep, move, or toss.
            Scene 4: Recap
            Visual: a clean desk with a check mark
            Narrator: Box it, sort it, done. Try it today.
            """.trimIndent(),
        ),
        StoryTemplate(
            "lesson", "Mini lesson", "Explain one idea clearly", CreationMode.EXPLAINER, StylePresets.EXPLAINER.id,
            """
            Scene 1: Question
            Visual: a raindrop falling toward a puddle
            Narrator: Where does rain actually come from?
            Scene 2: Evaporation
            Visual: sunlight warming the ocean, vapor rising in soft arrows
            Narrator: The sun warms water, and it rises as invisible vapor.
            Scene 3: Condensation
            Visual: vapor gathering into a fluffy cloud
            Narrator: High up it cools and clumps into clouds.
            Scene 4: Rain
            Visual: the cloud darkens and drops fall back to the ocean, camera pulls out
            Narrator: When drops get heavy, they fall. And the cycle starts again.
            """.trimIndent(),
        ),
        StoryTemplate(
            "product_explainer", "Product explainer", "Problem, solution, call to action", CreationMode.EXPLAINER, StylePresets.STYLIZED_3D.id,
            """
            Scene 1: Problem
            Visual: a frustrated character surrounded by sticky notes
            Narrator: Too many tasks and nowhere to put them?
            Scene 2: Solution
            Visual: the sticky notes fly into a glowing phone app, slow push in
            Narrator: Meet a planner that sorts your day for you.
            Scene 3: Benefit
            Visual: the character relaxing as tasks tick off one by one
            Narrator: Less juggling, more doing.
            Scene 4: Call to action
            Visual: the app icon bouncing with a download arrow
            Narrator: Try it free today.
            """.trimIndent(),
        ),
        StoryTemplate(
            "faceless_episode", "Faceless series episode", "Recurring host, hook and payoff", CreationMode.FACELESS_STORY, StylePresets.MANGA_INSPIRED.id,
            """
            Scene 1: Cold open
            Setting: a neon city rooftop at night
            Our hero looks over the skyline as wind whips her scarf. Slow push in.
            Narrator: Nobody believed the city had a secret. Nobody but Kai.
            Scene 2: Clue
            Setting: an alley lit by flickering signs
            Kai kneels to find a glowing map drawn in chalk. Close-up.
            Narrator: Tonight, the clue was right under her feet.
            Scene 3: Cliffhanger
            Setting: the rooftop again
            The map's lines lift off the ground and point to the moon. Camera tilts up.
            Narrator: And it pointed somewhere impossible. Part two tomorrow.
            """.trimIndent(),
        ),
    )

    fun byId(id: String?) = ALL.firstOrNull { it.id == id }
}
