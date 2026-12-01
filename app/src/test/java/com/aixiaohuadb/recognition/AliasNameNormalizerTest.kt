package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.AsrConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AliasNameNormalizerTest {
    @Test
    fun `strips extension and doc name becomes candidate`() {
        assertEquals("开宝箱", AliasNameNormalizer.normalize("开宝箱.json"))
        assertEquals("开宝箱", AliasNameNormalizer.normalize("  开宝箱  "))
    }

    @Test
    fun `strips macro prefix and timestamp noise`() {
        assertEquals("换装备", AliasNameNormalizer.normalize("macro-20260101-123456-换装备"))
        assertEquals("换装备", AliasNameNormalizer.normalize("脚本_换装备_v2"))
        assertEquals("换装备", AliasNameNormalizer.normalize("宏-换装备 (1)"))
    }

    @Test
    fun `removes punctuation and normalizes fullwidth digits`() {
        assertEquals("装备1", AliasNameNormalizer.normalize("装备１！"))
    }

    @Test
    fun `rejects too short too long and numeric only names`() {
        assertNull(AliasNameNormalizer.normalize("a"))
        assertNull(AliasNameNormalizer.normalize("12345"))
        assertNull(AliasNameNormalizer.normalize("这是一个非常非常非常长的脚本名称超过限制"))
    }

    @Test
    fun `suggest picks first valid name`() {
        assertEquals("文档名", AliasNameNormalizer.suggest("x", "文档名"))
    }

    @Test
    fun `keeps inline number that distinguishes scripts`() {
        // 紧贴汉字的数字是脚本内在编号，用于区分同类脚本，必须保留
        assertEquals("换名刀2", AliasNameNormalizer.normalize("换名刀2"))
        assertEquals("换名刀1", AliasNameNormalizer.normalize("换名刀1"))
        assertEquals("换复活甲1", AliasNameNormalizer.normalize("换复活甲1"))
        assertEquals("装备1", AliasNameNormalizer.normalize("装备１"))
    }

    @Test
    fun `keeps fullwidth inline number and distinct script suffix`() {
        assertEquals("换名刀2", AliasNameNormalizer.normalize("换名刀２"))
        assertEquals("换复活甲1", AliasNameNormalizer.normalize("换复活甲1"))
    }

    @Test
    fun `still strips copy number after separator`() {
        // 带明确分隔符的才是副本序号噪声
        assertEquals("换名刀", AliasNameNormalizer.normalize("换名刀 2"))
        assertEquals("换名刀", AliasNameNormalizer.normalize("换名刀-2"))
        assertEquals("换名刀", AliasNameNormalizer.normalize("换名刀_2"))
    }
}
