package com.aixiaohuadb.ui.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportTest {

    @Test
    fun `healthy snapshot has no issues`() {
        val snapshot = snapshot()

        assertTrue(snapshot.healthy)
        assertTrue(snapshot.issues().isEmpty())
    }

    @Test
    fun `overlay permission revoked suppresses duplicate service issue`() {
        val issues = snapshot(overlayGranted = false, overlayServiceRunning = false).issues()

        assertEquals(listOf("overlay_permission"), issues.map { it.id })
        assertEquals(DiagnosticAction.OPEN_OVERLAY_SETTINGS, issues.single().action)
    }

    @Test
    fun `accessibility revoked reports one repair action`() {
        val issues = snapshot(accessibilityGranted = false).issues()

        assertEquals(listOf("accessibility"), issues.map { it.id })
        assertEquals(DiagnosticAction.OPEN_ACCESSIBILITY_SETTINGS, issues.single().action)
    }

    @Test
    fun `service killed only matters when overlay enabled`() {
        val killed = snapshot(overlayServiceRunning = false).issues()

        assertEquals(listOf("overlay_service"), killed.map { it.id })
        assertEquals(DiagnosticAction.RESTART_OVERLAY_SERVICE, killed.single().action)
        assertTrue(snapshot(overlayEnabled = false, overlayServiceRunning = false).issues().isEmpty())
    }

    @Test
    fun `battery and microphone issues are conditional`() {
        val both = snapshot(batteryIgnored = false, voiceState = "RUNNING", micGranted = false).issues()

        assertEquals(listOf("battery", "microphone"), both.map { it.id })
        assertEquals(listOf("battery"), snapshot(batteryIgnored = false).issues().map { it.id })
        assertTrue(snapshot(voiceState = "DISABLED", micGranted = false).issues().isEmpty())
    }

    @Test
    fun `adb disconnect reports endpoint and bridge hint`() {
        val issues = snapshot(
            adbConnected = false,
            adbPhase = "ERROR",
            adbBridgeMessage = "心跳超时",
        ).issues()

        assertEquals(listOf("adb_disconnected"), issues.map { it.id })
        assertTrue(issues.single().detail.contains("192.168.1.5:5555"))
        assertTrue(issues.single().detail.contains("心跳超时"))
    }

    @Test
    fun `adb issue disappears when reconnect is not desired`() {
        assertTrue(
            snapshot(
                adbDesired = false,
                adbConnected = false,
                adbPhase = "OFF",
                adbBridgeMessage = null,
            ).issues().isEmpty(),
        )
    }

    @Test
    fun `bridge warning still surfaces while adb reports connected`() {
        val issues = snapshot(adbConnected = true, adbBridgeMessage = "原始 shell 被策略禁用").issues()

        assertEquals(listOf("adb_bridge"), issues.map { it.id })
        assertEquals(DiagnosticAction.OPEN_ADB, issues.single().action)
    }

    private fun snapshot(
        overlayGranted: Boolean = true,
        accessibilityGranted: Boolean = true,
        overlayEnabled: Boolean = true,
        overlayServiceRunning: Boolean = true,
        micGranted: Boolean = true,
        batteryIgnored: Boolean = true,
        voiceState: String = "DISABLED",
        adbPhase: String = "CONNECTED",
        adbConnected: Boolean = true,
        adbDesired: Boolean = true,
        adbEndpoint: String? = "192.168.1.5:5555",
        adbBridgeMessage: String? = null,
    ): DiagnosticSnapshot = DiagnosticSnapshot(
        overlayGranted = overlayGranted,
        accessibilityGranted = accessibilityGranted,
        overlayEnabled = overlayEnabled,
        overlayServiceRunning = overlayServiceRunning,
        micGranted = micGranted,
        batteryIgnored = batteryIgnored,
        voiceState = voiceState,
        adbPhase = adbPhase,
        adbConnected = adbConnected,
        adbDesired = adbDesired,
        adbEndpoint = adbEndpoint,
        adbBridgeMessage = adbBridgeMessage,
    )
}
