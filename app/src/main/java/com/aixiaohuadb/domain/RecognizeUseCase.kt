package com.aixiaohuadb.domain

import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.inference.api.ActionLabel
import com.aixiaohuadb.inference.api.CommandClassifier
import com.aixiaohuadb.inference.api.CommandResult
import com.aixiaohuadb.inference.api.ControlClassifier
import com.aixiaohuadb.inference.api.ControlWord
import com.aixiaohuadb.inference.api.ObjectLabel
import com.aixiaohuadb.inference.api.SpeakerVerifier
import com.aixiaohuadb.recognition.RecognitionIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 指令窗内控制头优先判决，其次 ACTION×OBJECT 指令分类，最后声纹复核 */
class RecognizeUseCase(
    private val controlProvider: () -> ControlClassifier,
    private val commandProvider: () -> CommandClassifier,
    private val speakerProvider: () -> SpeakerVerifier,
    private val configProvider: () -> AppConfig,
) {
    data class RecognizeOutcome(
        val control: ControlWord,
        val controlScore: Float,
        val command: CommandResult?,
        val similarity: Float,
        val speakerOk: Boolean,
        val speakerEnabled: Boolean,
        val source: RecognitionSource = RecognitionSource.CLASSIFIER,
        val asrScore: Float = 0f,
    )

    suspend fun evaluate(features: FloatArray): RecognizeOutcome = withContext(Dispatchers.Default) {
        val config = configProvider()
        val offset = config.thresholdOffset
        val controlResult = controlProvider().classify(features)
        val controlHit = controlResult.score >= config.decode.tauCtrl + offset &&
            controlResult.control != ControlWord.C0_NONE
        val commandResult = if (controlHit) null else commandProvider().classify(features)
        val speaker = speakerProvider()
        val useSpeaker = config.speaker.enabled && speaker.hasTemplate()
        val verify = if (useSpeaker) {
            speaker.verify(features, config.decode.tauSpkCmd + offset)
        } else {
            null
        }
        RecognizeOutcome(
            control = if (controlHit) controlResult.control else ControlWord.C0_NONE,
            controlScore = controlResult.score,
            command = commandResult,
            similarity = verify?.similarity ?: 0f,
            speakerOk = verify?.passed ?: true,
            speakerEnabled = useSpeaker,
        )
    }

    /** ASR 命中的语义直接映射为控制词或宏槽位；声纹门控与分类器路径保持一致。 */
    suspend fun evaluateAsr(
        intent: RecognitionIntent,
        features: FloatArray,
    ): RecognizeOutcome = withContext(Dispatchers.Default) {
        val config = configProvider()
        val offset = config.thresholdOffset
        val speaker = speakerProvider()
        val useSpeaker = config.speaker.enabled && speaker.hasTemplate()
        val verify = if (useSpeaker) {
            speaker.verify(features, config.decode.tauSpkCmd + offset)
        } else {
            null
        }

        val (control, controlScore, command, asrScore) = when (intent) {
            is RecognitionIntent.Control -> Quadruple(intent.word, intent.score, null, intent.score)
            is RecognitionIntent.Macro -> Quadruple(
                ControlWord.C0_NONE,
                0f,
                CommandResult(ActionLabel.A2_NONE, ObjectLabel.OTHER, intent.slot, intent.score),
                intent.score,
            )
            RecognitionIntent.Unknown -> Quadruple(ControlWord.C0_NONE, 0f, null, 0f)
        }

        RecognizeOutcome(
            control = control,
            controlScore = controlScore,
            command = command,
            similarity = verify?.similarity ?: 0f,
            speakerOk = verify?.passed ?: true,
            speakerEnabled = useSpeaker,
            source = RecognitionSource.VOSK,
            asrScore = asrScore,
        )
    }

    private data class Quadruple<out A, out B, out C, out D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )
}
