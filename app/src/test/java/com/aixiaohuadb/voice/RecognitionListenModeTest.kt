package com.aixiaohuadb.voice

import com.aixiaohuadb.machine.VoiceState
import com.aixiaohuadb.voice.session.VoiceSessionState
import org.junit.Assert.assertEquals
import org.junit.Test

class RecognitionListenModeTest {

    @Test
    fun `session ListeningWindow and Continuous arm ASR`() {
        assertEquals(
            RecognitionListenMode.Window,
            VoiceSessionState.ListeningWindow.toRecognitionListenMode(),
        )
        assertEquals(
            RecognitionListenMode.Continuous,
            VoiceSessionState.Continuous.toRecognitionListenMode(),
        )
    }

    @Test
    fun `Executing Paused Off IdleReady do not arm ASR`() {
        listOf(
            VoiceSessionState.Off,
            VoiceSessionState.IdleReady,
            VoiceSessionState.Executing,
            VoiceSessionState.Paused,
        ).forEach { state ->
            assertEquals(RecognitionListenMode.Idle, state.toRecognitionListenMode())
        }
    }

    @Test
    fun `session wins over legacy CMD_WINDOW`() {
        assertEquals(
            RecognitionListenMode.Continuous,
            effectiveRecognitionListenMode(
                session = VoiceSessionState.Continuous,
                legacy = VoiceState.CMD_WINDOW,
            ),
        )
    }

    @Test
    fun `legacy OR only when session Idle`() {
        assertEquals(
            RecognitionListenMode.Window,
            effectiveRecognitionListenMode(
                session = VoiceSessionState.IdleReady,
                legacy = VoiceState.CMD_WINDOW,
            ),
        )
        assertEquals(
            RecognitionListenMode.Continuous,
            effectiveRecognitionListenMode(
                session = VoiceSessionState.Off,
                legacy = VoiceState.CONTINUOUS_LISTEN,
            ),
        )
        assertEquals(
            RecognitionListenMode.Idle,
            effectiveRecognitionListenMode(
                session = VoiceSessionState.IdleReady,
                legacy = VoiceState.LISTEN,
            ),
        )
    }
}
