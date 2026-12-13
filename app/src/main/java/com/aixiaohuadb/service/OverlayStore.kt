package com.aixiaohuadb.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aixiaohuadb.exec.ExecStep
import com.aixiaohuadb.exec.MacroKeyBindings
import com.aixiaohuadb.exec.MacroKeyTrigger
import com.aixiaohuadb.monitor.Diagnostics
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

private val Context.overlayStoreDataStore: DataStore<Preferences> by preferencesDataStore(name = "overlay_store")

/**
 * 悬浮控制中心唯一数据源：widgets（球外全部按钮）+ ball + macros。
 * 内存 StateFlow 即时生效，落盘异步 + 防抖；Service 与设置页共享同一实例。
 * 项目未发布，只读取当前格式 key；不存在旧格式迁移或回滚回写。
 */
object OverlayStore {
    private val KEY_WIDGETS = stringPreferencesKey("widgets_v3")
    private val KEY_BALL = stringPreferencesKey("ball_v2")
    private val KEY_MACROS = stringPreferencesKey("macros_v3")
    private val KEY_KEY_BINDINGS = stringPreferencesKey("key_bindings_v1")
    private val KEY_MODE = stringPreferencesKey("control_mode_v3")
    private val KEY_OVERLAY_ENABLED = booleanPreferencesKey("overlay_enabled_v2")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private var persistJob: Job? = null

    private val _widgets = MutableStateFlow(defaultWidgets())
    val widgets: StateFlow<List<OverlayWidget>> = _widgets.asStateFlow()

    private val _ball = MutableStateFlow(BallConfig())
    val ball: StateFlow<BallConfig> = _ball.asStateFlow()

    private val _macros = MutableStateFlow(emptyList<MacroConfig>())
    val macros: StateFlow<List<MacroConfig>> = _macros.asStateFlow()

    /** 宏级按键绑定：每个监听按键只指向一个宏，触发时执行整条宏。 */
    private val _keyBindings = MutableStateFlow(MacroKeyBindings.EMPTY)
    val keyBindings: StateFlow<MacroKeyBindings> = _keyBindings.asStateFlow()

    /** 录制完成待命名宏；命名失败时设置页兜底保存 */
    private val _pendingMacro = MutableStateFlow<MacroConfig?>(null)
    val pendingMacro: StateFlow<MacroConfig?> = _pendingMacro.asStateFlow()

    /** 控制模式：默认 ACCESSIBILITY（手动、非语音）。 */
    private val _controlMode = MutableStateFlow(ControlMode.DEFAULT)
    val controlMode: StateFlow<ControlMode> = _controlMode.asStateFlow()

    /**
     * 悬浮窗总开关：关闭时移除全部悬浮球/宏按钮，并阻止保存宏等路径偷偷把服务拉起。
     * 录制层由无障碍服务独立持有，不受此开关影响。
     */
    private val _overlayEnabled = MutableStateFlow(true)
    val overlayEnabled: StateFlow<Boolean> = _overlayEnabled.asStateFlow()

    /** 异步读取是否完成（成功或失败都置 true）；保活管理器据此避免与冷启动恢复竞争 */
    private val _initialized = MutableStateFlow(false)
    val initialized: StateFlow<Boolean> = _initialized.asStateFlow()

    /** 异步读取是否真正成功；空宏列表未必等于用户删光宏，冷启动别名重派生依赖此判定。 */
    private val _restoreSucceeded = MutableStateFlow(false)
    val restoreSucceeded: StateFlow<Boolean> = _restoreSucceeded.asStateFlow()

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

