package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.Json
import com.aixiaohuadb.domain.macro.JsonValue
import com.aixiaohuadb.domain.macro.MacroDocument
import com.aixiaohuadb.domain.macro.MacroStep
import com.aixiaohuadb.domain.macro.ScreenSpec
import com.aixiaohuadb.exec.MacroKeyBindings
import com.aixiaohuadb.exec.MacroKeyTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroTransferCodecTest {
    private fun doc(id: String = "1001") = MacroDocument(
        id = id,
        name = "连招",
        createdAt = 10L,
        updatedAt = 20L,
        enabled = false,
        screen = ScreenSpec(1080, 2340, 0),
        steps = listOf(
            MacroStep.Tap(id = "tap1", x = 0.2f, y = 0.3f, delayBeforeMs = 120L),
            MacroStep.Wait(id = "wait1", waitMs = 300L, delayBeforeMs = 90L),
        ),
    )

    private fun bindings() = MacroKeyBindings.EMPTY.with(MacroKeyTrigger.VOLUME_UP, 1001L)

    @Test
    fun `roundtrip preserves macro and macro level bindings`() {
        val text = MacroTransferCodec.encode(listOf(doc()), bindings(), 123L, "test/device")
        val decoded = MacroTransferCodec.decode(text)
        assertEquals(listOf(doc()), decoded.macros)
        assertEquals(bindings(), decoded.keyBindings)
    }

    @Test
    fun `tampered checksum is rejected`() {
        val text = MacroTransferCodec.encode(listOf(doc()), bindings(), 123L, "test")
        val root = Json.parse(text) as JsonValue.Obj
        val changed = Json.write(JsonValue.Obj(LinkedHashMap(root.fields).apply {
            put("checksum", JsonValue.Str("bad"))
        }))
        val error = runCatching { MacroTransferCodec.decode(changed) }.exceptionOrNull()
        assertTrue(error is MacroTransferException)
        assertTrue(error!!.message!!.contains("checksum"))
    }

    @Test
    fun `binding to macro outside bundle is rejected`() {
        val badBindings = bindings().with(MacroKeyTrigger.DOUBLE_CLICK, 2002L)
        val text = MacroTransferCodec.encode(listOf(doc()), badBindings, 123L, "test")
        val error = runCatching { MacroTransferCodec.decode(text) }.exceptionOrNull()
        assertTrue(error is MacroTransferException)
        assertTrue(error!!.message!!.contains("包外宏"))
    }

    @Test
    fun `unknown field is rejected`() {
        val text = MacroTransferCodec.encode(listOf(doc()), bindings(), 123L, "test")
        val root = Json.parse(text) as JsonValue.Obj
        val changed = Json.write(JsonValue.Obj(LinkedHashMap(root.fields).apply {
            put("legacy", JsonValue.Bool(true))
        }))
        val error = runCatching { MacroTransferCodec.decode(changed) }.exceptionOrNull()
        assertTrue(error is MacroTransferException)
        assertTrue(error!!.message!!.contains("未知字段"))
    }

    @Test
    fun `wrong schema version is rejected`() {
        val text = MacroTransferCodec.encode(listOf(doc()), bindings(), 123L, "test")
        val root = Json.parse(text) as JsonValue.Obj
        val changed = Json.write(JsonValue.Obj(LinkedHashMap(root.fields).apply {
            put("schemaVersion", JsonValue.Num(99.0))
        }))
        assertTrue(runCatching { MacroTransferCodec.decode(changed) }.isFailure)
    }
}
