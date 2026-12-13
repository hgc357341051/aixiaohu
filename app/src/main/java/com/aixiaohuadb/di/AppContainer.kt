package com.aixiaohuadb.di

import android.content.Context
import android.net.Uri
import com.aixiaohuadb.adb.AdbBridgeController
import com.aixiaohuadb.adb.AdbClient
import com.aixiaohuadb.adb.AdbInputExecutor
import com.aixiaohuadb.adb.AdbPhase
import com.aixiaohuadb.asr.IntentLexicon
import com.aixiaohuadb.asr.NoOpWakeWordEngine
import com.aixiaohuadb.asr.WakeWordEngine
import com.aixiaohuadb.recordstudio.HiFiCaptureSession
import com.aixiaohuadb.recordstudio.UnsupportedHiFiCapture
import com.aixiaohuadb.asr.VoskAsrEngine
import com.aixiaohuadb.domain.macro.MacroAdapter
import com.aixiaohuadb.link.KadbPrivilegedInput
import com.aixiaohuadb.link.PrivilegedInput
import com.aixiaohuadb.playback.NotDispatchedException
import com.aixiaohuadb.playback.PlaybackPolicy
import com.aixiaohuadb.playback.PlaybackRouter
import com.aixiaohuadb.playback.StepExecutor
import com.aixiaohuadb.recordstudio.RecordSession
import com.aixiaohuadb.macro.MacroRepository
import com.aixiaohuadb.overlay.OverlayHost
import com.aixiaohuadb.overlay.OverlayPinStore
import com.aixiaohuadb.overlay.PlaybackGate
import com.aixiaohuadb.overlay.RunDispatcher
import com.aixiaohuadb.ui.MainActivity
import com.aixiaohuadb.ui.record.bringStudioToFront
import android.content.Intent
import com.aixiaohuadb.audio.AudioCapture
import com.aixiaohuadb.audio.FeatureExtractor
import com.aixiaohuadb.audio.FrontEnd
import com.aixiaohuadb.config.AppConfig
import com.aixiaohuadb.config.AsrMode
import com.aixiaohuadb.config.RecognitionSource
import com.aixiaohuadb.config.SettingsStore
import com.aixiaohuadb.config.WakeMode
import com.aixiaohuadb.domain.RecognitionPipeline
import com.aixiaohuadb.domain.RecognizeUseCase
import com.aixiaohuadb.domain.VoiceMetrics
import com.aixiaohuadb.domain.WakeUseCase
import com.aixiaohuadb.exec.DisplaySize
import com.aixiaohuadb.exec.AccessibilityExecutor
import com.aixiaohuadb.exec.CoordinateMapper
import com.aixiaohuadb.exec.CommandAction
import com.aixiaohuadb.exec.ExecResult
import com.aixiaohuadb.exec.ExecutionGuard
import com.aixiaohuadb.exec.ExecutorChain
import com.aixiaohuadb.exec.Executor
import com.aixiaohuadb.exec.ManualExecutionToken
import com.aixiaohuadb.exec.ReadOnlyExecutor
import com.aixiaohuadb.exec.executionBudgetMs
import com.aixiaohuadb.inference.api.InferenceFactory
import com.aixiaohuadb.inference.demo.DemoInferenceFactory
import com.aixiaohuadb.inference.tflite.TfliteInferenceFactory
import com.aixiaohuadb.inference.vosk.VoskAsrBackend
import com.aixiaohuadb.inference.vosk.VoskModelInstaller
import com.aixiaohuadb.inference.vosk.VoskModelStatus
import com.aixiaohuadb.inference.vosk.ModelDownloadManager
import com.aixiaohuadb.machine.ControlActionHandler
import com.aixiaohuadb.machine.FeedbackType
import com.aixiaohuadb.machine.SideEffect
import com.aixiaohuadb.machine.VoiceEvent
import com.aixiaohuadb.machine.VoiceState
import com.aixiaohuadb.machine.VoiceStateMachine
import com.aixiaohuadb.macro.MacroBindingStore
import com.aixiaohuadb.macro.MacroFavoritesStore
import com.aixiaohuadb.recognition.AliasPreloader
import com.aixiaohuadb.recognition.ScriptAliasStore
import com.aixiaohuadb.monitor.Telemetry
import com.aixiaohuadb.service.ControlMode
import com.aixiaohuadb.service.MacroResolver
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.service.VoiceAccessibilityService
import com.aixiaohuadb.service.VoiceForegroundService
import com.aixiaohuadb.voice.VoiceCoordinator
import com.aixiaohuadb.voice.VoiceLifecycleController
import com.aixiaohuadb.voice.VoiceLifecycleState
import com.aixiaohuadb.voice.VoiceModelOwner
import com.aixiaohuadb.voice.VoiceStartReason
import com.aixiaohuadb.voice.VoiceStopReason
import com.aixiaohuadb.voice.session.VoiceSessionMachine
import com.aixiaohuadb.voice.session.VoiceSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** 手写依赖容器：无 Hilt/Koin，App 单例持有；上层只依赖抽象接口 */
class AppContainer(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 模式切换副作用串行化：来回切换时后到的过期请求不能与在途请求交错 */
    private val modeApplyMutex = Mutex()
    @Volatile
    private var lastAppliedMode: ControlMode? = null

    val settingsStore = SettingsStore(context)
    val telemetry = Telemetry()
    val frontEnd = FrontEnd()
    val featureExtractor = FeatureExtractor()
    private val tfliteFactory = TfliteInferenceFactory(context)
    val voskModelInstaller = VoskModelInstaller(context.applicationContext)
    val asrBackend = VoskAsrBackend(context.applicationContext) { config.recognition.asr }
    val modelDownloadManager = ModelDownloadManager(context.applicationContext, voskModelInstaller)

    private val _voskModelStatus = MutableStateFlow(
        voskModelInstaller.status(AppConfig.DEFAULT.recognition.asr.modelDirName),
    )
    val voskModelStatus: StateFlow<VoskModelStatus> = _voskModelStatus.asStateFlow()

    /** 开听/一直听被硬阻断时的用户可见原因；成功武装后清空。 */
    private val _listenBlockReason = MutableStateFlow<String?>(null)
    val listenBlockReason: StateFlow<String?> = _listenBlockReason.asStateFlow()

    private val _metrics = MutableStateFlow(VoiceMetrics())
    val metrics: StateFlow<VoiceMetrics> = _metrics.asStateFlow()

    @Volatile
    var config: AppConfig = AppConfig.DEFAULT
        private set

    @Volatile
    private var inferenceFactory: InferenceFactory = DemoInferenceFactory()

    /** 执行反馈（震动/TTS/浮层提示）的真实消费端，开关从 config 实时读取 */
    val feedbackDispatcher = com.aixiaohuadb.machine.FeedbackDispatcher(context.applicationContext) { config }

    /** 语音指令槽位 → 用户宏；推理层不感知宏内容 */
    val macroBindingStore = MacroBindingStore(context)

    /** 红脚本名称派生的语音别名；Grammar 只读取 READY 别名 */
    val scriptAliasStore = ScriptAliasStore(context)
    val aliasPreloader = AliasPreloader(scriptAliasStore, macroBindingStore)

    /**
     * 删除宏并联动清理指向它的所有语音槽位绑定。
     * 单删 OverlayStore 会让绑定残留：设置页仍显示已删短语、槽位被占死，
     * 虽然 MacroBindingStore.resolve 不会误执行，但用户无法重新绑定该槽位。
     */
    val macroFavorites = MacroFavoritesStore(context)
    val macroRepository = MacroRepository(macroFavorites)

    fun removeMacroWithBinding(macroId: Long) {
        macroRepository.delete(macroId)
        scope.launch {
            macroBindingStore.bindings.value
                .filter { it.macroId == macroId }
                .forEach { macroBindingStore.unbind(it.slot) }
            aliasPreloader.cancel(macroId)
            syncIntentLexiconLocked()
        }
    }

    /** 宏库设置语音说法：phrase → macroId，同步 IntentLexicon。 */
    fun setVoicePhrase(macroId: Long, phrase: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        scope.launch {
            aliasSyncMutex.withLock {
                val alias = aliasPreloader.setVoicePhrase(macroId, phrase)
                syncIntentLexiconLocked()
                val ok = alias?.isReady == true
                onDone(ok, when {
                    ok -> "说法已生效：${alias?.phrase}"
                    alias == null -> "说法无效或宏不存在"
                    else -> "说法未就绪：${alias.state.name} ${alias.reason}".trim()
                })
            }
        }
    }

    val stateMachine = VoiceStateMachine(
        { config },
        { slot ->
            macroBindingStore.bindings.value
                .firstOrNull { it.slot == slot && it.enabled }?.phrase ?: "宏 ${slot + 1}"
        },
    )
    val audioCapture = AudioCapture(context, config)
    val coordinateMapper = CoordinateMapper(config.exec.coordBase)

    /** Demo/TFLite 工厂对外只读暴露，调试页显示实际生效实现 */
    val currentFactory: InferenceFactory get() = inferenceFactory
    val isDemoMode: Boolean get() = inferenceFactory is DemoInferenceFactory
    val modelVersion: String
        get() = (if (isDemoMode) "demo-1.0.0" else tfliteFactory.modelVersion) +
            if (asrBackend.isLoaded) " +vosk-cn-small" else ""

    /** 内嵌 ADB 客户端与强类型输入桥：唯一的备用执行链路，不依赖外部应用 */
    val adbClient: AdbClient = AdbClient(context.applicationContext, ::screenSize)
    val adbBridgeController = AdbBridgeController(
        context.applicationContext,
        adbClient,
        scope,
        { config.exec.heartbeatS },
        { config.exec.reconnectMax },
    )

    val voiceSessionMachine = VoiceSessionMachine(scope)
    val intentLexicon = IntentLexicon()
    val wakeWordEngine: WakeWordEngine = NoOpWakeWordEngine()
    val hiFiCapture: HiFiCaptureSession = UnsupportedHiFiCapture()

    val voskAsrEngine = VoskAsrEngine(
        backend = asrBackend,
        modelInstaller = voskModelInstaller,
        modelDirName = { config.recognition.asr.modelDirName },
        sampleRate = { config.recognition.asr.sampleRate },
    )

    val privilegedInput: PrivilegedInput = KadbPrivilegedInput(adbClient, scope)

    private val _playbackPolicy = MutableStateFlow(PlaybackPolicy.Auto)
    val playbackPolicy: StateFlow<PlaybackPolicy> = _playbackPolicy.asStateFlow()

    fun setPlaybackPolicy(policy: PlaybackPolicy) {
        _playbackPolicy.value = policy
    }

    private val accessibilityStepExecutor = object : StepExecutor {
        override suspend fun tap(nx: Float, ny: Float): Result<Unit> =
            dispatchGesture { sink, sw, sh ->
                val (x, y) = coordinateMapper.map(
                    (nx * MacroAdapter.BASE_WIDTH).toInt(),
                    (ny * MacroAdapter.BASE_HEIGHT).toInt(),
                    sw,
                    sh,
                )
                if (sink.tap(x, y)) Result.success(Unit)
                else Result.failure(IllegalStateException("无障碍点击失败"))
            }

        override suspend fun swipe(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            durationMs: Int,
        ): Result<Unit> = dispatchGesture { sink, sw, sh ->
            val (fx, fy) = coordinateMapper.map(
                (x1 * MacroAdapter.BASE_WIDTH).toInt(),
                (y1 * MacroAdapter.BASE_HEIGHT).toInt(),
                sw,
                sh,
            )
            val (tx, ty) = coordinateMapper.map(
                (x2 * MacroAdapter.BASE_WIDTH).toInt(),
                (y2 * MacroAdapter.BASE_HEIGHT).toInt(),
                sw,
                sh,
            )
            if (sink.swipe(fx, fy, tx, ty, durationMs)) Result.success(Unit)
            else Result.failure(IllegalStateException("无障碍滑动失败"))
        }

        private suspend fun dispatchGesture(
            block: suspend (com.aixiaohuadb.exec.GestureSink, Int, Int) -> Result<Unit>,
        ): Result<Unit> {
            val sink = VoiceAccessibilityService.instance
                ?: return Result.failure(NotDispatchedException("无障碍未开启"))
            val (sw, sh) = screenSize()
            if (sw <= 0 || sh <= 0) {
                return Result.failure(NotDispatchedException("无效屏幕尺寸"))
            }
            return block(sink, sw, sh)
        }
    }

    private val privilegedStepExecutor = object : StepExecutor {
        override suspend fun tap(nx: Float, ny: Float): Result<Unit> {
            val (sw, sh) = screenSize()
            val x = (nx * sw).toInt().coerceIn(0, sw)
            val y = (ny * sh).toInt().coerceIn(0, sh)
            return privilegedInput.tap(x, y)
        }

        override suspend fun swipe(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            durationMs: Int,
        ): Result<Unit> {
            val (sw, sh) = screenSize()
            val fx = (x1 * sw).toInt().coerceIn(0, sw)
            val fy = (y1 * sh).toInt().coerceIn(0, sh)
            val tx = (x2 * sw).toInt().coerceIn(0, sw)
            val ty = (y2 * sh).toInt().coerceIn(0, sh)
            return privilegedInput.swipe(fx, fy, tx, ty, durationMs)
        }
    }

    val playbackRouter = PlaybackRouter(
        a11y = accessibilityStepExecutor,
        privileged = privilegedStepExecutor,
        policy = { _playbackPolicy.value },
        privilegedAvailable = { privilegedInput.isAvailable.value },
    )

    /**
     * 录制：ADB `getevent` 旁路采集优先（完全不拦截触摸，手指直达游戏），
     * ADB 不可用时退到无障碍实时转发采集。
     */
    val recordStudio = RecordSession(
        sessionFactory = { listener ->
            val a11y = com.aixiaohuadb.recordstudio.AccessibilityCaptureSession(context, listener)
            val adb = if (adbClient.status.value.phase == AdbPhase.CONNECTED) {
                com.aixiaohuadb.recordstudio.AdbGeteventCaptureSession(context, adbClient, scope, listener)
            } else {
                null
            }
            com.aixiaohuadb.recordstudio.PreferredCaptureSession(adb, a11y, listener)
        },
    ).also { session ->
        session.bringToFrontHandler = { bringStudioToFront(context) }
    }

    /** 悬浮按钮/组合/脚本列表共用的串行执行队列。 */
    val runDispatcher: RunDispatcher = RunDispatcher(
        scope = scope,
        runMacro = { id -> executeMacro(id) },
        blockedReason = { if (recordStudio.isBusy()) "正在录制，暂不能运行脚本" else null },
        comboOf = { id -> OverlayPinStore.comboById(id) },
    )

    lateinit var voiceCoordinator: VoiceCoordinator
    lateinit var voiceRuntime: com.aixiaohuadb.voice.VoiceRuntime

    init {
        voiceCoordinator = VoiceCoordinator(
            applicationScope = scope,
            machine = voiceSessionMachine,
            onExecuteMacro = { macroId, _ -> executeMacro(macroId).success },
            onLoadAsr = {
                withContext(Dispatchers.Default) {
                    loadAsrIfNeeded()
                    if (asrBackend.isLoaded) Result.success(Unit)
                    else Result.failure(IllegalStateException("ASR 未就绪"))
                }
            },
            onUnloadAsr = { asrBackend.unload() },
            onStartCapture = { startCapture() },
            onStopCapture = { stopCapture() },
        )
        voiceRuntime = com.aixiaohuadb.voice.VoiceRuntime(voiceCoordinator, voiceSessionMachine)
    }

    /** 语音禁用时立即翻转，两个执行器每步检查；仅语音链使用，手动回放绝不共用 */
    private val voiceExecutionGuard = ExecutionGuard { voiceLifecycle.isExecutionCancelled() }

    /**
     * 按 guard 构造一条完整执行链。语音链与手动链各自独立构造，
     * 保证 disable 只能打断语音宏，不能影响用户从面板/设置发起的手动回放。
     */
    /**
     * 执行优先级：内嵌 ADB（主）→ 无障碍（备）→ 只读提示。
     *
     * ADB 走的是设备输入子系统，游戏把它当真实触摸，不会命中"无障碍注入"检测；
     * 未连接时 [AdbInputExecutor.isAvailable] 为 false，自动落到无障碍手势。
     * 无障碍仍是录音/语音链路的兜底，两条链路共用同一份基准坐标映射。
     */
    /**
     * 回放策略驱动真实执行链（与设置页一致）：
     * Auto = ADB→无障碍；AccessibilityOnly；PrivilegedOnly = 仅 ADB。
     */
    private fun buildExecutorChain(guard: ExecutionGuard): ExecutorChain {
        val adb = AdbInputExecutor(
            client = adbClient,
            mapper = coordinateMapper,
            screenSizeProvider = ::screenSize,
            isAvailableProvider = { adbClient.status.value.phase == AdbPhase.CONNECTED },
            guard = guard,
        )
        val a11y = AccessibilityExecutor(
            { VoiceAccessibilityService.instance },
            coordinateMapper,
            ::screenSize,
            guard = guard,
        )
        val ordered = when (_playbackPolicy.value) {
            PlaybackPolicy.AccessibilityOnly -> listOf(a11y, ReadOnlyExecutor)
            PlaybackPolicy.PrivilegedOnly -> listOf(adb, ReadOnlyExecutor)
            PlaybackPolicy.Auto -> listOf(adb, a11y, ReadOnlyExecutor)
        }
        return ExecutorChain(ordered)
    }

    /** 语音链路每次执行时按当前策略重建，避免策略变更不生效。 */
    private val executorChain = object : com.aixiaohuadb.exec.Executor {
        override val name: String = "执行链"
        override fun isAvailable(): Boolean = buildExecutorChain(voiceExecutionGuard).isAvailable()
        override suspend fun execute(action: com.aixiaohuadb.exec.CommandAction) =
            buildExecutorChain(voiceExecutionGuard).execute(action)
    }

    /** 当前显示尺寸：以 WindowManager 为准，避免后台进程资源停留在旧方向 */
    private fun screenSize(): Pair<Int, Int> = DisplaySize.current(context)

    private val wakeUseCase = WakeUseCase(
        wakeProvider = { currentFactory.wakeDetector() },
        speakerProvider = { currentFactory.speakerVerifier() },
        configProvider = { config },
    )
    private val recognizeUseCase = RecognizeUseCase(
        controlProvider = { currentFactory.controlClassifier() },
        commandProvider = { currentFactory.commandClassifier() },
        speakerProvider = { currentFactory.speakerVerifier() },
        configProvider = { config },
    )
    private val recognitionPipeline = RecognitionPipeline(
        audioCapture = audioCapture,
        frontEnd = frontEnd,
        featureExtractor = featureExtractor,
        wakeUseCase = wakeUseCase,
        recognizeUseCase = recognizeUseCase,
        stateMachine = stateMachine,
        configProvider = { config },
        onMetrics = { publishMetrics(it) },
        bindingStore = macroBindingStore,
        asrBackend = asrBackend,
        aliasStore = scriptAliasStore,
        onRecognitionEvent = { dim, name -> telemetry.event(dim, name) },
        onMacroHit = { macroId, phrase ->
            when (voiceSessionMachine.state.value) {
                VoiceSessionState.ListeningWindow,
                VoiceSessionState.Continuous,
                -> {
                    voiceCoordinator.onMacroHit(macroId, phrase)
                    true
                }
                else -> false
            }
        },
    )

    private val modelOwner = object : VoiceModelOwner {
        override fun loadAll(): Result<Unit> {
            val base = inferenceFactory.loadAll(config.preferredDelegate)
            if (base.isFailure) return base
            loadAsrIfNeeded()
            return Result.success(Unit)
        }
        override fun unloadAll() {
            asrBackend.unload()
            inferenceFactory.unloadAll()
        }
        override fun reset() = recognitionPipeline.reset()
    }

    private fun loadAsrIfNeeded() {
        val asr = config.recognition.asr
        if (config.recognition.source != RecognitionSource.VOSK ||
            asr.mode != AsrMode.COMMAND_ONLY
        ) {
            asrBackend.unload()
            return
        }
        val result = asrBackend.load(com.aixiaohuadb.inference.api.Delegate.CPU)
        if (result.isFailure) {
            asrBackend.unload()
            telemetry.event("asr", "model_unavailable")
        } else {
            telemetry.event("asr", "loaded")
        }
        refreshVoskModelStatus()
    }

    private fun refreshVoskModelStatus() {
        _voskModelStatus.value = voskModelInstaller.status(config.recognition.asr.modelDirName)
    }

    /** 设置页导入模型：先真实关闭语音，避免替换文件与已加载 native 模型竞争。 */
    suspend fun installVoskModel(uri: Uri): Result<VoskModelStatus> {
        if (voiceLifecycle.state.value != VoiceLifecycleState.DISABLED) {
            voiceLifecycle.disable(VoiceStopReason.MODE_LEAVE)
        }
        asrBackend.unload()
        modelDownloadManager.cancel()
        return voskModelInstaller.installZip(uri, config.recognition.asr.modelDirName)
            .also { result ->
                refreshVoskModelStatus()
                telemetry.event("asr", if (result.isSuccess) "model_installed" else "model_install_failed")
            }
    }

    /** 内置下载完成后安装：先真实关闭语音，避免替换模型文件与 native 模型竞争。 */
    suspend fun installDownloadedModel(): Result<VoskModelStatus> {
        if (voiceLifecycle.state.value != VoiceLifecycleState.DISABLED) {
            voiceLifecycle.disable(VoiceStopReason.MODE_LEAVE)
        }
        asrBackend.unload()
        return modelDownloadManager.installDownloaded(config.recognition.asr.modelDirName)
            .also { result ->
                refreshVoskModelStatus()
                telemetry.event("asr", if (result.isSuccess) "model_download_installed" else "model_download_install_failed")
            }
    }

    val voskModelStatusFlow: StateFlow<VoskModelStatus> get() = voskModelStatus

    /**
     * 导入红脚本后预加载别名。传入 (macroId, 文档名, 文件名) 三元组；
     * 名称无效或宏停用会被规划器标记为跳过，不会进入 Grammar。
     */
    suspend fun preloadAliases(imports: List<Triple<Long, String, String?>>): List<com.aixiaohuadb.recognition.ScriptAlias> {
        val candidates = imports.mapNotNull { (id, docName, fileName) ->
            AliasPreloader.candidateFrom(id, docName, fileName)
        }
        return aliasSyncMutex.withLock {
            val result = aliasPreloader.preload(candidates)
            telemetry.event("alias", "preload_${result.count { it.isReady }}_ready")
            result
        }
    }

    /** 别名同步串行锁：开关/新建/编辑/导入并发触发时，避免基于同一快照各自 replaceAll 造成竞态残留。 */
    private val aliasSyncMutex = Mutex()

    /** 宏启用/停用变化后重算别名，关闭的宏立即撤销 Grammar 绑定。 */
    fun revalidateAliases() {
        scope.launch {
            aliasSyncMutex.withLock {
                aliasPreloader.revalidate()
                syncIntentLexiconLocked()
            }
        }
    }

    /** 将 READY 别名同步到 IntentLexicon + Vosk 短语表。 */
    private fun syncIntentLexiconLocked() {
        val map = scriptAliasStore.snapshot()
            .filter { it.isReady }
            .associate { it.phrase to it.macroId }
        intentLexicon.replacePhrases(map)
        voskAsrEngine.updatePhrases(map.keys.toList())
    }

    /**
     * 单个宏开关切换：先落盘 OverlayStore 状态，再串行同步预载词汇。
     * 关闭 → 该宏别名标 SKIPPED_DISABLED 并撤销槽位绑定；开启 → 按当前宏名恢复 READY。
     * 真源是 OverlayStore，别名/绑定随之收敛，保证界面开关、实际启用与预载词汇三方一致。
     */
    fun setMacroEnabled(macroId: Long, enabled: Boolean) {
        com.aixiaohuadb.service.OverlayStore.setMacroEnabled(macroId, enabled)
        scope.launch {
            aliasSyncMutex.withLock {
                val alias = aliasPreloader.syncMacroEnabled(macroId, enabled)
                telemetry.event(
                    "alias",
                    "toggle_${if (enabled) "on" else "off"}_${alias?.state?.name ?: "none"}",
                )
            }
        }
    }

    /**
     * 新建/重命名宏脚本后重载预热词：保留全部已有别名并追加新宏，关闭的脚本自动跳过。
     * 保存宏的 UI 入口在落盘后调用本方法，使 Grammar 立即包含新宏名称。
     */
    fun preloadNewMacro(macroId: Long, name: String) {
        scope.launch {
            aliasSyncMutex.withLock {
                val result = aliasPreloader.preloadNewMacro(macroId, name)
                telemetry.event("alias", "new_macro_${result.firstOrNull { it.macroId == macroId }?.state ?: "none"}")
            }
        }
    }

    /** 语音子系统唯一生命周期入口；只有它能启停 pipeline/采集/模型/通知 */
    val voiceLifecycle = VoiceLifecycleController(
        context = context.applicationContext,
        settingsStore = settingsStore,
        pipeline = recognitionPipeline,
        audioCapture = audioCapture,
        stateMachine = stateMachine,
        modelOwner = modelOwner,
        scope = scope,
        onTelemetry = { dim, name -> telemetry.event(dim, name) },
        onStateChanged = { updateRuntimeMetrics() },
    )

    /** Orb「录」与宏库共用：拉起工作室并启动唯一 RecordSession。 */
    fun startRecordFromHud() {
        if (recordStudio.isBusy()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            putExtra(OverlayHost.EXTRA_START_ROUTE, "record_studio")
            putExtra(EXTRA_AUTO_START_RECORD, true)
        }
        context.startActivity(intent)
    }

    /**
     * 首页/磁贴「开听」：会话机 ListeningWindow + 识别机 CMD_WINDOW。
     * 未装 Vosk 时硬阻断（不静默走 Demo 分类头）。
     */
    fun openListenSession() {
        scope.launch {
            if (!ensureProductAsrReady()) return@launch
            ensureVoiceSessionReady()
            armRecognitionListenWindow()
            voiceCoordinator.openListen()
        }
    }

    /**
     * 首页「一直听」：会话机 Continuous + 识别机 CONTINUOUS_LISTEN。
     * 未装 Vosk 时硬阻断。
     */
    fun enableContinuousSession() {
        scope.launch {
            if (!ensureProductAsrReady()) return@launch
            ensureVoiceSessionReady()
            stateMachine.send(VoiceEvent.ContinuousListeningEnabled)
            voiceCoordinator.enableContinuous()
        }
    }

    fun exitVoiceSession() {
        scope.launch {
            if (stateMachine.isContinuousListening()) {
                stateMachine.send(VoiceEvent.ContinuousListeningDisabled)
            }
            voiceCoordinator.exitVoice()
        }
    }

    /**
     * 产品听窗要求：识别源为 Vosk 且模型已安装。
     * 缺失时写 telemetry，由首页 CTA 引导下载；不回退 Demo。
     */
    private fun ensureProductAsrReady(): Boolean {
        refreshVoskModelStatus()
        if (config.recognition.source != RecognitionSource.VOSK) {
            telemetry.event("asr", "listen_blocked_source_not_vosk")
            _listenBlockReason.value = "产品听窗仅支持 Vosk；请在设置中选择 Vosk"
            return false
        }
        if (!_voskModelStatus.value.installed) {
            telemetry.event("asr", "listen_blocked_model_missing")
            _listenBlockReason.value = "请先下载并安装 Vosk 模型后再开听"
            return false
        }
        _listenBlockReason.value = null
        return true
    }

    private suspend fun ensureVoiceSessionReady() {
        if (voiceLifecycle.state.value == VoiceLifecycleState.DISABLED) {
            voiceLifecycle.enable(VoiceStartReason.SETTINGS_TOGGLE)
        }
        if (voiceSessionMachine.state.value == VoiceSessionState.Off) {
            voiceCoordinator.enterReady()
        }
    }

    /** 跳过 Demo 唤醒门，直接把识别机武装到指令窗（持续听开启时忽略）。 */
    private fun armRecognitionListenWindow() {
        if (voiceLifecycle.state.value != VoiceLifecycleState.RUNNING &&
            voiceLifecycle.state.value != VoiceLifecycleState.PAUSED
        ) {
            return
        }
        if (stateMachine.isContinuousListening()) return
        // WakeVerified 打开 CMD_WINDOW；产品路径不依赖不可达 Demo τFine。
        stateMachine.send(VoiceEvent.WakeVerified(1f))
    }

    /**
     * 悬浮窗宿主启停：总开关开启，或 ADB 旁路录制需要录制条时运行；其余时间不常驻。
     * 同时把旧版悬浮按钮一次性迁移为独立悬浮窗，并在脚本被删除后清理对应 pin。
     */
    private fun startOverlaySync() {
        scope.launch {
            combine(
                OverlayPinStore.prefs.map { it.masterEnabled }.distinctUntilChanged(),
                recordStudio.draft
                    .map {
                        it.phase == com.aixiaohuadb.recordstudio.RecordPhase.Capture &&
                            it.captureKind == com.aixiaohuadb.recordstudio.CaptureKind.Adb
                    }
                    .distinctUntilChanged(),
            ) { master, adbBar -> master || adbBar }
                .distinctUntilChanged()
                .collect { want ->
                    if (want) OverlayHost.start(context) else OverlayHost.stop(context)
                }
        }
        scope.launch {
            OverlayStore.initialized.first { it }
            if (!OverlayStore.restoreSucceeded.value) return@launch
            if (!OverlayPinStore.prefs.value.migratedLegacy) {
                OverlayStore.widgets.value
                    .filter { it.enabled }
                    .forEach { w ->
                        if (OverlayStore.macros.value.any { it.macroId == w.macroId }) {
                            OverlayPinStore.setMode(
                                com.aixiaohuadb.overlay.PinTarget.Macro,
                                w.macroId,
                                com.aixiaohuadb.overlay.PinMode.Standalone,
                            )
                            OverlayPinStore.updatePosition(
                                com.aixiaohuadb.overlay.OverlayPin.idFor(com.aixiaohuadb.overlay.PinTarget.Macro, w.macroId),
                                w.fx,
                                w.fy,
                            )
                        }
                    }
                val legacyEnabled = OverlayStore.overlayEnabled.value
                OverlayPinStore.updatePrefs { it.copy(migratedLegacy = true, masterEnabled = legacyEnabled) }
            }
            OverlayStore.macros.collect { list ->
                OverlayPinStore.prune(list.map { it.macroId }.toSet())
            }
        }
    }

    /**
     * 语音会话与生命周期联动，保证"语音启动 → 通知/状态栏出现；退出 → 立刻消失"：
     * 会话退出（C1）时关闭生命周期，生命周期被关闭时会话也退到 Off。
     */
    private fun startVoiceStatusSync() {
        scope.launch {
            var prev = voiceSessionMachine.state.value
            voiceSessionMachine.state.collect { s ->
                if (prev != VoiceSessionState.Off && s == VoiceSessionState.Off &&
                    voiceLifecycle.state.value != VoiceLifecycleState.DISABLED
                ) {
                    voiceLifecycle.disable(VoiceStopReason.C1_EXIT)
                }
                prev = s
            }
        }
        scope.launch {
            voiceLifecycle.state.collect { life ->
                if (life == VoiceLifecycleState.DISABLED &&
                    voiceSessionMachine.state.value != VoiceSessionState.Off
                ) {
                    voiceCoordinator.exitVoice()
                }
            }
        }
    }

    fun initialize() {
        voiceCoordinator.start()
        OverlayPinStore.init(context)
        startOverlaySync()
        startVoiceStatusSync()
        // 冷启动只读取持久化开关，绝不 pipeline.start / 麦克风 attach / 模型加载
        voiceLifecycle.restorePersistedState()
        refreshVoskModelStatus()
        scope.launch {
            settingsStore.configFlow.collect { updateConfig(it) }
        }
        scope.launch {
            adbClient.status.collect { updateRuntimeMetrics() }
        }
        // 冷启动先等 OverlayStore 恢复结束；别名/绑定已在 AliasPreloader 内 suspend 直读持久化。
        // 恢复失败或超时都不能做 destructive revalidate，否则空宏列表会误判全停用并 unbind。
        // 复用 revalidateAliases() 内的 aliasSyncMutex，避免与其它别名同步入口并发 replaceAll。
        scope.launch {
            val initialized = runCatching {
                withTimeout(COLD_ALIAS_RESTORE_TIMEOUT_MS) {
                    OverlayStore.initialized.first { it }
                }
            }.getOrDefault(false)
            if (!shouldColdRevalidate(initialized, OverlayStore.restoreSucceeded.value)) {
                telemetry.event("alias", "cold_revalidate_skipped_restore_failed")
                return@launch
            }
            revalidateAliases()
        }
    }

    private fun updateConfig(next: AppConfig) {
        val previous = config
        val needReload = previous.preferredDelegate != next.preferredDelegate ||
            previous.useDemoModels != next.useDemoModels
        val asrChanged = previous.recognition != next.recognition
        config = next
        updateRuntimeMetrics()

        if (asrChanged) {
            if (voiceLifecycle.state.value == VoiceLifecycleState.DISABLED ||
                voiceLifecycle.state.value == VoiceLifecycleState.DESTROYING
            ) {
                asrBackend.unload()
            } else {
                loadAsrIfNeeded()
            }
        }
        if (!needReload) return
        // 语音禁用时只更新 config 值，不重载模型（避免后台“隐身”加载）
        if (voiceLifecycle.state.value == VoiceLifecycleState.DISABLED ||
            voiceLifecycle.state.value == VoiceLifecycleState.DESTROYING
        ) return
        inferenceFactory.unloadAll()
        inferenceFactory = selectFactory()
        if (voiceLifecycle.state.value == VoiceLifecycleState.RUNNING) loadModels()
    }

    private fun selectFactory(): InferenceFactory =
        if (!config.useDemoModels && tfliteFactory.modelsAvailable()) tfliteFactory else DemoInferenceFactory()

    /** 加载模型；TFLite 加载失败时自动降级 Demo，保证业务不崩 */
    fun loadModels() {
        if (voiceLifecycle.state.value == VoiceLifecycleState.DISABLED ||
            voiceLifecycle.state.value == VoiceLifecycleState.DESTROYING
        ) return
        recognitionPipeline.reset()
        val result = inferenceFactory.loadAll(config.preferredDelegate)
        if (result.isFailure && inferenceFactory !is DemoInferenceFactory) {
            inferenceFactory.unloadAll()
            inferenceFactory = DemoInferenceFactory()
            inferenceFactory.loadAll(config.preferredDelegate)
            telemetry.event("model", "fallback_to_demo")
        }
        loadAsrIfNeeded()
        updateRuntimeMetrics()
    }

    /** C1 真退出：卸载模型并释放麦克风 */
    fun unloadModels() {
        recognitionPipeline.reset()
        modelOwner.unloadAll()
        stopCapture()
    }

    fun startCapture() {
        if (voiceLifecycle.state.value == VoiceLifecycleState.DISABLED ||
            voiceLifecycle.state.value == VoiceLifecycleState.DESTROYING
        ) return
        if (config.voiceWakeup.mode != WakeMode.MANUAL_SILENT) {
            audioCapture.start()
        }
        updateRuntimeMetrics()
    }

    fun stopCapture() {
        audioCapture.stop()
        updateRuntimeMetrics()
    }

    fun refreshNotification() {
        VoiceForegroundService.runningInstance?.refresh()
    }

    /**
     * 控制模式副作用收敛：VOICE 走生命周期 enable，ACCESSIBILITY/ADB 走 disable，
     * ADB 模式额外起前台长连接。[fromRestore] 为真时只做收敛，不启动任何服务/语音。
     */
    fun applyControlMode(mode: ControlMode, fromRestore: Boolean = false) {
        scope.launch {
            modeApplyMutex.withLock {
                if (fromRestore) {
                    // 冷启动只收敛内存状态：不启动语音、不落盘改写用户开关、不拉起 ADB 前台服务。
                    // 也不写 applied 记录：restore 从未应用副作用，不能覆盖用户已经应用的模式。
                    return@withLock
                }
                // 用户在切换过程中又切了模式：全局值已变，这次副作用已过期
                if (OverlayStore.controlMode.value != mode) return@withLock
                if (lastAppliedMode == mode) return@withLock
                val applied = when (mode) {
                    ControlMode.VOICE -> voiceLifecycle.enable(VoiceStartReason.OVERLAY_SWITCH).isSuccess
                    ControlMode.ACCESSIBILITY, ControlMode.ADB ->
                        voiceLifecycle.disable(VoiceStopReason.MODE_LEAVE).isSuccess
                }
                // 生命周期失败也不能跳过 ADB 桥收敛和通知刷新（例如 A11y 停用失败仍必须断 ADB）
                adbBridgeController.onModeChanged(mode)
                refreshNotification()
                if (applied) lastAppliedMode = mode
            }
        }
    }

    fun metricsFlow(): StateFlow<VoiceMetrics> = metrics

    /**
     * 面板/手动按钮直接回放用户宏；与语音状态无关。
     * 每次调用新建 [ManualExecutionToken] 与独立执行链，语音 disable 的取消令牌不参与。
     *
     * [extraGuard] 供悬浮按钮回放注入"游戏切后台即中断"等场景守卫；
     * 与令牌取消信号取或，任一触发即在下一步派发前停止。默认空守卫保持面板/调试调用行为不变。
     */
    suspend fun executeManual(
        action: CommandAction,
        extraGuard: ExecutionGuard = ExecutionGuard.NONE,
    ): ExecResult {
        if (action.steps.isEmpty()) return ExecResult(false, "宏为空")
        val token = ManualExecutionToken()
        val combinedGuard = ExecutionGuard { token.guard.isCancelled() || extraGuard.isCancelled() }
        val manualChain = buildExecutorChain(combinedGuard)
        val budget = executionBudgetMs(action.steps)
        // 回放期间悬浮球/指令按钮/面板只接收不到触摸，避免 ADB/无障碍点击落到自身窗口。
        // 用引用计数包裹全部手动链：宏卡片、悬浮按钮、按键映射共用同一道防误触闸门。
        val gateToken = PlaybackGate.begin(action.steps)
        try {
            return withContext(Dispatchers.IO) {
                try {
                    withTimeout(budget) { manualChain.execute(action) }
                } catch (e: TimeoutCancellationException) {
                    ExecResult(false, "执行超时")
                } catch (e: CancellationException) {
                    ExecResult(false, if (extraGuard.isCancelled()) "游戏已切后台，回放已中断" else "手动回放已取消")
                } catch (e: Exception) {
                    ExecResult(false, "执行异常：${e.message ?: "未知错误"}")
                }
            }
        } finally {
            PlaybackGate.end(gateToken)
        }
    }

    /** 由 macroId 定位用户宏后走手动回放链 */
    suspend fun executeMacro(macroId: Long): ExecResult {
        val macro = OverlayStore.macros.value.firstOrNull { it.macroId == macroId }
            ?: return ExecResult(false, "宏不存在")
        if (!macro.enabled) return ExecResult(false, "宏已停用")
        // 每条步骤的 delayBeforeMs 已随宏保存并映射到 ExecStep.delayAfterMs，
        // 回放时不再套用全局覆盖，避免一条宏改延迟影响其它宏。
        return executeManual(MacroResolver.buildCommandAction(macro))
    }

    private fun publishMetrics(snapshot: VoiceMetrics) {
        _metrics.value = snapshot.copy(
            modelVersion = modelVersion,
            adbConnected = adbClient.status.value.phase == AdbPhase.CONNECTED,
        )
    }

    private fun updateRuntimeMetrics() {
        _metrics.value = _metrics.value.copy(
            audioCapturing = audioCapture.isCapturing,
            modelVersion = modelVersion,
            adbConnected = adbClient.status.value.phase == AdbPhase.CONNECTED,
        )
    }

    fun createActionHandler(
        onFeedback: (FeedbackType, String) -> Unit,
    ): ControlActionHandler = ControlActionHandler(
        onLoadModels = { withContext(Dispatchers.Default) { loadModels() } },
        onUnloadModels = { withContext(Dispatchers.Default) { unloadModels() } },
        onStartCapture = { withContext(Dispatchers.Default) { startCapture() } },
        onStopCapture = { withContext(Dispatchers.Default) { stopCapture() } },
        executor = executorChain,
        onFeedback = onFeedback,
        onTelemetry = { dim, name -> telemetry.event(dim, name, config.voiceWakeup.mode.name) },
        onExecResult = { ok ->
            stateMachine.send(if (ok) VoiceEvent.ExecSucceeded else VoiceEvent.ExecFailed)
        },
        actionFor = { slot ->
            val binding = macroBindingStore.bindings.value.firstOrNull { it.slot == slot && it.enabled }
            binding
                ?.let { b -> OverlayStore.macros.value.firstOrNull { it.macroId == b.macroId && it.enabled } }
                // 语音链路的执行动作名用用户说出的别名（binding.phrase），与状态机
                // 「识别到「X」·执行中」同源；否则别名指向另一宏时，识别文案与失败
                // 文案出现两个名字，误让用户以为串台。宏名只作为内部标识，不进反馈文本。
                ?.let(MacroResolver::buildCommandAction)
                ?.copy(name = binding.phrase)
        },
        isAllowed = {
            voiceLifecycle.state.value != VoiceLifecycleState.DISABLED &&
                voiceLifecycle.state.value != VoiceLifecycleState.DESTROYING
        },
        guard = voiceExecutionGuard,
    )

    companion object {
        internal const val COLD_ALIAS_RESTORE_TIMEOUT_MS = 5_000L
        const val EXTRA_AUTO_START_RECORD = "extra_auto_start_record"

        /** 纯判定：只有 OverlayStore 恢复结束且成功，才允许冷启动重派生。 */
        internal fun shouldColdRevalidate(
            initialized: Boolean,
            restoreSucceeded: Boolean,
        ): Boolean = initialized && restoreSucceeded
    }

    fun close() {
        voiceLifecycle.close()
        modelDownloadManager.cancel()
        adbBridgeController.stop()
        adbClient.close()
        stateMachine.close()
        feedbackDispatcher.shutdown()
    }
}
