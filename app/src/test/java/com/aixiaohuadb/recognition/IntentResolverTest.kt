package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.AsrConfig
import com.aixiaohuadb.inference.api.ControlWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentResolverTest {
    private val phrases = listOf(
        RecognitionPhrase(0, "换名刀"),
        RecognitionPhrase(1, "打开装备1"),
    )

    private fun resolver(config: AsrConfig = AsrConfig()) = IntentResolver { config }

    @Test
    fun `exact macro phrase maps to slot`() {
        val result = resolver().resolve("换名刀", phrases)
        assertTrue(result is RecognitionIntent.Macro)
        assertEquals(0, (result as RecognitionIntent.Macro).slot)
        assertEquals(1f, result.score, 0.0001f)
    }

    @Test
    fun `control phrase wins over macro with same score`() {
        val overlap = phrases + RecognitionPhrase(2, "暂停语音")
        val result = resolver().resolve("暂停语音", overlap)
        assertTrue(result is RecognitionIntent.Control)
        assertEquals(ControlWord.C3_PAUSE, (result as RecognitionIntent.Control).word)
    }

    @Test
    fun `fuzzy match accepts one character edit`() {
        val result = resolver().resolve("换名到", phrases)
        assertTrue(result is RecognitionIntent.Macro)
        assertEquals(0, (result as RecognitionIntent.Macro).slot)
        assertTrue((result as RecognitionIntent.Macro).fuzzy)
    }

    @Test
    fun `fuzzy match is rejected when disabled`() {
        val result = resolver(AsrConfig(fuzzyEnabled = false)).resolve("换名到", phrases)
        assertEquals(RecognitionIntent.Unknown, result)
    }

    @Test
    fun `wake prefix is stripped before matching`() {
        val result = resolver().resolve("你好小胡，打开装备1", phrases)
        assertTrue(result is RecognitionIntent.Macro)
        assertEquals(1, (result as RecognitionIntent.Macro).slot)
    }

    @Test
    fun `unrelated utterance is unknown`() {
        assertEquals(RecognitionIntent.Unknown, resolver().resolve("今天天气不错", phrases))
    }
}
