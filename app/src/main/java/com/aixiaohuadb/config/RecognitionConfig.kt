package com.aixiaohuadb.config

/** 指令识别来源：原分类头（Demo/TFLite）或 Vosk Grammar ASR。 */
enum class RecognitionSource { CLASSIFIER, VOSK }

/** ASR 工作模式：OFF 完全不启用；COMMAND_ONLY 仅在指令窗内启用。 */
enum class AsrMode { OFF, COMMAND_ONLY }

/** 零训练 ASR 配置。纯 Kotlin，便于 JVM 单测。 */
data class AsrConfig(
    val mode: AsrMode = AsrMode.COMMAND_ONLY,
    val modelDirName: String = "vosk-model-small-cn-0.22",
    val sampleRate: Int = 16000,
    val minScore: Float = 0.60f,
    val fuzzyEnabled: Boolean = true,
    val maxEditDistance: Int = 1,
    /** 短于此时长不提交，避免唤醒尾音被当指令。 */
    val minUtteranceMs: Int = 350,
    /** 超过此时长强制提交，避免长语音占死指令窗。 */
    val maxUtteranceMs: Int = 2600,
)

data class RecognitionConfig(
    /**
     * 产品默认 Vosk Grammar ASR。分类头（Demo/TFLite）仅 debug；
     * 未安装模型时由开听入口硬阻断并引导下载，不再静默回退分类头。
     */
    val source: RecognitionSource = RecognitionSource.VOSK,
    val asr: AsrConfig = AsrConfig(),
)
