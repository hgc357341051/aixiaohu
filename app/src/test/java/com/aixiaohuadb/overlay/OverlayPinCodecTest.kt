package com.aixiaohuadb.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPinCodecTest {

    @Test
    fun `pins combos prefs roundtrip`() {
        val pins = listOf(
            OverlayPin(
                id = "macro:1001",
                target = PinTarget.Macro,
                targetId = 1001L,
                placement = PinPlacement.Standalone,
                visible = true,
                fx = 0.5f,
                fy = 0.25f,
                sizeDp = 60,
                colorIdx = 2,
                label = "测",
                order = 3,
            ),
        )
        val combos = listOf(
            MacroCombo(7L, "连招组", listOf(ComboItem(1001L, 120L))),
        )
        val prefs = OverlayPrefs(
            masterEnabled = false,
            orbVisible = false,
            recordChipVisible = true,
            voiceChipVisible = false,
            orbFx = 0.125f,
            orbFy = 0.75f,
            migratedLegacy = true,
        )

        val decodedPins = OverlayPinCodec.decodePins(OverlayPinCodec.encodePins(pins))
        val decodedCombos = OverlayPinCodec.decodeCombos(OverlayPinCodec.encodeCombos(combos))
        val decodedPrefs = OverlayPinCodec.decodePrefs(OverlayPinCodec.encodePrefs(prefs))

        assertEquals(pins, decodedPins)
        assertEquals(combos, decodedCombos)
        assertEquals(prefs, decodedPrefs)
        assertFalse(decodedPrefs.masterEnabled)
        assertTrue(decodedPins.single().placement == PinPlacement.Standalone)
    }
}
