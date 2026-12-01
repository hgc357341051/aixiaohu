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
    fun `rederived alias for disabled macro stays skipped without slot`() {
        val previous = listOf(
            ScriptAlias(1L, "换名刀2", "换名刀", AliasOrigin.GENERATED, AliasState.READY, slot = 3),
        )
        val macros = listOf(MacroConfig(1L, "换名刀2", emptyList(), enabled = false))
        val candidates = AliasPreloader.revalidateCandidates(previous, macros)
        val planned = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = candidates,
                enabled = macros.associate { it.macroId to it.enabled },
                occupiedSlots = emptySet(),
                previous = previous,
            ),
        )
        val alias = planned.single()
        // 即便短语被重派生为正确值，停用宏也绝不能进入 READY 或占用槽位。
        assertEquals("换名刀2", alias.phrase)
        assertEquals(AliasState.SKIPPED_DISABLED, alias.state)
        assertEquals(-1, alias.slot)
    }

    @Test
    fun `rederivation through revalidateCandidates clears conflict with user alias`() {
        val stale = ScriptAlias(1L, "换名刀2", "换名刀", AliasOrigin.GENERATED, AliasState.SKIPPED_CONFLICT, slot = -1)
        val user = ScriptAlias(2L, "旧文档名", "换名刀", AliasOrigin.USER, AliasState.READY, slot = 2)
        val previous = listOf(stale, user)
        val macros = listOf(
            MacroConfig(1L, "换名刀2", emptyList()),
            MacroConfig(2L, "换明刀1", emptyList()), // USER 宏改名，但用户口令必须保留
        )

        val candidates = AliasPreloader.revalidateCandidates(previous, macros)
        val planned = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = candidates,
                enabled = mapOf(1L to true, 2L to true),
                occupiedSlots = emptySet(),
                previous = previous,
            ),
        )

        val generated = planned.first { it.macroId == 1L }
        assertEquals("换名刀2", generated.phrase)
        assertEquals(AliasState.READY, generated.state)
        val preservedUser = planned.first { it.macroId == 2L }
        assertEquals("换名刀", preservedUser.phrase)
        assertEquals(AliasState.READY, preservedUser.state)
        assertEquals(2, preservedUser.slot)
        assertEquals(2, planned.count { it.state == AliasState.READY })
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
