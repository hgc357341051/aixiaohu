package com.aixiaohuadb.domain

import com.aixiaohuadb.audio.AudioCapture
import com.aixiaohuadb.audio.FeatureExtractor
import com.aixiaohuadb.audio.FeatureWindow
import com.aixiaohuadb.audio.FrontEnd
import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.inference.api.AsrBackend
import com.aixiaohuadb.inference.api.ControlWord
import com.aixiaohuadb.machine.VoiceEvent
import com.aixiaohuadb.machine.VoiceStateMachine
import com.aixiaohuadb.macro.MacroBindingStore
import com.aixiaohuadb.macro.VoiceMacroBinding
import com.aixiaohuadb.recognition.AliasOrigin
import com.aixiaohuadb.recognition.AsrSessionController
import com.aixiaohuadb.recognition.AsrStep
import com.aixiaohuadb.recognition.CommandGrammar
import com.aixiaohuadb.recognition.IntentResolver
import com.aixiaohuadb.recognition.RecognitionContext
import com.aixiaohuadb.recognition.RecognitionPhrase
import com.aixiaohuadb.recognition.ScriptAliasStore
import com.aixiaohuadb.voice.RecognitionListenMode
import com.aixiaohuadb.voice.VoicePipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.sqrt

/** 判定“用户已开口”的帧 RMS 下限：远高于静音底噪(≈0.0005)，远低于正常说话(≈0.06)。 */
private const val ASR_VOICE_START_RMS = 0.012f

/** 持续监听下两次判决之间的重新武装间隔，避免同一句话/回声被连续消费。 */
private const val CONTINUOUS_REARM_GATE_MS = 700L

/**
 * 音频帧到识别/会话事件的真实闭环：前端、特征、窗口、判决、事件上报。
 *
 * 听窗武装读 [listenMode]（产品面 VoiceSessionMachine）；遗留 [stateMachine]
 * 仅接收唤醒/控制/拒识等事件，以及会话未接手时的 CommandDetected 回退。
 */
