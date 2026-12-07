package com.clipora.core

import com.clipora.core.captions.CaptionBuilder
import com.clipora.core.cost.CostEstimator
import com.clipora.core.jobs.JobKind
import com.clipora.core.jobs.JobSnapshot
import com.clipora.core.jobs.JobStatus
import com.clipora.core.model.AspectRatio
import com.clipora.core.model.CameraMove
import com.clipora.core.model.Character
import com.clipora.core.model.CreationMode
import com.clipora.core.model.ProviderCapabilities
import com.clipora.core.model.Scene
import com.clipora.core.model.SceneStatus
import com.clipora.core.prompt.PromptComposer
import com.clipora.core.storyboard.StoryboardBuilder
import com.clipora.core.storyboard.StoryboardOps
import com.clipora.core.templates.StoryTemplates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private var n = 0
    private val builder = StoryboardBuilder({ "s${n++}" })

    @Test fun shortIdeaBecomesSingleScene() {
        val scenes = builder.build("A robot learns to bake bread.")
        assertEquals(1, scenes.size)
        assertEquals("A robot learns to bake bread.", scenes[0].description)
        assertTrue(scenes[0].durationSec in 2..10)
    }

    @Test fun sceneHeadingsAreParsed() {
        val script = """
            Scene 1: Opening
            Setting: a misty forest
            Mira walks between tall trees. Pan right.
            Narrator: Mira had never been this far from home.
            Scene 2: Discovery
            Mira: Is anyone there?
            A glowing door appears. Close-up.
        """.trimIndent()
        val mira = Character("c1", "Mira", "a girl with a red hood")
        val scenes = builder.build(script, listOf(mira))
        assertEquals(2, scenes.size)
        assertEquals("a misty forest", scenes[0].background)
        assertEquals(CameraMove.PAN_RIGHT, scenes[0].camera)
        assertEquals("Mira had never been this far from home.", scenes[0].narration)
        assertEquals(listOf("c1"), scenes[0].characterIds)
        assertEquals(CameraMove.CLOSE_UP, scenes[1].camera)
        assertEquals("Is anyone there?", scenes[1].narration)
        assertEquals(listOf("c1"), scenes[1].characterIds)
    }

    @Test fun screenplayHeadingsBecomeBackgrounds() {
        val scenes = builder.build("INT. KITCHEN - NIGHT\nA cat stares at the fridge.\n\nEXT. GARDEN - DAY\nThe cat chases a butterfly.")
        assertEquals(2, scenes.size)
        assertEquals("KITCHEN", scenes[0].background)
        assertEquals("GARDEN", scenes[1].background)
    }

    @Test fun longParagraphIsGroupedIntoScenes() {
        val text = (1..12).joinToString(" ") { "Sentence number $it has exactly seven words." }
        val scenes = builder.build(text)
        assertTrue("expected several scenes, got ${scenes.size}", scenes.size in 4..12)
        scenes.forEach { assertTrue(it.durationSec in 2..10) }
    }

    @Test fun allTemplatesProduceScenes() {
        StoryTemplates.ALL.forEach { t ->
            val scenes = builder.build(t.script)
            assertTrue("${t.id} produced ${scenes.size}", scenes.size >= 3)
            assertTrue(scenes.all { it.narration.isNotBlank() })
        }
    }

    @Test fun reorderAddRemoveKeepOrderContiguous() {
        val s = (0 until 4).map { Scene("id$it", it, "scene $it") }
        val moved = StoryboardOps.move(s, 0, 3)
        assertEquals(listOf("id1", "id2", "id3", "id0"), moved.sortedBy { it.order }.map { it.id })
        val added = StoryboardOps.insertAfter(moved, 1, Scene("new", 99, "new"))
        assertEquals(listOf(0, 1, 2, 3, 4), added.map { it.order })
        assertEquals("new", added.sortedBy { it.order }[2].id)
        val removed = StoryboardOps.remove(added, "id2")
        assertEquals(4, removed.size)
        assertEquals(listOf(0, 1, 2, 3), removed.map { it.order })
    }

    @Test fun editingReadySceneResetsButApprovedSceneIsKept() {
        val s = listOf(
            Scene("a", 0, "one", status = SceneStatus.READY, clipUri = "x"),
            Scene("b", 1, "two", status = SceneStatus.APPROVED, clipUri = "y"),
        )
        val e1 = StoryboardOps.edit(s, "a") { it.copy(description = "changed") }
        assertEquals(SceneStatus.DRAFT, e1[0].status)
        val e2 = StoryboardOps.edit(s, "b") { it.copy(description = "changed") }
        assertEquals(SceneStatus.APPROVED, e2[1].status)
        assertEquals("y", e2[1].clipUri)
    }

    @Test fun captionsCoverSceneTimeline() {
        val scenes = listOf(
            Scene("a", 0, "", narration = "Every night, Pip the fox kept the lighthouse burning bright for the boats.", durationSec = 5),
            Scene("b", 1, "", narration = "But tonight the light went out.", durationSec = 4),
        )
        val cues = CaptionBuilder.fromScenes(scenes)
        assertTrue(cues.all { it.text.length <= CaptionBuilder.MAX_CHARS_PER_CUE })
        assertEquals(0L, cues.first().startMs)
        assertEquals(9000L, cues.last().endMs)
        cues.zipWithNext().forEach { (a, b) -> assertTrue(a.endMs <= b.startMs) }
        assertTrue(CaptionBuilder.toSrt(cues).contains("00:00:09,000"))
    }

    @Test fun costMatchesRunwayPricing() {
        val caps = ProviderCapabilities.RUNWAY_GEN45
        val scenes = listOf(Scene("a", 0, "x", durationSec = 5), Scene("b", 1, "y", durationSec = 30))
        val est = CostEstimator.forScenes(caps, scenes, includeNarration = false)
        assertEquals(15, est.clipSeconds) // 30 is clamped to the 10 s maximum
        assertEquals(180, est.clipCredits)
        assertEquals(1.80, est.usd(caps), 1e-9)
    }

    @Test fun capabilitiesHideUnsupportedRatios() {
        val caps = ProviderCapabilities.RUNWAY_GEN45
        assertFalse(AspectRatio.SQUARE_1_1 in caps.ratiosFor(CreationMode.TEXT_TO_VIDEO))
        assertTrue(AspectRatio.SQUARE_1_1 in caps.ratiosFor(CreationMode.PHOTO_TO_VIDEO))
        assertEquals("720×1280", caps.resolutionLabel(AspectRatio.PORTRAIT_9_16))
    }

    @Test fun promptStaysWithinLimitAndRepeatsCharacter() {
        val c = Character("c1", "Kai", "a courier with silver hair", outfit = "a yellow raincoat")
        val scene = Scene("a", 0, "x".repeat(50) + " " + "word ".repeat(400), characterIds = listOf("c1"))
        val p = PromptComposer.scenePrompt(scene, "cartoon_2d", listOf(c))
        assertTrue(p.length <= 1000)
        val short = PromptComposer.scenePrompt(scene.copy(description = "Kai runs."), "cartoon_2d", listOf(c))
        assertTrue(short.contains("silver hair") && short.contains("yellow raincoat"))
        val tagged = PromptComposer.scenePrompt(scene.copy(description = "Kai runs."), "cartoon_2d", listOf(c.copy(referenceImageUri = "file://x")), useTags = true)
        assertTrue(tagged, tagged.contains("@Kai,"))
    }

    @Test fun referenceTagFollowsProviderRules() {
        val rule = Regex("^[A-Za-z][A-Za-z0-9_]{2,15}$")
        listOf("Kai", "Dr. Pip-Fox the Third", "42", "Ø").forEach {
            val tag = Character("x", it, "").referenceTag
            assertTrue("$it -> $tag", rule.matches(tag))
        }
    }

    @Test fun percentageOnlyWithRealProgress() {
        assertEquals("Generating 42%", JobSnapshot("j", JobKind.SCENE_CLIP, JobStatus.GENERATING, 0.42).statusText())
        assertEquals("Generating", JobSnapshot("j", JobKind.SCENE_CLIP, JobStatus.GENERATING, null).statusText())
        assertTrue(JobStatus.fromWire("cancelled").isTerminal)
    }
}
