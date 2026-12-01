package com.aixiaohuadb.recognition

import com.aixiaohuadb.service.MacroConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class AliasPreloaderRevalidateTest {
    @Test
    fun `revalidateCandidates rederives generated aliases from current macro names`() {
        val previous = listOf(
            ScriptAlias(1L, "换名刀2", "换名刀", AliasOrigin.GENERATED, AliasState.READY, slot = 0),
            ScriptAlias(2L, "旧文档名", "我的专属口令", AliasOrigin.USER, AliasState.READY, slot = 1),
            ScriptAlias(3L, "已删除脚本", "已删脚本", AliasOrigin.GENERATED, AliasState.READY, slot = 2),
        )
        val macros = listOf(
            MacroConfig(1L, "换名刀2", emptyList()),
            MacroConfig(2L, "换明刀1", emptyList()),
        )

        val candidates = AliasPreloader.revalidateCandidates(previous, macros)

        val generated = candidates.first { it.macroId == 1L }
        assertEquals("换名刀2", generated.sourceName)
        assertEquals("换名刀2", generated.phrase)
        assertEquals(AliasOrigin.GENERATED, generated.origin)

        val user = candidates.first { it.macroId == 2L }
        assertEquals("旧文档名", user.sourceName)
        assertEquals("我的专属口令", user.phrase)
        assertEquals(AliasOrigin.USER, user.origin)

        // 宏已不存在时保留旧候选，不做凭空派生。
        val missingMacro = candidates.first { it.macroId == 3L }
        assertEquals("已删除脚本", missingMacro.sourceName)
        assertEquals("已删脚本", missingMacro.phrase)
    }

    @Test
    fun `revalidateCandidates normalizes fullwidth digits in macro name`() {
        val previous = listOf(
            ScriptAlias(1L, "换明刀", "换明刀", AliasOrigin.GENERATED, AliasState.READY, slot = 0),
        )
        val macros = listOf(MacroConfig(1L, "换明刀１", emptyList()))

        val candidate = AliasPreloader.revalidateCandidates(previous, macros).single()

        assertEquals("换明刀１", candidate.sourceName)
        assertEquals("换明刀1", candidate.phrase)
    }
}
