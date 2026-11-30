package com.aixiaohuadb.inference.api

import com.aixiaohuadb.config.RecognitionSource

/**
 * 零训练 ASR 后端契约。
 * 与 [InferenceEngine] 分离：ASR 不需要 delegate 链，但有会话生命周期。
 * 会话只在 CMD_WINDOW 期间存在，离开指令窗必须 [cancel]。
 */
interface AsrBackend : InferenceEngine {
    val source: RecognitionSource

    /** 用当前 grammar 开启一次识别会话；未 load 时返回 failure。 */
    fun startSession(grammar: String): Result<Unit>

    /**
     * 喂入一帧 16k mono PCM（FloatArray，[-1,1]）。非会话期静默忽略。
     * 返回 true 表示后端已检测到 utterance 端点，调用方应立即 commit。
     */
    fun acceptFrame(frame: FloatArray, sampleRate: Int = 16000): Boolean

    /** 提交并取最终转写文本；未会话或空结果返回空串。调用后会话即结束。 */
    fun commit(): Result<String>

    /** 取消会话；必须幂等。 */
    fun cancel()

    fun isSessionActive(): Boolean
}