    /** 幂等初始化；只读取当前格式，解析失败保持默认值并写入诊断日志 */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        scope.launch {
            var ok = false
            try {
                val prefs = runCatching { appContext!!.overlayStoreDataStore.data.first() }.getOrNull()
                if (prefs == null) return@launch
                runCatching {
                    prefs[KEY_WIDGETS]?.let { OverlayCodec.decodeWidgets(it) }?.let { _widgets.value = it }
                    prefs[KEY_BALL]?.let { OverlayCodec.decodeBall(it) }?.let { _ball.value = it }
                    prefs[KEY_MACROS]?.let { OverlayCodec.decodeMacros(it) }?.let { _macros.value = it }
                    prefs[KEY_KEY_BINDINGS]?.let { MacroKeyBindings.decode(it) }
                        ?.let { _keyBindings.value = it.prune(_macros.value.map { macro -> macro.macroId }.toSet()) }
                    val restored = ControlMode.fromKey(prefs[KEY_MODE])
                    _controlMode.value = restored
                    _overlayEnabled.value = prefs[KEY_OVERLAY_ENABLED] ?: true
                    // 任意模式恢复只收敛内存状态；fromRestore=true 保证冷启动不启动服务/语音
                    notifyModeApplied(restored, true)
                    ok = true
                }.onFailure {
                    Diagnostics.record("overlay", "restore_failed", it.message?.take(80).orEmpty())
                }
            } finally {
                // 数据先写、就绪信号最后发布：initialized 的 collector 被唤醒后
                // 读到的 restoreSucceeded 必须已是最终值，避免冷启动重派生被保守跳过。
                _restoreSucceeded.value = ok
                _initialized.value = true
            }
        }
    }

    // ---------------- 查询 ----------------

    fun macroByWidgetId(id: String): MacroConfig? =
        OverlayWidget.macroIdOf(id)?.let { macroId -> _macros.value.firstOrNull { it.macroId == macroId } }

    /**
     * 按键映射查询：绑定表是唯一真源；宏被删除或停用时视为未绑定，
     * 这样系统原音量/媒体行为不会被“空映射”吞掉。
     */
    fun hasAnyKeyBinding(): Boolean =
        MacroKeyTrigger.entries.any { targetMacroFor(it) != null }

    fun hasKeyBinding(trigger: MacroKeyTrigger): Boolean = targetMacroFor(trigger) != null

    /** 返回绑定目标宏；目标不存在或已停用时返回 null。 */
    fun targetMacroFor(trigger: MacroKeyTrigger): MacroConfig? {
        val macroId = _keyBindings.value.target(trigger) ?: return null
        return _macros.value.firstOrNull { it.macroId == macroId && it.enabled }
    }

    fun setKeyBinding(trigger: MacroKeyTrigger, macroId: Long?) {
        val target = macroId?.takeIf { id -> _macros.value.any { it.macroId == id } }
        _keyBindings.value = _keyBindings.value.with(trigger, target)
        schedulePersist()
    }

    /** 批量导入时合并绑定；传入的宏 id 必须已完成重映射。 */
    fun mergeKeyBindings(bindings: Map<MacroKeyTrigger, Long>) {
        if (bindings.isEmpty()) return
        var next = _keyBindings.value
        bindings.forEach { (trigger, macroId) -> next = next.with(trigger, macroId) }
        _keyBindings.value = next.prune(_macros.value.map { it.macroId }.toSet())
        schedulePersist()
    }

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
        // 先写本字段，再推 PinStore；PinStore.updatePrefs 在 master 变化时会 mirror 回来（幂等）。
        mirrorOverlayEnabled(enabled)
        runCatching { com.aixiaohuadb.overlay.OverlayPinStore.setMasterEnabled(enabled) }
    }

    /**
     * 仅由 OverlayPinStore 在 masterEnabled 变更时调用：同步遗留 overlayEnabled 字段，
     * 不再回写 PinStore，避免递归。
     */
    fun mirrorOverlayEnabled(enabled: Boolean) {
        if (_overlayEnabled.value == enabled) return
        _overlayEnabled.value = enabled
        schedulePersist()
    }

    // ---------------- widgets ----------------

    fun removeWidget(id: String) {
        mutateWidgets { current -> current.filterNot { it.id == id } }
    }

    /**
     * 单个按钮的悬浮显示开关：只改 enabled，不删除宏/绑定，也不触碰位置与样式。
     * 服务侧 reconcile 按 enabled 过滤并重建视图，开关状态随 widgets_v3 落盘。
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
     * [enabled] 由命名时的"创建后显示悬浮按钮"决定：写入 OverlayPinStore 的 Standalone/None，
     * 并镜像遗留 OverlayWidget；live HUD 只读 PinStore。
     * 宏本身默认启用，总开关在宏列表单独控制。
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
        // 遗留 widgets 仅作备份镜像；HUD 真源是 PinStore。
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
        applyShowOnOverlayPin(macroId, enabled)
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

    /**
     * 宏总开关：停用后按键绑定、悬浮按钮、面板与语音绑定都不触发，但配置保留。
     * 按钮悬浮显示由 widgets.enabled 单独控制，两者互不影响。
     */
    fun setMacroEnabled(macroId: Long, enabled: Boolean) {
        _macros.value = _macros.value.map {
            if (it.macroId == macroId) it.copy(enabled = enabled) else it
        }
        schedulePersist()
    }

    /** 导入到新宏：调用方已分配好唯一 id；同时创建对应悬浮 pin（及遗留 widget 镜像）。 */
    fun addImportedMacro(macro: MacroConfig) {
        val safe = macro.copy(
            name = OverlayCodec.sanitizeLabel(macro.name),
            steps = macro.steps.take(MacroConfig.MAX_STEPS),
        )
        _macros.value = _macros.value + safe
        mutateWidgets { current ->
            val fy = 0.28f + current.count { it.enabled } * 0.13f
            current + OverlayWidget(
                id = "macro:${safe.macroId}",
                kind = WidgetKind.MACRO,
                macroId = safe.macroId,
                label = safe.name,
                fx = 0.92f,
                fy = fy.coerceAtMost(0.86f),
                enabled = safe.enabled,
            )
        }
        applyShowOnOverlayPin(safe.macroId, safe.enabled)
    }

    /** 导入到已有宏：保留 id 与按钮位置，只替换名称、步骤和启用状态。 */
    fun replaceImportedMacro(macroId: Long, name: String, steps: List<ExecStep>, enabled: Boolean) {
        val safeName = OverlayCodec.sanitizeLabel(name)
        _macros.value = _macros.value.map {
            if (it.macroId == macroId) {
                it.copy(name = safeName, steps = steps.take(MacroConfig.MAX_STEPS), enabled = enabled)
            } else {
                it
            }
        }
        mutateWidgets { current ->
            current.map { if (it.id == "macro:$macroId") it.copy(label = safeName) else it }
        }
    }

    fun removeMacro(macroId: Long) {
        _macros.value = _macros.value.filterNot { it.macroId == macroId }
        _keyBindings.value = _keyBindings.value.prune(_macros.value.map { it.macroId }.toSet())
        mutateWidgets { current -> current.filterNot { it.id == "macro:$macroId" } }
        runCatching {
            com.aixiaohuadb.overlay.OverlayPinStore.removeByTarget(
                com.aixiaohuadb.overlay.PinTarget.Macro,
                macroId,
            )
        }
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

    // ---------------- 脚本备份 / 还原 ----------------

    /** 导出当前全部悬浮配置；调用方负责编码与校验。总开关以 PinStore 为准。 */
    fun snapshotForBackup(): OverlayBackupSnapshot {
        val pinSnap = runCatching {
            com.aixiaohuadb.overlay.OverlayPinStore.snapshotForBackup()
        }.getOrElse {
            com.aixiaohuadb.overlay.OverlayPinBackupSnapshot(
                pins = emptyList(),
                combos = emptyList(),
                prefs = com.aixiaohuadb.overlay.OverlayPrefs(masterEnabled = _overlayEnabled.value),
            )
        }
        return OverlayBackupSnapshot(
            widgets = _widgets.value,
            ball = _ball.value,
            macros = _macros.value,
            keyBindings = _keyBindings.value,
            controlMode = _controlMode.value,
            overlayEnabled = pinSnap.prefs.masterEnabled,
            pins = pinSnap.pins,
            combos = pinSnap.combos,
            pinPrefs = pinSnap.prefs,
        )
    }

    /** 导入前必须已完成整包校验；这里一次性替换内存状态，随后由调用方触发立即落盘。 */
    @Synchronized
    fun replaceFromBackup(snapshot: OverlayBackupSnapshot) {
        _widgets.value = snapshot.widgets
        _ball.value = snapshot.ball
        _macros.value = snapshot.macros
        _keyBindings.value = snapshot.keyBindings.prune(snapshot.macros.map { it.macroId }.toSet())
        _controlMode.value = snapshot.controlMode
        _overlayEnabled.value = snapshot.overlayEnabled
        _pendingMacro.value = null
        notifyModeApplied(snapshot.controlMode)
    }

    /** 「创建后显示悬浮按钮」→ live PinStore；opt-out 保持 None。 */
    private fun applyShowOnOverlayPin(macroId: Long, showOnOverlay: Boolean) {
        runCatching {
            com.aixiaohuadb.overlay.OverlayPinStore.setMode(
                com.aixiaohuadb.overlay.PinTarget.Macro,
                macroId,
                if (showOnOverlay) {
                    com.aixiaohuadb.overlay.PinMode.Standalone
                } else {
                    com.aixiaohuadb.overlay.PinMode.None
                },
            )
        }
    }

    /** 等待防抖写入完成后立即落盘，供导入回执确认一致性。 */
    suspend fun persistNow() {
        persistJob?.cancel()
        persistAll()
    }

    // ---------------- 服务拉起 ----------------

    /** 创建/保存后服务未运行时自动拉起（仅前台调用方触发，满足 Android 12+ 限制） */
    fun ensureServicesRunning() {
        // 悬浮窗宿主由 AppContainer 按 OverlayPinStore 开关同步启停；这里无需再拉起。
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

    private suspend fun persistAll() {
        val context = appContext ?: return
        val widgetsRaw = OverlayCodec.encodeWidgets(_widgets.value)
        val ballRaw = OverlayCodec.encodeBall(_ball.value)
        val macrosRaw = OverlayCodec.encodeMacros(_macros.value)
        val keyBindingsRaw = _keyBindings.value.encode()
        val modeKey = _controlMode.value.name
        writeMutex.withLock {
            runCatching {
                context.overlayStoreDataStore.edit {
                    it[KEY_WIDGETS] = widgetsRaw
                    it[KEY_BALL] = ballRaw
                    it[KEY_MACROS] = macrosRaw
                    it[KEY_KEY_BINDINGS] = keyBindingsRaw
                    it[KEY_MODE] = modeKey
                    it[KEY_OVERLAY_ENABLED] = _overlayEnabled.value
                }
            }.onFailure {
                Diagnostics.record("overlay", "persist_failed", it.message?.take(80).orEmpty())
            }
        }
    }

    /** 默认不预置按钮，只有用户录制/保存的宏才创建按钮。 */
    private fun defaultWidgets(): List<OverlayWidget> = emptyList()
}
