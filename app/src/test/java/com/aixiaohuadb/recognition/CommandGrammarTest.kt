package com.aixiaohuadb.recognition

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandGrammarTest {
    @Test
    fun `grammar includes tokenized control wake macro and unknown`() {
        val grammar = CommandGrammar.build(
            listOf(RecognitionPhrase(0, "换名刀"), RecognitionPhrase(1, "打开装备1")),
        )

        assertTrue(grammar.startsWith("[") && grammar.endsWith("]"))
        assertTrue(grammar.contains("\"换 名 刀\""))
        assertTrue(grammar.contains("\"打 开 装 备 1\""))
        assertTrue(grammar.contains("\"暂 停 语 音\""))
        assertTrue(grammar.contains("\"你 好 小 胡\""))
        assertTrue(grammar.contains("\"[unk]\""))
        assertFalse(grammar.contains("\"换名刀\""))
    }

    @Test
    fun `grammar drops punctuation before tokenizing`() {
        val grammar = CommandGrammar.build(listOf(RecognitionPhrase(0, "说\"开始\"")))
        assertTrue(grammar.contains("\"说 开 始\""))
        assertFalse(grammar.contains("\\\""))
    }
}