class RecognitionPipeline(
    private val audioCapture: AudioCapture,
    private val frontEnd: FrontEnd,
    private val featureExtractor: FeatureExtractor,
    private val wakeUseCase: WakeUseCase,
    private val recognizeUseCase: RecognizeUseCase,
    private val stateMachine: VoiceStateMachine,
    private val configProvider: () -> AppConfig,
    private val onMetrics: (VoiceMetrics) -> Unit,
    private val bindingStore: MacroBindingStore? = null,
    private val asrBackend: AsrBackend? = null,
    private val aliasStore: ScriptAliasStore? = null,
    private val onRecognitionEvent: (String, String) -> Unit = { _, _ -> Unit },
    /**
     * 产品面：ASR/分类命中已绑定宏时回调。返回 true 表示会话机已接手执行
     *（Listening/Continuous → MacroHit）；false 时回退旧机 [VoiceEvent.CommandDetected]。
     */
    private val onMacroHit: suspend (macroId: Long, phrase: String) -> Boolean = { _, _ -> false },
    /**
     * 产品听窗模式（会话机优先）。Idle 时 CLASSIFIER 仍可走遗留唤醒环。
     */
    private val listenMode: () -> RecognitionListenMode = { RecognitionListenMode.Idle },
    /**
     * 产品面控制词（暂停/继续/退出）。返回 true 表示已由会话协调器处理。
     */
    private val onControlWord: suspend (ControlWord) -> Boolean = { false },
) : VoicePipeline {
    private val wakeWindow = FeatureWindow(400)
    private val cmdWindow = FeatureWindow(1280)
    private val spkWindow = FeatureWindow(192)

    private val asrController: AsrSessionController? = asrBackend?.let { backend ->
        AsrSessionController(
            backend = backend,
            configProvider = { configProvider().recognition.asr },
            contextProvider = { recognitionContext(configProvider()) },
            resolver = IntentResolver { configProvider().recognition.asr },
        )
    }

    private var job: Job? = null
    private var frameCounter = 0L
    private var wakeHits = 0
    private var lastRejectMs = 0L
    /** 每个 CMD_WINDOW 只允许一次 ASR 判决，空转写也算判决，避免同一句话被重复提交。 */
    private var asrDecisionTaken = false
    /** 是否已检测到用户发声并启动 Vosk 会话；前导静音期不启动，避免端点超时在开口前提交空转写。 */
    private var asrStarted = false
    /** 指令窗内送入 Vosk 的真实音频能量峰值；只上报标量，不上报音频或转写内容。 */
    private var cmdPeakRms = 0f
    private var cmdAudioReported = false
    /** 持续监听判决后的重新武装时间；到期前不再启动新 ASR 会话。 */
    private var continuousGateUntilMs = 0L

    /** 仅由 VoiceLifecycleController 调用 */
    override fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            audioCapture.frames.collect { frame ->
                try {
                    processFrame(frame)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    stateMachine.send(VoiceEvent.Error(t))
                }
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        asrDecisionTaken = false
        asrStarted = false
        cmdPeakRms = 0f
        cmdAudioReported = false
        continuousGateUntilMs = 0L
        frontEnd.reset()
        cancelRecognitionSession()
    }

    override fun reset() {
        wakeWindow.reset()
        cmdWindow.reset()
        spkWindow.reset()
        wakeHits = 0
        frameCounter = 0
        lastRejectMs = 0
        asrDecisionTaken = false
        asrStarted = false
        cmdPeakRms = 0f
        cmdAudioReported = false
        continuousGateUntilMs = 0L
        frontEnd.reset()
        cancelRecognitionSession()
    }

    override fun cancelRecognitionSession() {
        asrController?.cancel()
    }

    private suspend fun processFrame(frame: FloatArray) = withContext(Dispatchers.Default) {
        val config = configProvider()
        val processed = frontEnd.process(frame)
        val mel = featureExtractor.extract(processed)

        wakeWindow.push(mel)
        cmdWindow.push(mel)
        spkWindow.push(mel)

        frameCounter++
        val now = System.currentTimeMillis()
        val strideFrames = (config.feature.wakeStrideMs / config.feature.winMs).coerceAtLeast(1)
        val mode = listenMode()
        // ASR 需要连续 PCM 流：指令窗/持续监听态内逐帧喂送，不能套用唤醒检测的 wakeStrideMs 降频。
        val commandListening = mode == RecognitionListenMode.Window ||
            mode == RecognitionListenMode.Continuous
        val asrStreaming = commandListening && asrEnabled(config)
        if (!asrStreaming && frameCounter % strideFrames.toLong() != 0L) return@withContext

        when (mode) {
            RecognitionListenMode.Idle -> {
                // 产品 Vosk：听窗由会话机武装；此处仅上报指标。
                // CLASSIFIER/debug：仍走遗留唤醒环（写入 quarantined VoiceStateMachine）。
                if (config.recognition.source == RecognitionSource.VOSK) {
                    onMetrics(
                        VoiceMetrics(
                            lastUpdateMs = now,
                            audioCapturing = audioCapture.isCapturing,
                            recognitionSource = RecognitionSource.VOSK,
                        ),
                    )
                } else {
                    evaluateWake(config, verifyOnly = false)
                }
                asrDecisionTaken = false
                asrStarted = false
                cmdPeakRms = 0f
                cmdAudioReported = false
                continuousGateUntilMs = 0L
                asrController?.cancel()
                if (config.recognition.source == RecognitionSource.VOSK) {
                    wakeHits = 0
                }
            }
            RecognitionListenMode.Window, RecognitionListenMode.Continuous -> {
                // 用去噪后的 PCM 做能量统计与 ASR 输入，环境音/游戏音已在 FrontEnd 被抑制。
                updateCmdAudioPeak(processed)
                val continuous = mode == RecognitionListenMode.Continuous
                // 持续监听判决后短暂丢弃音频，避免同一句话的尾音/回声触发第二次执行。
                if (continuous && now < continuousGateUntilMs) {
                    asrController?.cancel()
                    return@withContext
                }
                if (asrDecisionTaken) {
                    asrController?.cancel()
                    return@withContext
                }
                // 逐帧连续送 PCM，但等真实发声出现后才让端点计时，避免前导静音触发空判决。
                if (asrEnabled(config) && (asrStarted || cmdPeakRms >= ASR_VOICE_START_RMS)) {
                    asrStarted = true
                    evaluateCommandWithAsr(config, processed, continuous, now)
                } else if (!asrEnabled(config)) {
                    if (continuous) asrDecisionTaken = true
                    evaluateCommand(config)
                    if (continuous) rearmContinuousListening(now)
                }
            }
        }
    }

    private fun asrEnabled(config: AppConfig): Boolean =
        asrController != null &&
            asrBackend?.isLoaded == true &&
            config.recognition.source == RecognitionSource.VOSK &&
            config.recognition.asr.mode == com.aixiaohuadb.config.AsrMode.COMMAND_ONLY

    private suspend fun evaluateWake(config: AppConfig, verifyOnly: Boolean) {
        val outcome = wakeUseCase.evaluate(wakeWindow.snapshot())
        val now = System.currentTimeMillis()

        if (!verifyOnly && outcome.coarseHit) {
            stateMachine.send(VoiceEvent.CoarseHit)
        }

        when {
            outcome.fineHit && outcome.speakerEnabled && !outcome.speakerOk -> {
                wakeHits = 0
                stateMachine.send(VoiceEvent.WakeRejected)
            }
            outcome.fineHit && outcome.speakerOk -> {
                wakeHits++
                val required = config.decode.debounceFrames.coerceAtLeast(1)
                if (wakeHits >= required) {
                    wakeHits = 0
                    stateMachine.send(VoiceEvent.WakeVerified(outcome.similarity))
                }
            }
            else -> wakeHits = 0
        }

        onMetrics(
            VoiceMetrics(
                coarse = outcome.coarse,
                fine = outcome.fine,
                speakerSim = outcome.similarity,
                lastUpdateMs = now,
                audioCapturing = audioCapture.isCapturing,
            ),
        )
    }

    private suspend fun evaluateCommand(config: AppConfig) {
        val outcome = recognizeUseCase.evaluate(cmdWindow.snapshot())
        val now = System.currentTimeMillis()
        val threshold = config.decode.tauCmd + config.thresholdOffset
        val command = outcome.command
        val commandHit = command?.takeIf { c ->
            c.commandId in VoiceMacroBinding.MIN_SLOT..VoiceMacroBinding.MAX_SLOT &&
                c.score >= threshold && bindingStore?.resolve(c) != null
        }
        val speakerRejected = outcome.speakerEnabled && !outcome.speakerOk

        when {
            speakerRejected -> sendRejected(now)
            outcome.control != ControlWord.C0_NONE -> dispatchControl(outcome.control, outcome.controlScore)
            commandHit != null -> dispatchMacroHit(commandHit, commandHit.score)
            else -> sendRejected(now)
        }

        onMetrics(
            VoiceMetrics(
                commandId = command?.commandId,
                commandScore = command?.score ?: 0f,
                control = outcome.control,
                controlScore = outcome.controlScore,
                speakerSim = outcome.similarity,
                lastUpdateMs = now,
                audioCapturing = audioCapture.isCapturing,
                recognitionSource = outcome.source,
                asrScore = outcome.asrScore,
            ),
        )
    }

    /** ASR 在指令窗内最多一次判决；持续监听态判决后自动重新武装，但两次判决间有静默间隔。 */
    private suspend fun evaluateCommandWithAsr(
        config: AppConfig,
        frame: FloatArray,
        continuous: Boolean,
        now: Long,
    ) {
        val step = asrController?.step(frame, config.recognition.asr.sampleRate)
        when (step) {
            null, AsrStep.Unavailable -> {
                asrDecisionTaken = true
                reportCmdAudioPeak()
                onRecognitionEvent("asr", "fallback_classifier")
                evaluateCommand(config)
                finishAsrDecision(continuous, now)
            }
            AsrStep.Idle -> Unit
            AsrStep.Empty -> {
                asrDecisionTaken = true
                reportCmdAudioPeak()
                onRecognitionEvent("asr", "final_empty")
                finishAsrDecision(continuous, now)
            }
            is AsrStep.Completed -> {
                asrDecisionTaken = true
                reportCmdAudioPeak()
                val outcome = recognizeUseCase.evaluateAsr(step.intent, cmdWindow.snapshot())
                val decisionMs = System.currentTimeMillis()
                val command = outcome.command
                val commandHit = command?.takeIf { bindingStore?.resolve(it) != null }
                val speakerRejected = outcome.speakerEnabled && !outcome.speakerOk

                when {
                    speakerRejected -> {
                        onRecognitionEvent("asr", "speaker_reject")
                        sendRejected(decisionMs)
                    }
                    outcome.control != ControlWord.C0_NONE -> {
                        onRecognitionEvent("asr", "control")
                        dispatchControl(outcome.control, outcome.controlScore)
                    }
                    commandHit != null -> {
                        onRecognitionEvent("asr", "macro_hit")
                        dispatchMacroHit(commandHit, commandHit.score)
                    }
                    else -> {
                        onRecognitionEvent("asr", "unknown")
                        sendRejected(decisionMs)
                    }
                }
                onMetrics(
                    VoiceMetrics(
                        commandId = command?.commandId,
                        commandScore = command?.score ?: 0f,
                        control = outcome.control,
                        controlScore = outcome.controlScore,
                        speakerSim = outcome.similarity,
                        lastUpdateMs = decisionMs,
                        audioCapturing = audioCapture.isCapturing,
                        recognitionSource = outcome.source,
                        asrScore = outcome.asrScore,
                    ),
                )
                finishAsrDecision(continuous, decisionMs)
            }
        }
    }

    /** 判决完成后取消会话；持续监听态额外重新武装，允许下一条指令。 */
    private fun finishAsrDecision(continuous: Boolean, now: Long) {
        asrController?.cancel()
        if (continuous) rearmContinuousListening(now)
    }

    private fun rearmContinuousListening(now: Long) {
        asrDecisionTaken = false
        asrStarted = false
        cmdPeakRms = 0f
        cmdAudioReported = false
        continuousGateUntilMs = now + CONTINUOUS_REARM_GATE_MS
    }

    /**
     * Grammar 与匹配表来自同一份只读快照：READY 别名（带来源优先级）+ 用户手动绑定。
     * 同一槽位只保留一条短语，别名绑定的槽位不再重复加入手动绑定短语。
     */
    private fun recognitionContext(config: AppConfig): RecognitionContext {
        val readyAliases = aliasStore?.readyAliases?.value.orEmpty()
        val aliasSlots = readyAliases.map { it.slot }.toSet()
        val phrases = readyAliases
            .map { RecognitionPhrase(it.slot, it.phrase, it.origin) }
            .toMutableList()
        bindingStore?.bindings?.value
            ?.filter { it.enabled && VoiceMacroBinding.isBindable(it.slot) && it.slot !in aliasSlots }
            ?.map { RecognitionPhrase(it.slot, it.phrase, AliasOrigin.USER) }
            ?.let(phrases::addAll)
        return RecognitionContext(CommandGrammar.build(phrases), phrases)
    }

    /**
     * 优先交给 VoiceSessionMachine（MacroHit → Executing → executeMacro）；
     * 会话未在听窗时回退旧机 CommandDetected，避免调试/遗留路径完全失联。
     */
    private suspend fun dispatchMacroHit(
        command: com.aixiaohuadb.inference.api.CommandResult,
        score: Float,
    ) {
        val binding = bindingStore?.bindingFor(command)
        if (binding != null) {
            val accepted = onMacroHit(binding.macroId, binding.phrase)
            if (accepted) {
                onRecognitionEvent("session", "macro_hit_${binding.macroId}")
                return
            }
        }
        stateMachine.send(VoiceEvent.CommandDetected(command, score))
    }

    private suspend fun dispatchControl(word: ControlWord, score: Float) {
        if (onControlWord(word)) {
            onRecognitionEvent("session", "control_${word.name}")
            return
        }
        stateMachine.send(VoiceEvent.ControlDetected(word, score))
    }

    private fun sendRejected(now: Long) {
        if (now - lastRejectMs < 1000L) return
        lastRejectMs = now
        stateMachine.send(VoiceEvent.Rejected)
    }

    private fun updateCmdAudioPeak(frame: FloatArray) {
        if (frame.isEmpty()) return
        var sum = 0f
        for (value in frame) sum += value * value
        val rms = sqrt(sum / frame.size)
        if (rms > cmdPeakRms) cmdPeakRms = rms
    }

    private fun reportCmdAudioPeak() {
        if (cmdAudioReported) return
        cmdAudioReported = true
        onRecognitionEvent(
            "audio",
            String.format(Locale.US, "cmd_peak_rms_%.4f", cmdPeakRms),
        )
    }
}
