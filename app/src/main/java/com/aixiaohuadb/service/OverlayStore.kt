package com.aixiaohuadb.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aixiaohuadb.exec.MAX_DELAY_MS
import com.aixiaohuadb.exec.ExecStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.overlayStoreDataStore: DataStore<Preferences> by preferencesDataStore(name = "quick_buttons")

/**
 * 悬浮控制中心唯一数据源：widgets（球外全部按钮）+ ball + macros。
 * 内存 StateFlow 即时生效，落盘异步 + 防抖；Service 与设置页共享同一实例。
 * 兼容迁移：旧 QuickButtonStore 的 buttons_json 读入后转 v2 key，旧 key 保留作回滚。
 */
object OverlayStore {
    private val KEY_WIDGETS = stringPreferencesKey("widgets_v2")
    private val KEY_BALL = stringPreferencesKey("ball_v1")
    private val KEY_MACROS = stringPreferencesKey("macros_v1")
    private val KEY_MACROS_V2 = stringPreferencesKey("macros_v2")
    private val KEY_LEGACY = stringPreferencesKey("buttons_json")
    private val KEY_MODE_V1 = stringPreferencesKey("control_mode_v1")
    private val KEY_MODE_V2 = stringPreferencesKey("control_mode_v2")
    private val KEY_OVERLAY_ENABLED = booleanPreferencesKey("overlay_enabled_v1")
    private val KEY_DELAY_PROFILE = stringPreferencesKey("delay_profile_v1")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private var persistJob: Job? = null

    private val _widgets = MutableStateFlow(defaultWidgets())
    val widgets: StateFlow<List<OverlayWidget>> = _widgets.asStateFlow()

    private val _ball = MutableStateFlow(BallConfig())
    val ball: StateFlow<BallConfig> = _ball.asStateFlow()

    private val _macros = MutableStateFlow(emptyList<MacroConfig>())
    val macros: StateFlow<List<MacroConfig>> = _macros.asStateFlow()

    /** 录制完成待命名宏；命名失败时设置页兜底保存 */
    private val _pendingMacro = MutableStateFlow<MacroConfig?>(null)
    val pendingMacro: StateFlow<MacroConfig?> = _pendingMacro.asStateFlow()

    /** 控制模式：默认 ACCESSIBILITY（手动、非语音）；旧 MANUAL 数据由 fromKey 迁移 */
    private val _controlMode = MutableStateFlow(ControlMode.DEFAULT)
    val controlMode: StateFlow<ControlMode> = _controlMode.asStateFlow()

    /**
     * 悬浮窗总开关：关闭时移除全部悬浮球/宏按钮，并阻止保存宏等路径偷偷把服务拉起。
     * 录制层由无障碍服务独立持有，不受此开关影响。
     */
    private val _overlayEnabled = MutableStateFlow(true)
    val overlayEnabled: StateFlow<Boolean> = _overlayEnabled.asStateFlow()

    /**
     * 宏延迟策略：宏工作台、宏面板、游戏内悬浮面板共用同一真源。
     * 内存即时生效，落盘随其它悬浮配置一起防抖写入。
     */
    private val _delayProfile = MutableStateFlow(MacroDelayProfile())
    val delayProfile: StateFlow<MacroDelayProfile> = _delayProfile.asStateFlow()

    /** 异步读取是否完成（成功或失败都置 true）；保活管理器据此避免与冷启动恢复竞争 */
    private val _initialized = MutableStateFlow(false)
    val initialized: StateFlow<Boolean> = _initialized.asStateFlow()

    /**
     * 模式变更副作用钩子：由 App 注入 container.applyControlMode。
     * [fromRestore] 为 true 表示冷启动数据恢复，只收敛内存状态；
     * 绝不自动启动语音/ADB 服务，也绝不落盘改写用户开关。
     */
    @Volatile
    private var modeApplier: ((ControlMode, Boolean) -> Unit)? = null

    fun setModeApplier(applier: (ControlMode, Boolean) -> Unit) {
        modeApplier = applier
    }

    @Volatile
    private var appContext: Context? = null

