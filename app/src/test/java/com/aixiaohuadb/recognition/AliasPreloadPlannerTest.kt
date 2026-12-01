package com.aixiaohuadb.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AliasPreloadPlannerTest {
    private fun candidate(id: Long, name: String, origin: AliasOrigin = AliasOrigin.GENERATED) =
        AliasCandidate(id, name, AliasNameNormalizer.normalize(name).orEmpty(), origin)

    @Test
    fun `disabled macro is skipped`() {
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(candidate(1L, "开宝箱")),
                enabled = mapOf(1L to false),
                occupiedSlots = emptySet(),
            ),
        )
        assertEquals(AliasState.SKIPPED_DISABLED, result.first().state)
        assertEquals(-1, result.first().slot)
    }

    @Test
    fun `normal candidate gets unique slot`() {
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(candidate(1L, "开宝箱"), candidate(2L, "换装备")),
                enabled = mapOf(1L to true, 2L to true),
                occupiedSlots = setOf(0),
            ),
        )
        assertEquals(listOf(AliasState.READY, AliasState.READY), result.map { it.state })
        assertEquals(2, result.map { it.slot }.toSet().size)
        assertFalse(result.any { it.slot == 0 })
        assertTrue(result.all { it.slot in 0..13 && it.slot != 14 })
    }

    @Test
    fun `reserved phrase is skipped even if enabled`() {
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(candidate(1L, "暂停语音")),
                enabled = mapOf(1L to true),
                occupiedSlots = emptySet(),
            ),
        )
        assertEquals(AliasState.SKIPPED_CONFLICT, result.first().state)
    }

    @Test
    fun `duplicate phrase second is skipped`() {
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(candidate(1L, "开宝箱"), candidate(2L, "开宝箱")),
                enabled = mapOf(1L to true, 2L to true),
                occupiedSlots = emptySet(),
            ),
        )
        assertEquals(AliasState.READY, result[0].state)
        assertEquals(AliasState.SKIPPED_CONFLICT, result[1].state)
    }

    @Test
    fun `previous ready alias keeps its slot`() {
        val old = ScriptAlias(1L, "开宝箱", "开宝箱", AliasOrigin.GENERATED, AliasState.READY, slot = 5)
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(candidate(1L, "开宝箱")),
                enabled = mapOf(1L to true),
                occupiedSlots = emptySet(),
                previous = listOf(old),
            ),
        )
        assertEquals(5, result.first().slot)
    }

    @Test
    fun `all slots occupied yields failed`() {
        val occupied = (0..13).toSet()
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(candidate(1L, "开宝箱")),
                enabled = mapOf(1L to true),
                occupiedSlots = occupied,
            ),
        )
        assertEquals(AliasState.FAILED, result.first().state)
    }

    @Test
    fun `regenerated phrase replaces stale one and clears conflict`() {
        // 回归：旧 GENERATED 别名因数字被误删而写成「换名刀」并与 USER 别名冲突；
        // 重派生为当前宏名「换名刀2」后应恢复 READY，且不再撞词。
        val stale = ScriptAlias(2L, "换名刀2", "换名刀", AliasOrigin.GENERATED, AliasState.SKIPPED_CONFLICT, slot = -1)
        val userAlias = ScriptAlias(3L, "Red2Script", "换名刀", AliasOrigin.USER, AliasState.READY, slot = 1)
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(
                    AliasCandidate(2L, "换名刀2", "换名刀", AliasOrigin.GENERATED),
                    AliasCandidate(3L, "Red2Script", "换名刀", AliasOrigin.USER),
                ),
                enabled = mapOf(2L to true, 3L to true),
                occupiedSlots = emptySet(),
                previous = listOf(stale, userAlias),
            ),
        )
        val regenerated = result.first { it.macroId == 2L }
        assertEquals(AliasState.READY, regenerated.state)
        assertEquals("换名刀2", regenerated.phrase)
        val preservedUser = result.first { it.macroId == 3L }
        assertEquals(AliasState.READY, preservedUser.state)
        assertEquals("换名刀", preservedUser.phrase)
        assertEquals(1, preservedUser.slot)
        // 两条短语不同，不再冲突
        assertEquals(2, result.count { it.state == AliasState.READY })
    }

    @Test
    fun `generated candidate rederives stale phrase but keeps previous slot`() {
        val old = ScriptAlias(1L, "换名刀2", "换名刀", AliasOrigin.GENERATED, AliasState.SKIPPED_CONFLICT, slot = 5)
        val ready = ScriptAlias(2L, "换复活甲１", "换复活甲", AliasOrigin.GENERATED, AliasState.READY, slot = 7)
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(
                    AliasCandidate(1L, "换名刀2", "换名刀", AliasOrigin.GENERATED),
                    AliasCandidate(2L, "换复活甲１", "换复活甲", AliasOrigin.GENERATED),
                ),
                enabled = mapOf(1L to true, 2L to true),
                occupiedSlots = emptySet(),
                previous = listOf(old, ready),
            ),
        )
        val regenerated = result.first { it.macroId == 1L }
        assertEquals(AliasState.READY, regenerated.state)
        assertEquals("换名刀2", regenerated.phrase)
        assertEquals(5, regenerated.slot)
        val fullwidth = result.first { it.macroId == 2L }
        assertEquals("换复活甲1", fullwidth.phrase)
        assertEquals(7, fullwidth.slot)
    }

    @Test
    fun `user phrase is never overwritten by source name`() {
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(AliasCandidate(1L, "换名刀2", "我的专属口令", AliasOrigin.USER)),
                enabled = mapOf(1L to true),
                occupiedSlots = emptySet(),
            ),
        )
        assertEquals(AliasState.READY, result.first().state)
        assertEquals("我的专属口令", result.first().phrase)
    }

    @Test
    fun `generated alias falls back to candidate phrase when source name is unnormalizable`() {
        // sourceName 过短无法归一化时，必须回退复用已有 phrase，不能把指令词清空。
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(AliasCandidate(1L, "x", "手动保留词", AliasOrigin.GENERATED)),
                enabled = mapOf(1L to true),
                occupiedSlots = emptySet(),
            ),
        )
        assertEquals(AliasState.READY, result.first().state)
        assertEquals("手动保留词", result.first().phrase)
    }

    @Test
    fun `generated alias with blank fallback phrase is skipped invalid`() {
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(AliasCandidate(1L, "x", "", AliasOrigin.GENERATED)),
                enabled = mapOf(1L to true),
                occupiedSlots = emptySet(),
            ),
        )
        assertEquals(AliasState.SKIPPED_INVALID, result.first().state)
        assertEquals(-1, result.first().slot)
    }

    @Test
    fun `disabled macro alias becomes skipped and loses slot`() {
        val old = ScriptAlias(1L, "换名刀2", "换名刀2", AliasOrigin.GENERATED, AliasState.READY, slot = 0)
        val result = AliasPreloadPlanner.plan(
            PreloadInput(
                candidates = listOf(candidate(1L, "换名刀2")),
                enabled = mapOf(1L to false),
                occupiedSlots = emptySet(),
                previous = listOf(old),
            ),
        )
        assertEquals(AliasState.SKIPPED_DISABLED, result.first().state)
        assertEquals(-1, result.first().slot)
    }
}
