package com.clipora.app

import com.clipora.app.data.remote.DemoBackend
import com.clipora.app.data.remote.JobRequestDto
import com.clipora.core.jobs.JobStatus
import com.clipora.core.model.Project
import com.clipora.core.model.CreationMode
import com.clipora.core.model.Scene
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoBackendTest {
    private var now = 1_000_000L
    private val backend = DemoBackend(openRaw = { error("not used") }, clock = { now })

    @Test
    fun demoJobWalksThroughStatesAndSurvivesRestart() = runTest {
        val job = backend.createJob(JobRequestDto("k1", "scene_clip", "p1", prompt = "a fox", durationSec = 5, aspectRatio = "9:16"))
        assertEquals(JobStatus.QUEUED, job.status)
        now += 3_000
        val running = backend.getJob(job.id)
        assertEquals(JobStatus.GENERATING, running.status)
        assertNotNull(running.progress)
        // A brand-new instance (as after process death) derives the same state from the id alone.
        val restarted = DemoBackend(openRaw = { error("not used") }, clock = { now })
        assertEquals(running.status, restarted.getJob(job.id).status)
        now += 10_000
        val done = backend.getJob(job.id)
        assertEquals(JobStatus.COMPLETE, done.status)
        assertEquals(720, done.outputWidth); assertEquals(1280, done.outputHeight)
        assertTrue(done.isSample)
    }

    @Test
    fun failTagSimulatesRecoverableFailure() = runTest {
        val job = backend.createJob(JobRequestDto("k2", "scene_clip", "p1", prompt = "boom #fail", aspectRatio = "16:9"))
        now += 20_000
        val failed = backend.getJob(job.id)
        assertEquals(JobStatus.FAILED, failed.status)
        assertTrue(failed.retryable)
    }

    @Test
    fun assemblyHasNoFakePercentage() = runTest {
        val job = backend.createJob(JobRequestDto("k3", "assemble", "p1", aspectRatio = "1:1"))
        now += 2_000
        val s = backend.getJob(job.id)
        assertEquals(JobStatus.ASSEMBLING, s.status)
        assertNull(s.progress)
    }

    @Test
    fun projectDraftRoundTripsThroughJson() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val p = Project("id", "My story", CreationMode.FACELESS_STORY, scenes = listOf(Scene("s1", 0, "A fox", narration = "Hello")), createdAt = 1, updatedAt = 2)
        val back = json.decodeFromString(Project.serializer(), json.encodeToString(Project.serializer(), p))
        assertEquals(p, back)
    }
}
