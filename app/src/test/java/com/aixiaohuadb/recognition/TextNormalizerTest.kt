package com.aixiaohuadb.recognition

import org.junit.Assert.assertEquals
import org.junit.Test

class TextNormalizerTest {
    @Test
    fun `normalize removes punctuation and fullwidth digits`() {
        assertEquals("12号位", TextNormalizer.normalize("１２ 号，位！"))
    }

    @Test
    fun `strip wake prefix keeps command body`() {
        assertEquals("暂停语音", TextNormalizer.stripWakePrefix("你好小胡，暂停语音"))
    }

    @Test
    fun `asr output fixes only whitelisted confusions`() {
        assertEquals("你好小胡", TextNormalizer.normalizeAsrOutput("李好小湖"))
    }
}