    /** 幂等初始化 + 旧数据迁移，App.onCreate 调用 */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        scope.launch {
            try {
                val prefs = runCatching { appContext!!.overlayStoreDataStore.data.first() }.getOrNull()
                    ?: return@launch
                // 预置固定指令按钮只做反序列化兼容：旧数据读出后立即过滤，不再显示。
                val decodedWidgets = prefs[KEY_WIDGETS]?.let { OverlayCodec.decodeWidgets(it) }.orEmpty()
                val v2 = decodedWidgets.filterNot { it.kind == WidgetKind.COMMAND }
                // 过滤后必须写回：否则下一次冷启动仍会读到旧的固定指令按钮
                if (decodedWidgets.size != v2.size) persistWidgetsNow(v2)
                if (v2.isNotEmpty()) {
                    _widgets.value = v2
                } else {
                    val legacy = prefs[KEY_LEGACY]?.let { OverlayCodec.migrateLegacy(it) }.orEmpty()
                        .filterNot { it.kind == WidgetKind.COMMAND }
                    if (legacy.isNotEmpty()) {
                        _widgets.value = legacy
                        persistWidgetsNow(legacy)
                    }
                }
                prefs[KEY_BALL]?.let { OverlayCodec.decodeBall(it) }?.let { _ball.value = it }
                val macrosV2 = prefs[KEY_MACROS_V2]?.let { OverlayCodec.decodeMacros(it) }.orEmpty()
                val restoredMacros = macrosV2.ifEmpty {
                    prefs[KEY_MACROS]?.let { OverlayCodec.decodeMacros(it) }.orEmpty()
                }
                restoredMacros.takeIf { it.isNotEmpty() }?.let { _macros.value = it }
                // control_mode_v2 优先；旧 control_mode_v1 经 fromKey 迁移（MANUAL → ACCESSIBILITY）。
                val restored = ControlMode.fromKey(prefs[KEY_MODE_V2] ?: prefs[KEY_MODE_V1])
                _controlMode.value = restored
                _overlayEnabled.value = prefs[KEY_OVERLAY_ENABLED] ?: true
                _delayProfile.value = MacroDelayProfileCodec.decode(prefs[KEY_DELAY_PROFILE])
                // 任意模式恢复只收敛内存状态；fromRestore=true 保证冷启动不启动服务/语音
                notifyModeApplied(restored, true)
            } finally {
                // 读取成功、DataStore 异常或数据为空都算初始化结束，保活同步不得永久等待
                _initialized.value = true
            }
        }
    }

    // ---------------- 查询 ----------------

    fun isAdded(commandId: Int): Boolean = _widgets.value.any { it.kind == WidgetKind.COMMAND && it.commandId == commandId }

    fun macroByWidgetId(id: String): MacroConfig? =
        OverlayWidget.macroIdOf(id)?.let { macroId -> _macros.value.firstOrNull { it.macroId == macroId } }

    fun nextMacroId(): Long = nextMacroId(_macros.value)

    // ---------------- control mode ----------------

    /** 切换控制模式：更新持久化状态 + 触发真实语音/ADB 链路启停 */
    @Synchronized
    fun setControlMode(mode: ControlMode) {
        if (_controlMode.value == mode) return
        _controlMode.value = mode
        schedulePersist()
        notifyModeApplied(mode)
    }

    /** 通知当前模式已被真实应用；冷启动恢复与 UI 切换共用同一副作用通道 */
    private fun notifyModeApplied(mode: ControlMode, fromRestore: Boolean = false) {
        modeApplier?.invoke(mode, fromRestore)
    }

    // ---------------- overlay 总开关 ----------------

    /** 由宏库/悬浮设置调用：立即停/起悬浮服务并落盘，重开后由服务重新渲染全部悬浮件。 */
    fun setOverlayEnabled(enabled: Boolean) {
        if (_overlayEnabled.value == enabled) return
        _overlayEnabled.value = enabled
        schedulePersist()
        val context = appContext ?: return
        runCatching {
            if (enabled) OverlayControlService.start(context) else OverlayControlService.stop(context)
        }
    }

    // ---------------- 宏延迟策略 ----------------

    /** 三个入口共用：任一页面改动后立即广播给其它页面与执行链。 */
    fun setDelayMode(mode: MacroDelayMode) {
        if (_delayProfile.value.mode == mode) return
        _delayProfile.value = _delayProfile.value.copy(mode = mode)
        schedulePersist()
    }

    fun setUnifiedDelayMs(ms: Long) {
        val safe = ms.coerceIn(0L, MAX_DELAY_MS)
        if (_delayProfile.value.unifiedMs == safe) return
        _delayProfile.value = _delayProfile.value.copy(unifiedMs = safe, mode = MacroDelayMode.UNIFIED)
        schedulePersist()
    }

    fun setQuickDelayMs(ms: Long) {
        val safe = ms.coerceIn(0L, MAX_DELAY_MS)
        if (_delayProfile.value.quickMs == safe) return
        _delayProfile.value = _delayProfile.value.copy(quickMs = safe, mode = MacroDelayMode.QUICK)
        schedulePersist()
    }

    // ---------------- widgets ----------------

    fun removeWidget(id: String) {
        mutateWidgets { current -> current.filterNot { it.id == id } }
    }

    /**
     * 单个按钮的悬浮显示开关：只改 enabled，不删除宏/绑定，也不触碰位置与样式。
     * 服务侧 reconcile 按 enabled 过滤并重建视图，开关状态随 widgets_v2 落盘。
     */
    fun setWidgetEnabled(id: String, enabled: Boolean) {
        mutateWidgets { current -> current.withWidgetEnabled(id, enabled) }
    }

    /** 批量显示/隐藏全部按钮；用于 20+ 指令场景，一次赋值一次落盘。 */
    fun setAllWidgetsEnabled(enabled: Boolean) {
        mutateWidgets { current -> current.withAllWidgetsEnabled(enabled) }
    }

    /** 批量锁定/解锁，避免逐项在 20+ 按钮里找开关。 */
    fun setAllWidgetsLocked(locked: Boolean) {
        mutateWidgets { current -> current.withAllWidgetsLocked(locked) }
    }

    fun updateWidgetLive(id: String, sizeDp: Int, alphaPercent: Int) {
        mutateWidgets { current ->
            current.map {
                if (it.id == id) {
                    it.copy(sizeDp = clampSizeDp(sizeDp), alphaPercent = clampAlpha(alphaPercent))
                } else {
                    it
                }
            }
        }
    }

    fun updateWidgetPosition(id: String, fx: Float, fy: Float) {
        mutateWidgets { current ->
            current.map {
                if (it.id == id) it.copy(fx = clampPos(fx), fy = clampPos(fy)) else it
            }
        }
    }

    fun setWidgetLocked(id: String, locked: Boolean) {
        mutateWidgets { current ->
            current.map { if (it.id == id) it.copy(locked = locked) else it }
        }
    }

    // ---------------- ball ----------------

    fun updateBallLive(sizeDp: Int, alphaPercent: Int) {
        _ball.value = _ball.value.copy(sizeDp = clampSizeDp(sizeDp), alphaPercent = clampAlpha(alphaPercent))
        schedulePersist()
    }

    fun updateBallPosition(fx: Float, fy: Float) {
        _ball.value = _ball.value.copy(fx = clampPos(fx), fy = clampPos(fy))
        schedulePersist()
    }

    fun setBallVisible(visible: Boolean) {
        _ball.value = _ball.value.copy(visible = visible)
        schedulePersist()
    }

    fun setBallLocked(locked: Boolean) {
        _ball.value = _ball.value.copy(locked = locked)
        schedulePersist()
    }

    // ---------------- macros ----------------

    /**
     * 录制完成保存：分配 id、创建对应按钮（右缘堆叠），返回 macroId。
     * [enabled] 由命名时的"创建后显示悬浮按钮"决定，默认显示；关闭只隐藏按钮，宏本身仍可语音触发。
     */
    fun saveMacro(name: String, steps: List<ExecStep>, enabled: Boolean = true): Long {
        val macroId = nextMacroId()
        val macro = MacroConfig(
            macroId = macroId,
            name = OverlayCodec.sanitizeLabel(name),
            steps = steps.take(MacroConfig.MAX_STEPS),
            createdAt = System.currentTimeMillis(),
        )
        _macros.value = _macros.value + macro
        mutateWidgets { current ->
            val fy = 0.28f + current.count { it.enabled } * 0.13f
            current + OverlayWidget(
                id = "macro:$macroId",
                kind = WidgetKind.MACRO,
                macroId = macroId,
                label = macro.name,
                fx = 0.92f,
                fy = fy.coerceAtMost(0.86f),
                enabled = enabled,
            )
        }
        _pendingMacro.value = null
        schedulePersist()
        ensureServicesRunning()
        return macroId
    }

    /** 编辑器保存：覆盖已有宏的名称与步骤，不改变 id 与悬浮按钮位置。 */
    fun updateMacro(macroId: Long, name: String, steps: List<ExecStep>) {
        val safeName = OverlayCodec.sanitizeLabel(name)
        val safeSteps = steps.take(MacroConfig.MAX_STEPS)
        _macros.value = _macros.value.map {
            if (it.macroId == macroId) it.copy(name = safeName, steps = safeSteps) else it
        }
        mutateWidgets { current ->
            current.map { if (it.id == "macro:$macroId") it.copy(label = safeName) else it }
        }
    }

    fun removeMacro(macroId: Long) {
        _macros.value = _macros.value.filterNot { it.macroId == macroId }
        mutateWidgets { current -> current.filterNot { it.id == "macro:$macroId" } }
    }

    fun renameMacro(macroId: Long, name: String) {
        _macros.value = _macros.value.map {
            if (it.macroId == macroId) it.copy(name = OverlayCodec.sanitizeLabel(name)) else it
        }
        mutateWidgets { current ->
            current.map { if (it.id == "macro:$macroId") it.copy(label = OverlayCodec.sanitizeLabel(name)) else it }
        }
    }

    fun stagePendingMacro(steps: List<ExecStep>) {
        _pendingMacro.value = MacroConfig(
            macroId = nextMacroId(),
            name = "新宏",
            steps = steps.take(MacroConfig.MAX_STEPS),
            createdAt = System.currentTimeMillis(),
        )
    }

    fun discardPendingMacro() {
        _pendingMacro.value = null
    }

    // ---------------- 服务拉起 ----------------

    /** 创建/保存后服务未运行时自动拉起（仅前台调用方触发，满足 Android 12+ 限制） */
    fun ensureServicesRunning() {
        // 用户主动关闭悬浮窗后，保存宏/创建按钮不得把悬浮层偷偷拉回来
        if (!_overlayEnabled.value) return
        val context = appContext ?: return
        // 系统拒绝后台启动服务时不能带崩保存宏/创建按钮的整条 UI 流程
        runCatching { OverlayControlService.start(context) }
    }

    // ---------------- 内部 ----------------

    private fun mutateWidgets(op: (List<OverlayWidget>) -> List<OverlayWidget>) {
        _widgets.value = op(_widgets.value)
        schedulePersist()
    }

    /** 滑条高频更新防抖：300ms 内合并为一次落盘 */
    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(300)
            persistAll()
        }
    }

    private fun persistWidgetsNow(list: List<OverlayWidget>) {
        scope.launch {
            writeMutex.withLock {
                runCatching { appContext!!.overlayStoreDataStore.edit { it[KEY_WIDGETS] = OverlayCodec.encodeWidgets(list) } }
            }
        }
    }

    private suspend fun persistAll() {
        val context = appContext ?: return
        val widgetsJson = OverlayCodec.encodeWidgets(_widgets.value)
        val ballJson = OverlayCodec.encodeBall(_ball.value)
        val macrosJson = OverlayCodec.encodeMacros(_macros.value)
        val modeKey = _controlMode.value.name
        val delayKey = MacroDelayProfileCodec.encode(_delayProfile.value)
        writeMutex.withLock {
            runCatching {
                context.overlayStoreDataStore.edit {
                    it[KEY_WIDGETS] = widgetsJson
                    it[KEY_BALL] = ballJson
                    it[KEY_MACROS_V2] = macrosJson
                    it[KEY_MODE_V2] = modeKey
                    // 旧键同步回写，回退老版本时不至于丢失模式选择
                    it[KEY_MODE_V1] = modeKey
                    it[KEY_OVERLAY_ENABLED] = _overlayEnabled.value
                    it[KEY_DELAY_PROFILE] = delayKey
                }
            }
        }
    }

    /** 固定指令已删除：默认不预置任何按钮，只有用户录制/保存的宏才创建按钮 */
    private fun defaultWidgets(): List<OverlayWidget> = emptyList()
}
