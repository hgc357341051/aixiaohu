package com.aixiaohuadb.recognition

import com.aixiaohuadb.config.AsrConfig
import com.aixiaohuadb.inference.api.AsrBackend

/** ASR 每帧推进结果；Idle 表示本帧未产生判决，调用方可回退分类器。 */
sealed interface AsrStep {
    /** 会话进行中，本帧未产生判决；不要回退分类器，避免与 ASR 双路判决。 */
    data object Idle : AsrStep

    /** 会话无法建立或提交失败，本帧可回退原分类器。 */
    data object Unavailable : AsrStep

    /** Vosk 到达端点但转写为空；用于区分“没提交”和“提交了但没识别到词”。 */
    data object Empty : AsrStep

    data class Completed(
        val intent: RecognitionIntent,
        val transcript: String,
    ) : AsrStep
}

/**
 * 纯 Kotlin ASR 会话控制器。
 *
 * 会话只在指令窗存在；grammar 变化时立即换会话；端点或超时后提交一次判决。
 */
class AsrSessionController(
    private val backend: AsrBackend,
    private val configProvider: () -> AsrConfig,
    private val contextProvider: () -> RecognitionContext,
    private val resolver: IntentResolver,
) {
    private var activeGrammar: String? = null
    private var samples = 0

    fun step(frame: FloatArray, sampleRate: Int): AsrStep {
        if (frame.isEmpty()) return AsrStep.Idle
        val config = configProvider()
        val context = contextProvider()

        if (backend.isSessionActive() && context.grammar != activeGrammar) cancel()
        if (!backend.isSessionActive()) {
            if (backend.startSession(context.grammar).isFailure) {
                cancel()
                return AsrStep.Unavailable
            }
            activeGrammar = context.grammar
            samples = 0
        }

        val endpoint = backend.acceptFrame(frame, sampleRate)
        samples += frame.size
        val minSamples = sampleRate * config.minUtteranceMs.coerceAtLeast(0) / 1000
        val maxSamples = sampleRate * config.maxUtteranceMs.coerceAtLeast(1) / 1000

        if ((!endpoint || samples < minSamples) && samples < maxSamples) return AsrStep.Idle
        return commit(context)
    }

    fun cancel() {
        backend.cancel()
        activeGrammar = null
        samples = 0
    }

    private fun commit(context: RecognitionContext): AsrStep {
        val result = backend.commit()
        cancel()
        val raw = result.getOrElse { return AsrStep.Unavailable }
        if (raw.isBlank()) return AsrStep.Empty
        val intent = resolver.resolve(raw, context.phrases)
        return AsrStep.Completed(intent, raw)
    }
}
