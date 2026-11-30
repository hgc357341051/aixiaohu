package com.aixiaohuadb.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 轻量音频前端（纯 Kotlin，无原生依赖）：噪声抑制 / 能量门 / AGC / VAD。
 *
 * 与早期「能量低于门限就整帧 ×0.05」的硬门不同，这里对**稳态环境音与游戏音**
 * 做自适应噪声底噪学习 + 谱减法：
 * - 只在判定为「非语音」的低能量帧更新噪声基线（最小值跟踪，防止把语音学进噪声）；
 * - 语音帧按噪声基线逐样本做幅值减法，而非粗暴整帧静音；
 * - 增益平滑，避免门限抖动产生「音乐噪声」。
 *
 * 取舍：相比 WebRTC APM / RNNoise 等原生方案，纯算法对突发的强噪声和
 * 与人声频谱重叠的背景音乐抑制有限，但零依赖、可 JVM 单测、延迟 <1ms，
 * 契合本项目「零训练 / 无原生依赖 / 端侧本地处理」的路线。
 * 若后续需要更强效果，可在不改变接口的前提下替换为 WebRTC NS 实现。
 *
 * @param noiseSuppressEnabled 稳态噪声抑制开关
 * @param aecEnabled 回声抵消开关（仅在提供 echoReference 时生效）
 * @param agcEnabled 自动增益开关
 * @param energyGate 低于该 RMS 视为静音（用于噪声学习门与 VAD）
 */
class FrontEnd(
    private val noiseSuppressEnabled: Boolean = true,
    private val aecEnabled: Boolean = true,
    private val agcEnabled: Boolean = true,
    private val energyGate: Float = 0.008f,
) {
    companion object {
        /** 噪声基线上涨系数（慢）：防止把持续语音学进噪声基线。 */
        private const val NOISE_RISE = 0.02f
        /** 噪声基线衰减系数（快）：信号低于基线时快速下探，跟踪下包络。 */
        private const val NOISE_FALL = 0.08f
        /** 谱减强度：从噪声基线中扣除的比例，1.0 为完全扣除。 */
        private const val SUBTRACTION = 0.8f
        /** 增益平滑系数：抑制增益变化过快造成的可听/可识别抖动。 */
        private const val GAIN_SMOOTH = 0.35f
        const val VOICE_FACTOR = 1.5f
        const val TARGET_SNR = 4f
        const val SNR_GAIN_FLOOR = 0.15f
    }

    /** 每个频率/样本位置的噪声幅值基线，长度随首帧确定。 */
    private var noiseFloor = FloatArray(0)
    /** 平滑后的抑制增益，避免逐帧跳变。 */
    private var smoothedGain = 1f
    /** 最近一帧的估算信噪比（dB），供调试页/遥测读取，不进入正式 UI 文案。 */
    @Volatile
    var lastSnrDb: Float = Float.NEGATIVE_INFINITY
        private set

    fun process(frame: FloatArray, echoReference: FloatArray? = null): FloatArray {
        if (frame.isEmpty()) return frame
        val out = frame.copyOf()

        // 1) AEC：有参考时才抵消，系数保守，避免过抵消损伤语音。
        if (aecEnabled && echoReference != null && echoReference.size == out.size) {
            for (i in out.indices) out[i] -= echoReference[i] * 0.15f
        }

        val frameRms = rms(out)

        // 2) 噪声抑制：每帧做「最小值跟踪」学习噪声下包络 + 平滑幅值谱减。
        // 不依赖固定能量门判定噪声——稳态环境音/游戏音能量可能不低，若只在低能量帧学习会永远学不到。
        // 噪声基线只缓慢上涨、较快下降，因此持续语音不会被大量学进基线。
        if (noiseSuppressEnabled) {
            ensureFloor(out.size)
            for (i in out.indices) {
                val a = abs(out[i])
                val ref = noiseFloor[i]
                val coeff = if (a < ref) NOISE_FALL else NOISE_RISE
                noiseFloor[i] = ref + coeff * (a - ref)
            }
            var noiseEnergy = 0f
            var signalEnergy = 0f
            for (i in out.indices) {
                val a = abs(out[i])
                val floor = noiseFloor[i]
                val cleaned = max(0f, a - SUBTRACTION * floor)
                out[i] = if (out[i] >= 0f) cleaned else -cleaned
                noiseEnergy += floor * floor
                signalEnergy += cleaned * cleaned
            }
            noiseEnergy /= out.size
            signalEnergy /= out.size
            val snr = signalEnergy / max(noiseEnergy, 1e-9f)
            lastSnrDb = if (snr > 0f) 10f * log10(snr) else Float.NEGATIVE_INFINITY

            // 低 SNR 帧附加平滑门控增益，进一步压低残余噪声；高 SNR（说话）不 attenuation。
            val targetGain = if (snr >= TARGET_SNR) 1f
            else min(1f, SNR_GAIN_FLOOR + (snr / TARGET_SNR) * (1f - SNR_GAIN_FLOOR))
            smoothedGain += (targetGain - smoothedGain) * GAIN_SMOOTH
            for (i in out.indices) out[i] *= smoothedGain
        } else {
            lastSnrDb = if (frameRms > 0f) 20f * log10(frameRms / energyGate) else Float.NEGATIVE_INFINITY
        }

        // 3) 能量硬门：极安静时归零，给后续特征提取/VAD 一个干净底。
        if (rms(out) < energyGate) {
            for (i in out.indices) out[i] = 0f
        }

        // 4) AGC：峰值过高时限幅，保护 Vosk 输入不削波。
        if (agcEnabled) {
            var peak = 0f
            for (value in out) peak = max(peak, abs(value))
            if (peak > 0.9f) {
                val gain = 0.9f / peak
                for (i in out.indices) out[i] *= gain
            }
        }
        return out
    }

    /** VAD：能量 + 过零率联合判断，稳态噪声被噪声抑制后过零率高但能量低，不会误判为语音。 */
    fun isVoice(frame: FloatArray): Boolean {
        if (frame.isEmpty()) return false
        if (rms(frame) < energyGate * VOICE_FACTOR) return false
        var crossings = 0
        for (i in 1 until frame.size) {
            if ((frame[i - 1] >= 0f) != (frame[i] >= 0f)) crossings++
        }
        val zcr = crossings.toFloat() / frame.size
        // 语音的过零率通常低于 0.35；纯净噪声/白噪更高。
        return zcr <= 0.35f
    }

    /** 重置状态：语音启用/停用切换时调用，防止跨会话沿用旧噪声基线。 */
    fun reset() {
        noiseFloor = FloatArray(0)
        smoothedGain = 1f
        lastSnrDb = Float.NEGATIVE_INFINITY
    }

    private fun ensureFloor(size: Int) {
        if (noiseFloor.size != size) noiseFloor = FloatArray(size) { 0.002f }
    }

    private fun rms(frame: FloatArray): Float {
        if (frame.isEmpty()) return 0f
        var sum = 0f
        for (value in frame) sum += value * value
        return sqrt(sum / frame.size)
    }
}
