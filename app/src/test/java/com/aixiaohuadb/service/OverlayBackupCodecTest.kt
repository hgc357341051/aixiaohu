package com.aixiaohuadb.service

import com.aixiaohuadb.domain.macro.Json
import com.aixiaohuadb.domain.macro.JsonValue
import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.exec.MacroKeyBindings
import com.aixiaohuadb.exec.MacroKeyTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayBackupCodecTest {

    private fun snapshot(): OverlayBackupSnapshot = OverlayBackupSnapshot(
        widgets = listOf(
            OverlayWidget("macro:1001", macroId = 1001, label = "连招", enabled = true),
            OverlayWidget("macro:1002", macroId = 1002, label = "名刀", enabled = false),
        ),
        ball = BallConfig(sizeDp = 60, alphaPercent = 80, fx = 0.02f, fy = 0.1f),
        macros = listOf(
            MacroConfig(
                macroId = 1001,
                name = "连招",
                steps = listOf(
                    ExecStep.Tap(300, 400, delayAfterMs = 120L),
                ),
                enabled = true,
            ),
            MacroConfig(
                macroId = 1002,
                name = "名刀",
                steps = listOf(ExecStep.Wait(300L)),
            ),
        ),
        keyBindings = MacroKeyBindings.EMPTY.with(MacroKeyTrigger.VOLUME_UP, 1001L),
        controlMode = ControlMode.ACCESSIBILITY,
        overlayEnabled = true,
    )

    @Test
    fun `roundtrip preserves all fields`() {
        val original = snapshot()
        val text = OverlayBackupCodec.encode(original, 123L, "test/device")
        val decoded = OverlayBackupCodec.decode(text)
        assertEquals(original, decoded)
    }

    @Test
    fun `tampered payload is rejected by checksum`() {
        val text = OverlayBackupCodec.encode(snapshot(), 123L, "test")
        val root = Json.parse(text) as JsonValue.Obj
        val payload = root["payload"] as JsonValue.Obj
        val tampered = Json.write(JsonValue.Obj(LinkedHashMap(root.fields).apply {
            put("payload", JsonValue.Obj(LinkedHashMap(payload.fields).apply {
                put("overlayEnabled", JsonValue.Bool(false))
            }))
        }))
        val error = runCatching { OverlayBackupCodec.decode(tampered) }.exceptionOrNull()
        assertTrue(error is OverlayBackupException)
        assertTrue(error!!.message!!.contains("checksum"))
    }

    @Test
    fun `wrong schema version is rejected`() {
        val text = OverlayBackupCodec.encode(snapshot(), 123L, "test")
        val root = Json.parse(text) as JsonValue.Obj
        val changed = Json.write(JsonValue.Obj(LinkedHashMap(root.fields).apply {
            put("schemaVersion", JsonValue.Num(1.0))
        }))
        val error = runCatching { OverlayBackupCodec.decode(changed) }.exceptionOrNull()
        assertTrue(error is OverlayBackupException)
        assertFalse(error!!.message!!.isBlank())
    }

    @Test
    fun `unknown fields are rejected`() {
        val text = OverlayBackupCodec.encode(snapshot(), 123L, "test")
        val root = Json.parse(text) as JsonValue.Obj
        val changed = Json.write(JsonValue.Obj(LinkedHashMap(root.fields).apply {
            put("legacy", JsonValue.Bool(true))
        }))
        val error = runCatching { OverlayBackupCodec.decode(changed) }.exceptionOrNull()
        assertTrue(error is OverlayBackupException)
        assertTrue(error!!.message!!.contains("未知字段"))
    }

    @Test
    fun `fractional schema version is rejected`() {
        val text = OverlayBackupCodec.encode(snapshot(), 123L, "test")
        val root = Json.parse(text) as JsonValue.Obj
        val changed = Json.write(JsonValue.Obj(LinkedHashMap(root.fields).apply {
            put("schemaVersion", JsonValue.Num(2.5))
        }))
        val error = runCatching { OverlayBackupCodec.decode(changed) }.exceptionOrNull()
        assertTrue(error is OverlayBackupException)
        assertTrue(error!!.message!!.contains("整数"))
    }

    @Test
    fun `widget referencing missing macro is rejected`() {
        val bad = snapshot().copy(
            widgets = listOf(OverlayWidget("macro:9999", macroId = 9999, label = "孤按钮")),
        )
        val text = OverlayBackupCodec.encode(bad, 123L, "test")
        val error = runCatching { OverlayBackupCodec.decode(text) }.exceptionOrNull()
        assertTrue(error is OverlayBackupException)
    }

    @Test
    fun `binding referencing missing macro is rejected`() {
        val bad = snapshot().copy(
            keyBindings = MacroKeyBindings.EMPTY.with(MacroKeyTrigger.VOLUME_DOWN, 9999L),
        )
        val text = OverlayBackupCodec.encode(bad, 123L, "test")
        val error = runCatching { OverlayBackupCodec.decode(text) }.exceptionOrNull()
        assertTrue(error is OverlayBackupException)
        assertTrue(error!!.message!!.contains("按键"))
    }

    @Test
    fun `duplicate macro ids are rejected`() {
        val first = snapshot().macros[0]
        val bad = snapshot().copy(macros = listOf(first, first))
        val text = OverlayBackupCodec.encode(bad, 123L, "test")
        val error = runCatching { OverlayBackupCodec.decode(text) }.exceptionOrNull()
        assertTrue(error is OverlayBackupException)
    }
}
