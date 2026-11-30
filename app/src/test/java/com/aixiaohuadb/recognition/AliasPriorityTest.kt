package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.AsrConfig
import com.aixiaohuadb.inference.api.ControlWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AliasPriorityTest {
    private fun resolver() = IntentResolver { AsrConfig() }

    @Test
    fun `user alias wins over generated alias on exact tie`() {
        val phrases = listOf(
            RecognitionPhrase(1, "开宝箱", AliasOrigin.GENERATED),
            RecognitionPhrase(2, "开宝箱", AliasOrigin.USER),
        )
        val result = resolver().resolve("开宝箱", phrases) as RecognitionIntent.Macro
        assertEquals(2, result.slot)
        assertEquals(AliasOrigin.USER, result.origin)
    }

    @Test
    fun `control word still wins over any alias`() {
        val phrases = listOf(
            RecognitionPhrase(1, "暂停语音", AliasOrigin.USER),
        )
        val result = resolver().resolve("暂停语音", phrases)
        assertTrue(result is RecognitionIntent.Control)
        assertEquals(ControlWord.C3_PAUSE, (result as RecognitionIntent.Control).word)
    }

    @Test
    fun `exact generated beats fuzzy user`() {
        val phrases = listOf(
            RecognitionPhrase(1, "开宝箱", AliasOrigin.GENERATED),
            RecognitionPhrase(2, "开宝匣", AliasOrigin.USER),
        )
        val result = resolver().resolve("开宝箱", phrases) as RecognitionIntent.Macro
        assertEquals(1, result.slot)
        assertFalse(result.fuzzy)
    }

    private fun assertFalse(value: Boolean) = org.junit.Assert.assertFalse(value)
}
