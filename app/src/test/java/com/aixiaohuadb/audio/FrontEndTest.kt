package com.aixiaohuadb.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FrontEndTest {
    private fun frame(size: Int, value: (Int) -> Float): FloatArray =
        FloatArray(size) { value(it) }

    @Test
    fun `steady low level noise is suppressed after learning`() {
        val frontEnd = FrontEnd()
        val size = 400
        // 稳态噪声：稳定的小幅值抖动，能量高于 energyGate 但远低于说话。
        val noise = frame(size) { i -> 0.02f * kotlin.math.sin(i * 0.7f).toFloat() }

        // 先喂若干纯噪声帧学习底噪。
        repeat(30) { frontEnd.process(noise) }

        // 学完后输出能量应显著低于输入能量。
        val out = frontEnd.process(noise)
        val inRms = rms(noise)
        val outRms = rms(out)
        assertTrue("inRms=$inRms outRms=$outRms", outRms < inRms * 0.5f)
    }

    @Test
    fun `loud speech is preserved above learned noise floor`() {
        val frontEnd = FrontEnd()
        val size = 400
        val noise = frame(size) { i -> 0.02f * kotlin.math.sin(i * 0.7f).toFloat() }
        repeat(30) { frontEnd.process(noise) }

        // 说话：大幅值低频（模拟元音），能量远高于噪声。
        val speech = frame(size) { i -> 0.4f * kotlin.math.sin(i * 0.05f).toFloat() }
        val out = frontEnd.process(speech)
        val outRms = rms(out)
        assertTrue("speech should survive, outRms=$outRms", outRms > 0.15f)
    }

    @Test
    fun `vad rejects residual noise and accepts voiced frame`() {
        val frontEnd = FrontEnd()
        val size = 400
        val noise = frame(size) { i -> 0.02f * kotlin.math.sin(i * 0.9f).toFloat() }
        repeat(30) { frontEnd.process(noise) }
        val cleanedNoise = frontEnd.process(noise)
        assertFalse(frontEnd.isVoice(cleanedNoise))

        val speech = frame(size) { i -> 0.3f * kotlin.math.sin(i * 0.04f).toFloat() }
        assertTrue(frontEnd.isVoice(frontEnd.process(speech)))
    }

    @Test
    fun `reset clears learned floor`() {
        val frontEnd = FrontEnd()
        val noise = frame(400) { 0.02f }
        repeat(30) { frontEnd.process(noise) }
        frontEnd.reset()
        assertEquals(Float.NEGATIVE_INFINITY, frontEnd.lastSnrDb)
        // 重置后首帧不再被旧基线压制到极低。
        val out = frontEnd.process(frame(400) { 0.02f })
        assertTrue(rms(out) > 0f)
    }

    @Test
    fun `aec subtracts reference when provided`() {
        val frontEnd = FrontEnd(noiseSuppressEnabled = false, agcEnabled = false)
        val echo = frame(400) { 0.3f }
        val out = frontEnd.process(echo, echoReference = echo)
        // 回声按 0.15 系数抵消，剩 0.85 幅值；再经能量门（高于门限不被清零）。
        assertTrue(abs(out[0] - 0.255f) < 0.02f)
    }

    private fun rms(frame: FloatArray): Float {
        if (frame.isEmpty()) return 0f
        var sum = 0f
        for (v in frame) sum += v * v
        return kotlin.math.sqrt(sum / frame.size)
    }
}
