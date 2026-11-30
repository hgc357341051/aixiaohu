package com.aixiaohuadb.recognition

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptAliasCodecTest {
    @Test
    fun `round trip keeps every field`() {
        val list = listOf(
            ScriptAlias(1001L, "开宝箱.json", "开宝箱", AliasOrigin.GENERATED, AliasState.READY, slot = 3),
            ScriptAlias(1002L, "换装备", "换装备", AliasOrigin.USER, AliasState.SKIPPED_CONFLICT, reason = "重复"),
        )
        val decoded = ScriptAliasCodec.decode(ScriptAliasCodec.encode(list))
        assertEquals(list, decoded)
    }

    @Test
    fun `sanitize prevents record injection`() {
        val evil = ScriptAlias(1L, "a\u001E2,b", "c\u001Fd", AliasOrigin.USER, AliasState.QUEUED)
        val decoded = ScriptAliasCodec.decode(ScriptAliasCodec.encode(listOf(evil)))
        assertEquals(1, decoded.size)
        assertEquals(1L, decoded.first().macroId)
    }

    @Test
    fun `malformed records are dropped`() {
        val decoded = ScriptAliasCodec.decode("bad|record;;1,a,b,USER,QUEUED,,0")
        assertEquals(0, decoded.size)
    }
}
