package com.aixiaohuadb.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AliasValidatorTest {
    private fun candidate(phrase: String) = ScriptAlias(
        macroId = 1001L,
        sourceName = "开宝箱",
        phrase = phrase,
        origin = AliasOrigin.GENERATED,
        state = AliasState.QUEUED,
    )

    @Test
    fun `disabled macro is skipped before any other check`() {
        val result = AliasValidator.validate(candidate("暂停语音"), macroEnabled = false)
        assertEquals(AliasState.SKIPPED_DISABLED, result.state)
        assertFalse(result.accepted)
    }

    @Test
    fun `conflict with wake word is skipped`() {
        val result = AliasValidator.validate(candidate("你好小胡"), macroEnabled = true)
        assertEquals(AliasState.SKIPPED_CONFLICT, result.state)
    }

    @Test
    fun `conflict with control word is skipped`() {
        val result = AliasValidator.validate(candidate("暂停语音"), macroEnabled = true)
        assertEquals(AliasState.SKIPPED_CONFLICT, result.state)
    }

    @Test
    fun `duplicate phrase is skipped`() {
        val result = AliasValidator.validate(
            candidate("开宝箱"),
            macroEnabled = true,
            usedPhrases = setOf(TextNormalizer.normalize("开宝箱")),
        )
        assertEquals(AliasState.SKIPPED_CONFLICT, result.state)
    }

    @Test
    fun `invalid phrase is skipped`() {
        assertEquals(AliasState.SKIPPED_INVALID, AliasValidator.validate(candidate(""), true).state)
        assertEquals(AliasState.SKIPPED_INVALID, AliasValidator.validate(candidate("123"), true).state)
    }

    @Test
    fun `normal phrase is accepted`() {
        val result = AliasValidator.validate(candidate("开宝箱"), macroEnabled = true)
        assertTrue(result.accepted)
    }

    @Test
    fun `reserved set contains wake and control phrases`() {
        val reserved = AliasValidator.reservedPhrases()
        assertTrue(reserved.contains("你好小胡"))
        assertTrue(reserved.contains("暂停语音"))
        assertTrue(reserved.contains("退出识别"))
    }
}
