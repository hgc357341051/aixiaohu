package com.aixiaohuadb.asr

import com.aixiaohuadb.asr.IntentLexicon.ResolveResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentLexiconTest {

    private val lexicon = IntentLexicon(
        mapOf(
            "开盾" to 1L,
            "普攻" to 2L,
        ),
    )

    @Test
    fun `精确匹配宏短语`() {
        val result = lexicon.resolve("开盾")
        assertTrue(result is ResolveResult.Macro)
        assertEquals(ResolveResult.Macro(1L, "开盾"), result)
    }

    @Test
    fun `编辑距离 1 匹配宏短语`() {
        val result = lexicon.resolve("开顿")
        assertEquals(ResolveResult.Macro(1L, "开盾"), result)
    }

    @Test
    fun `控制词精确与模糊`() {
        assertEquals(ResolveResult.ControlExit, lexicon.resolve("退出"))
        assertEquals(ResolveResult.ControlPause, lexicon.resolve("暂停"))
        assertEquals(ResolveResult.ControlResume, lexicon.resolve("继续"))
        assertEquals(ResolveResult.ControlExit, lexicon.resolve("退囗"))
    }

    @Test
    fun `未知短语`() {
        assertEquals(ResolveResult.Unknown, lexicon.resolve("随便说"))
        assertEquals(ResolveResult.Unknown, lexicon.resolve(""))
    }
}