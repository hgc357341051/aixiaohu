package com.aixiaohuadb.domain

import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.inference.api.ControlWord

/** 最近一次真实判决的指标快照，供调试页与诊断使用。 */
data class VoiceMetrics(
    val coarse: Float = 0f,
    val fine: Float = 0f,
    val commandId: Int? = null,
    val commandScore: Float = 0f,
    val control: ControlWord = ControlWord.C0_NONE,
    val controlScore: Float = 0f,
    val speakerSim: Float = 0f,
    val lastUpdateMs: Long = 0L,
    val audioCapturing: Boolean = false,
    val modelVersion: String = "demo-1.0.0",
    val adbConnected: Boolean = false,
    val recognitionSource: RecognitionSource = RecognitionSource.CLASSIFIER,
    val asrScore: Float = 0f,
)

/**
 * 主页面真正关心的低频运行时快照。
 *
 * VoiceMetrics 每帧/每判决都会变（coarse/fine/lastUpdateMs 等），不能直接合进主 UiState，
 * 否则作战台等页面会高频重组、看起来像“抖动”。只有这三项变化才需要主页面重组。
 */
data class VoiceRuntimeSnapshot(
    val audioCapturing: Boolean = false,
    val modelVersion: String = "demo-1.0.0",
    val adbConnected: Boolean = false,
)

fun VoiceMetrics.runtimeSnapshot(): VoiceRuntimeSnapshot = VoiceRuntimeSnapshot(
    audioCapturing = audioCapturing,
    modelVersion = modelVersion,
    adbConnected = adbConnected,
)
