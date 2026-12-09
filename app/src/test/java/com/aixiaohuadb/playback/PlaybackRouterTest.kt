package com.aixiaohuadb.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRouterTest {

    private val a11y = RecordingExecutor("a11y")
    private val privileged = RecordingExecutor("privileged")

    @Test
    fun auto_prefers_privileged_when_available() = runBlocking {
        val router = PlaybackRouter(
            a11y = a11y,
            privileged = privileged,
            policy = { PlaybackPolicy.Auto },
            privilegedAvailable = { true },
        )
        val result = router.tap(0.5f, 0.5f)
        assertTrue(result.result.isSuccess)
        assertTrue(privileged.tapped)
        assertFalse(a11y.tapped)
    }

    @Test
    fun accessibility_only_skips_privileged() = runBlocking {
        privileged.tapped = false
        a11y.tapped = false
        val router = PlaybackRouter(
            a11y = a11y,
            privileged = privileged,
            policy = { PlaybackPolicy.AccessibilityOnly },
            privilegedAvailable = { true },
        )
        val result = router.tap(0.1f, 0.2f)
        assertTrue(result.result.isSuccess)
        assertTrue(a11y.tapped)
        assertFalse(privileged.tapped)
    }

    @Test
    fun privileged_only_empty_when_unavailable() = runBlocking {
        val router = PlaybackRouter(
            a11y = a11y,
            privileged = privileged,
            policy = { PlaybackPolicy.PrivilegedOnly },
            privilegedAvailable = { false },
        )
        val result = router.tap(0f, 0f)
        assertFalse(result.result.isSuccess)
        assertFalse(result.attempted)
    }

    private class RecordingExecutor(private val tag: String) : StepExecutor {
        var tapped = false

        override suspend fun tap(nx: Float, ny: Float): Result<Unit> {
            tapped = true
            return Result.success(Unit)
        }

        override suspend fun swipe(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            durationMs: Int,
        ): Result<Unit> = Result.success(Unit)
    }
}