package com.aixiaohuadb.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.aixiaohuadb.App
import com.aixiaohuadb.R
import com.aixiaohuadb.di.AppContainer
import com.aixiaohuadb.exec.DisplaySize
import com.aixiaohuadb.recordstudio.CaptureKind
import com.aixiaohuadb.recordstudio.RecordExclusion
import com.aixiaohuadb.recordstudio.RecordPhase
import com.aixiaohuadb.service.OverlayStore
import com.aixiaohuadb.ui.MainActivity
import com.aixiaohuadb.voice.VoiceLifecycleState
import com.aixiaohuadb.voice.session.VoiceSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 悬浮窗宿主（唯一的游戏内悬浮窗服务）。
 *
 * 窗口集合（按开关各自独立）：
 * - Orb：可拖动小球，点击展开控制面板，长按进入布局编辑。
 * - 面板：录制/语音/脚本列表/编辑布局 + 轨上脚本；内容超出时滚动，横竖屏自适应列数。
 * - 独立脚本窗：每个 Standalone pin 一个小按钮，点一下执行对应脚本/组合。
 * - 录制条（仅 ADB 旁路采集时）：暂停/完成/取消；其区域上报给 [RecordExclusion]。
 * - 语音状态条：不可触摸，仅显示。
 *
 * 执行期间由 [PlaybackGate] 选择性地让与脚本点击区域相交的窗口不可触摸。
 */
class OverlayHostService : Service() {

    private enum class PanelMode { Closed, Main, Picker }

    private class Win(val view: View, val lp: WindowManager.LayoutParams, var sig: String, val alwaysPassThrough: Boolean)

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wins = HashMap<String, Win>()
    private var density = 1f
    private var panelMode = PanelMode.Closed
    private var editMode = false
    private var draggingKey: String? = null
    private var recBarX = Int.MIN_VALUE
    private var recBarY = Int.MIN_VALUE
    private var observing = false
    private var lastToast = 0L
    private val renderRunnable = Runnable { render() }

    private val container: AppContainer get() = (application as App).container

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        density = resources.displayMetrics.density
        instance = this
        startAsForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        when (intent?.action) {
            ACTION_HIDE -> OverlayPinStore.updatePrefs { it.copy(masterEnabled = false) }
            ACTION_STOP_RUN -> container.runDispatcher.stopAll()
        }
        if (!observing) {
            observing = true
            observe()
        }
        scheduleRender()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        density = resources.displayMetrics.density
        panelMode = PanelMode.Closed
        clearAll()
        scheduleRender()
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        clearAll()
        RecordExclusion.rect = null
        scope.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    // ───────────────────────── 观察 & 调度 ─────────────────────────

    private fun <T> trigger(flow: Flow<T>) {
        flow.onEach { scheduleRender() }.launchIn(scope)
    }

    private fun observe() {
        trigger(OverlayPinStore.prefs)
        trigger(OverlayPinStore.pins)
        trigger(OverlayPinStore.combos)
        trigger(OverlayStore.macros)
        trigger(container.runDispatcher.running)
        trigger(container.runDispatcher.queued)
        trigger(PlaybackGate.regions)
        trigger(container.recordStudio.draft)
        trigger(container.voiceLifecycle.state)
        trigger(container.voiceSessionMachine.state)
        container.runDispatcher.messages.onEach { msg ->
            val now = System.currentTimeMillis()
            if (msg.isNotBlank() && now - lastToast > 400) {
                lastToast = now
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }.launchIn(scope)
    }

    fun scheduleRender() {
        handler.removeCallbacks(renderRunnable)
        handler.postDelayed(renderRunnable, 16)
    }

    fun setEditMode(on: Boolean) {
        editMode = on
        if (on) panelMode = PanelMode.Closed
        scheduleRender()
    }

    // ───────────────────────── 渲染 ─────────────────────────

    private fun render() {
        if (!Settings.canDrawOverlays(this)) {
            shutdown()
            return
        }
        val prefs = OverlayPinStore.prefs.value
        val draft = container.recordStudio.draft.value
        val recording = draft.phase == RecordPhase.Capture
        val hostBar = recording && draft.captureKind == CaptureKind.Adb && prefs.recordChipVisible
        if (!prefs.masterEnabled && !hostBar) {
            shutdown()
            return
        }
        val showMain = prefs.masterEnabled && !recording
        if (!showMain) {
            editMode = false
            panelMode = PanelMode.Closed
        }
        if (!prefs.orbVisible && panelMode != PanelMode.Closed) panelMode = PanelMode.Closed

        val keep = HashSet<String>()
        val (sw, sh) = DisplaySize.current(this)
        val ins = insets()

        if (showMain) {
            if (editMode) {
                keep += KEY_EDIT
                upsertEditBar(sw, ins)
            }
            if (prefs.orbVisible) {
                keep += KEY_ORB
                upsertOrb(prefs, sw, sh, ins)
                if (panelMode != PanelMode.Closed) {
                    keep += KEY_PANEL
                    upsertPanel(sw, sh, ins)
                }
            }
            val state = pinStates()
            OverlayPinStore.pins.value
                .filter { it.placement == PinPlacement.Standalone && it.visible }
                .forEach { pin ->
                    val name = nameOf(pin) ?: return@forEach
                    keep += pinKey(pin)
                    upsertPin(pin, name, state[pin.id] ?: 0, sw, sh, ins)
                }
            if (prefs.voiceChipVisible) {
                voiceText()?.let { text ->
                    keep += KEY_VOICE
                    upsertVoiceChip(text, ins)
                }
            }
        }
        if (hostBar) {
            keep += KEY_REC
            upsertRecordBar(draft.paused, draft.steps.size, draft.elapsedMs, sw, ins)
        }

        wins.keys.filter { it !in keep }.forEach { removeWindow(it) }
        if (KEY_REC !in keep) RecordExclusion.rect = null
        applyGate(sw, sh)
    }

    private fun shutdown() {
        clearAll()
        RecordExclusion.rect = null
        stopSelf()
    }

    private fun clearAll() {
        wins.keys.toList().forEach { removeWindow(it) }
    }

    private fun removeWindow(key: String) {
        val w = wins.remove(key) ?: return
        runCatching { wm.removeView(w.view) }
    }

    // ───────────────────────── 各窗口 ─────────────────────────

    private fun upsertOrb(prefs: OverlayPrefs, sw: Int, sh: Int, ins: IntArray) {
        val size = dp(ORB_DP)
        val lp = baseParams(size, size)
        positionFromFraction(lp, prefs.orbFx, prefs.orbFy, size, size, sw, sh, ins)
        val running = container.runDispatcher.running.value != null
        val sig = "orb|$editMode|$running|${panelMode}"
        upsert(KEY_ORB, sig, lp) {
            val tv = circleText(if (running) "■" else "小胡", dp(ORB_DP), 0xFF1BB89A.toInt(), 13f)
            if (editMode) tv.background = dashedCircle(0xFF1BB89A.toInt())
            attachTouch(
                view = tv, key = KEY_ORB, canDrag = { true },
                onTap = {
                    panelMode = if (panelMode == PanelMode.Closed) PanelMode.Main else PanelMode.Closed
                    scheduleRender()
                },
                onLongPress = {
                    setEditMode(!editMode)
                },
                onDragEnd = { cx, cy ->
                    val (w, h) = DisplaySize.current(this)
                    OverlayPinStore.updatePrefs { it.copy(orbFx = cx / w, orbFy = cy / h) }
                },
            )
            tv
        }
    }

    private fun upsertPanel(sw: Int, sh: Int, ins: IntArray) {
        val landscape = sw > sh
        val cols = if (landscape) 4 else 2
        val availW = sw - ins[0] - ins[2]
        val panelW = min(dp(if (landscape) 440 else 300), (availW * 0.94f).toInt())
        val maxPanelH = ((sh - ins[1] - ins[3]) * 0.86f).toInt()
        val pins = OverlayPinStore.pins.value.filter { it.placement == PinPlacement.Rail && it.visible }
        val state = pinStates()
        val running = container.runDispatcher.running.value
        val macroSig = OverlayStore.macros.value.joinToString(",") { "${it.macroId}${it.enabled}${it.name}" }
        val comboSig = OverlayPinStore.combos.value.joinToString(",") { "${it.id}${it.name}" }
        val sig = "panel|$panelMode|$landscape|$sw|${pins.joinToString(",") { "${it.id}${it.label}${state[it.id]}" }}|${running?.key}|$macroSig|$comboSig"

        val cur = wins[KEY_PANEL]
        val lp: WindowManager.LayoutParams
        if (cur != null && cur.sig == sig) {
            lp = cur.lp
        } else {
            lp = baseParams(panelW, ViewGroupWrap, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
            cur?.let { removeWindow(KEY_PANEL) }
            val view = buildPanel(cols, panelW, maxPanelH, pins, state)
            view.setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_OUTSIDE) {
                    panelMode = PanelMode.Closed
                    scheduleRender()
                }
                false
            }
            view.measure(
                View.MeasureSpec.makeMeasureSpec(panelW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxPanelH, View.MeasureSpec.AT_MOST),
            )
            placePanel(lp, view.measuredWidth, view.measuredHeight, sw, sh, ins)
            if (runCatching { wm.addView(view, lp) }.isSuccess) {
                wins[KEY_PANEL] = Win(view, lp, sig, false)
            }
            return
        }
        // 内容未变：仅跟随 Orb 位置。
        placePanel(lp, cur!!.view.width.takeIf { it > 0 } ?: panelW, cur.view.height.takeIf { it > 0 } ?: dp(200), sw, sh, ins)
        if (draggingKey == null) runCatching { wm.updateViewLayout(cur.view, lp) }
    }

    private fun placePanel(lp: WindowManager.LayoutParams, w: Int, h: Int, sw: Int, sh: Int, ins: IntArray) {
        val orb = wins[KEY_ORB]?.lp
        val orbSize = dp(ORB_DP)
        val ox = orb?.x ?: (sw - orbSize) / 2
        val oy = orb?.y ?: (sh - orbSize) / 2
        // 优先放在 Orb 水平的一侧（更靠哪边的屏幕空间多就放哪边），纵向夹在安全区内。
        val spaceRight = sw - ins[2] - (ox + orbSize)
        val spaceLeft = ox - ins[0]
        var x = if (spaceRight >= w + dp(8) || spaceRight >= spaceLeft) ox + orbSize + dp(8) else ox - w - dp(8)
        x = x.coerceIn(ins[0], max(ins[0], sw - ins[2] - w))
        var y = oy
        y = y.coerceIn(ins[1], max(ins[1], sh - ins[3] - h))
        lp.x = x
        lp.y = y
    }

    private fun buildPanel(
        cols: Int,
        panelW: Int,
        maxPanelH: Int,
        rail: List<OverlayPin>,
        state: Map<String, Int>,
    ): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xF2080E18.toInt(), dp(16), 0xFF1BB89A.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        val picker = panelMode == PanelMode.Picker
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = if (picker) "脚本列表" else "小胡控制台"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (picker) {
            header.addView(smallButton("返回") {
                panelMode = PanelMode.Main
                scheduleRender()
            })
        }
        header.addView(smallButton("×") {
            panelMode = PanelMode.Closed
            scheduleRender()
        })
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (picker) buildPicker(content, cols) else buildMain(content, cols, rail, state)

        val scroll = CappedScrollView(this, max(dp(120), maxPanelH - dp(56))).apply {
            isVerticalScrollBarEnabled = false
            addView(content, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        return root
    }

    private fun buildMain(content: LinearLayout, cols: Int, rail: List<OverlayPin>, state: Map<String, Int>) {
        val tools = ArrayList<View>()
        tools += panelButton("录制", 0xFFE5484D.toInt()) {
            panelMode = PanelMode.Closed
            container.startRecordFromHud()
            scheduleRender()
        }
        tools += panelButton("语音", 0xFF3E63DD.toInt()) {
            panelMode = PanelMode.Closed
            container.openListenSession()
            scheduleRender()
        }
        tools += panelButton("脚本列表", 0xFF1BB89A.toInt()) {
            panelMode = PanelMode.Picker
            scheduleRender()
        }
        tools += panelButton("编辑布局", 0xFF8E4EC6.toInt()) { setEditMode(true) }
        tools += panelButton("打开小胡", 0xFF52606D.toInt()) {
            panelMode = PanelMode.Closed
            openApp(null)
            scheduleRender()
        }
        if (container.runDispatcher.running.value != null) {
            tools += panelButton("停止脚本", 0xFFD9480F.toInt()) {
                container.runDispatcher.stopAll()
            }
        }
        addGrid(content, tools, cols)

        content.addView(sectionLabel("轨上脚本"))
        if (rail.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "还没有放到轨上的脚本。点「脚本列表」直接运行，或在 App 的脚本库里把脚本设为「轨上」。"
                setTextColor(0xFF9FB0C3.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
        } else {
            val views = rail.mapNotNull { pin ->
                val name = nameOf(pin) ?: return@mapNotNull null
                val st = state[pin.id] ?: 0
                val color = PIN_COLORS[pin.colorIdx.mod(PIN_COLORS.size)].toInt()
                panelButton(pinText(pin.label.ifBlank { name }, st), color) {
                    submit(pin, name)
                }
            }
            addGrid(content, views, cols)
        }
    }

    private fun buildPicker(content: LinearLayout, cols: Int) {
        val macros = OverlayStore.macros.value.filter { it.enabled }
        val combos = OverlayPinStore.combos.value
        if (macros.isEmpty() && combos.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "还没有可运行的脚本，请先录制。"
                setTextColor(0xFF9FB0C3.toInt())
            })
            return
        }
        if (macros.isNotEmpty()) {
            content.addView(sectionLabel("脚本"))
            addGrid(
                content,
                macros.map { m ->
                    panelButton("${m.name} · ${m.steps.size}步", 0xFF243447.toInt()) {
                        panelMode = PanelMode.Closed
                        container.runDispatcher.submit(RunRequest(PinTarget.Macro, m.macroId, m.name))
                        scheduleRender()
                    }
                },
                cols,
            )
        }
        if (combos.isNotEmpty()) {
            content.addView(sectionLabel("组合"))
            addGrid(
                content,
                combos.map { c ->
                    panelButton("${c.name} · ${c.items.size}个", 0xFF4B3B7A.toInt()) {
                        panelMode = PanelMode.Closed
                        container.runDispatcher.submit(RunRequest(PinTarget.Combo, c.id, c.name))
                        scheduleRender()
                    }
                },
                cols,
            )
        }
    }

    private fun upsertPin(pin: OverlayPin, name: String, st: Int, sw: Int, sh: Int, ins: IntArray) {
        val size = dp(pin.sizeDp)
        val lp = baseParams(size, size)
        positionFromFraction(lp, pin.fx, pin.fy, size, size, sw, sh, ins)
        val label = pin.label.ifBlank { name }
        val key = pinKey(pin)
        val sig = "pin|${pin.id}|${pin.sizeDp}|${pin.colorIdx}|$label|$st|$editMode"
        upsert(key, sig, lp) {
            val color = PIN_COLORS[pin.colorIdx.mod(PIN_COLORS.size)].toInt()
            val text = when {
                st == 1 -> "■"
                st >= 2 -> (st - 1).toString()
                else -> shortLabel(label)
            }
            val tv = circleText(text, size, color, if (pin.sizeDp >= 64) 14f else 12f)
            if (st == 1) tv.background = circleBg(color, Color.WHITE, dp(3))
            if (editMode) tv.background = dashedCircle(color)
            attachTouch(
                view = tv, key = key, canDrag = { editMode },
                onTap = {
                    if (editMode) OverlayPinStore.cycleSize(pin.id) else submit(pin, name)
                },
                onLongPress = if (editMode) ({ OverlayPinStore.setMode(pin.target, pin.targetId, PinMode.None) }) else null,
                onDragEnd = { cx, cy ->
                    val (w, h) = DisplaySize.current(this)
                    OverlayPinStore.updatePosition(pin.id, cx / w, cy / h)
                },
            )
            tv
        }
    }

    private fun upsertEditBar(sw: Int, ins: IntArray) {
        val lp = baseParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.x = 0
        lp.y = ins[1] + dp(44)
        upsert(KEY_EDIT, "edit", lp) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(0xF0241B33.toInt(), dp(14), 0xFF8E4EC6.toInt())
                setPadding(dp(12), dp(6), dp(8), dp(6))
            }
            row.addView(TextView(this).apply {
                text = "编辑布局：拖动移动 · 轻点切换大小 · 长按移出"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxWidth = (sw * 0.7f).toInt()
            })
            row.addView(smallButton("完成") { setEditMode(false) })
            row
        }
    }

    private fun voiceText(): String? {
        val life = container.voiceLifecycle.state.value
        if (life != VoiceLifecycleState.RUNNING && life != VoiceLifecycleState.PAUSED && life != VoiceLifecycleState.STARTING) return null
        val s = container.voiceSessionMachine.state.value
        return when {
            life == VoiceLifecycleState.PAUSED || s == VoiceSessionState.Paused -> "⏸ 语音已暂停"
            life == VoiceLifecycleState.STARTING -> "● 语音启动中"
            s == VoiceSessionState.ListeningWindow || s == VoiceSessionState.Continuous -> "● 聆听中"
            s == VoiceSessionState.Executing -> "● 执行中"
            s == VoiceSessionState.IdleReady -> "● 语音待命"
            else -> "● 语音"
        }
    }

    private fun upsertVoiceChip(text: String, ins: IntArray) {
        val lp = baseParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.x = 0
        lp.y = ins[1] + dp(4)
        upsert(KEY_VOICE, "voice|$text", lp, passThrough = true) {
            TextView(this).apply {
                this.text = text
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = rounded(0xCC0B1220.toInt(), dp(12), 0x00000000)
                setPadding(dp(10), dp(3), dp(10), dp(3))
                alpha = 0.9f
            }
        }
    }

    private fun upsertRecordBar(paused: Boolean, count: Int, elapsedMs: Long, sw: Int, ins: IntArray) {
        val lp = baseParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        if (recBarX == Int.MIN_VALUE) {
            recBarX = max(ins[0], sw - ins[2] - dp(250))
            recBarY = ins[1] + dp(8)
        }
        lp.x = recBarX
        lp.y = recBarY
        upsert(KEY_REC, "rec|$paused", lp) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(0xF0280C0C.toInt(), dp(16), 0xFFE5484D.toInt())
                setPadding(dp(10), dp(4), dp(6), dp(4))
            }
            val label = TextView(this).apply {
                tag = "label"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, 0, dp(6), 0)
            }
            row.addView(label)
            row.addView(smallButton(if (paused) "继续" else "暂停") { container.recordStudio.togglePause() })
            row.addView(smallButton("完成") {
                container.recordStudio.stopCapture()
                com.aixiaohuadb.ui.record.bringStudioToFront(this)
            })
            row.addView(smallButton("取消") { container.recordStudio.discard() })
            attachTouch(
                view = row, key = KEY_REC, canDrag = { true },
                onTap = {}, onLongPress = null,
                onDragEnd = { _, _ -> },
                onMoved = { x, y ->
                    recBarX = x
                    recBarY = y
                    publishRecRect()
                },
            )
            row.post { publishRecRect() }
            row
        }
        wins[KEY_REC]?.view?.findViewWithTag<TextView>("label")?.text =
            (if (paused) "⏸ 已暂停 " else "● 录制中 ") + "${count}步 ${formatElapsed(elapsedMs)}"
    }

    private fun publishRecRect() {
        val v = wins[KEY_REC]?.view ?: return
        if (v.width <= 0) return
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        RecordExclusion.rect = Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
    }

    // ───────────────────────── 通用：窗口 upsert / 拖动 / 门控 ─────────────────────────

    private fun upsert(
        key: String,
        sig: String,
        lp: WindowManager.LayoutParams,
        passThrough: Boolean = false,
        build: () -> View,
    ) {
        val cur = wins[key]
        if (cur != null && cur.sig == sig) {
            if (draggingKey == null) {
                cur.lp.x = lp.x
                cur.lp.y = lp.y
                cur.lp.gravity = lp.gravity
                runCatching { wm.updateViewLayout(cur.view, cur.lp) }
            }
            return
        }
        if (cur != null) removeWindow(key)
        val view = build()
        if (runCatching { wm.addView(view, lp) }.isSuccess) {
            wins[key] = Win(view, lp, sig, passThrough)
        }
    }

    private fun applyGate(sw: Int, sh: Int) {
        val regions = PlaybackGate.regions.value
        val margin = dp(10)
        wins.forEach { (_, w) ->
            if (w.alwaysPassThrough) return@forEach
            val vw = if (w.view.width > 0) w.view.width else w.lp.width.coerceAtLeast(dp(48))
            val vh = if (w.view.height > 0) w.view.height else w.lp.height.coerceAtLeast(dp(48))
            val left = w.lp.x
            val top = w.lp.y
            val blocked = regions.any { r ->
                val rl = r.left * sw - margin
                val rr = r.right * sw + margin
                val rt = r.top * sh - margin
                val rb = r.bottom * sh + margin
                left < rr && left + vw > rl && top < rb && top + vh > rt
            }
            val has = (w.lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            if (blocked != has) {
                w.lp.flags = if (blocked) {
                    w.lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    w.lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                }
                w.view.alpha = if (blocked) 0.35f else 1f
                runCatching { wm.updateViewLayout(w.view, w.lp) }
            }
        }
    }

    @Suppress("ClickableViewAccessibility")
    private fun attachTouch(
        view: View,
        key: String,
        canDrag: () -> Boolean,
        onTap: () -> Unit,
        onLongPress: (() -> Unit)?,
        onDragEnd: (cx: Float, cy: Float) -> Unit,
        onMoved: ((x: Int, y: Int) -> Unit)? = null,
    ) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longFired = false
        val longRunnable = Runnable {
            longFired = true
            onLongPress?.invoke()
        }
        view.setOnTouchListener { v, ev ->
            val w = wins[key]
            val lp = w?.lp ?: return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    longFired = false
                    if (onLongPress != null) handler.postDelayed(longRunnable, 600)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && canDrag() && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        draggingKey = key
                        handler.removeCallbacks(longRunnable)
                    }
                    if (dragging) {
                        val (sw, sh) = DisplaySize.current(this)
                        val ins = insets()
                        val vw = if (v.width > 0) v.width else lp.width
                        val vh = if (v.height > 0) v.height else lp.height
                        lp.x = (startX + dx).toInt().coerceIn(ins[0], max(ins[0], sw - ins[2] - vw))
                        lp.y = (startY + dy).toInt().coerceIn(ins[1], max(ins[1], sh - ins[3] - vh))
                        runCatching { wm.updateViewLayout(v, lp) }
                        onMoved?.invoke(lp.x, lp.y)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longRunnable)
                    if (dragging) {
                        draggingKey = null
                        val vw = if (v.width > 0) v.width else lp.width
                        val vh = if (v.height > 0) v.height else lp.height
                        onDragEnd(lp.x + vw / 2f, lp.y + vh / 2f)
                    } else if (ev.actionMasked == MotionEvent.ACTION_UP && !longFired) {
                        onTap()
                    }
                    dragging = false
                    true
                }
                else -> true
            }
        }
    }

    private fun baseParams(w: Int, h: Int, extraFlags: Int = 0): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                extraFlags,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return lp
    }

    private fun positionFromFraction(
        lp: WindowManager.LayoutParams,
        fx: Float,
        fy: Float,
        w: Int,
        h: Int,
        sw: Int,
        sh: Int,
        ins: IntArray,
    ) {
        lp.x = (fx * sw - w / 2f).toInt().coerceIn(ins[0], max(ins[0], sw - ins[2] - w))
        lp.y = (fy * sh - h / 2f).toInt().coerceIn(ins[1], max(ins[1], sh - ins[3] - h))
    }

    private fun insets(): IntArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            return intArrayOf(i.left, i.top, i.right, i.bottom)
        }
        return intArrayOf(0, dp(24), 0, dp(24))
    }

    // ───────────────────────── 业务 ─────────────────────────

    private fun nameOf(pin: OverlayPin): String? = when (pin.target) {
        PinTarget.Macro -> OverlayStore.macros.value.firstOrNull { it.macroId == pin.targetId }?.name
        PinTarget.Combo -> OverlayPinStore.comboById(pin.targetId)?.name
    }

    /** pinId → 0 空闲 / 1 运行中 / n>=2 排队第 n-1 位。 */
    private fun pinStates(): Map<String, Int> {
        val out = HashMap<String, Int>()
        container.runDispatcher.running.value?.let { out[OverlayPin.idFor(it.target, it.targetId)] = 1 }
        container.runDispatcher.queued.value.forEachIndexed { i, r ->
            out.putIfAbsent(OverlayPin.idFor(r.target, r.targetId), i + 2)
        }
        return out
    }

    private fun submit(pin: OverlayPin, name: String) {
        container.runDispatcher.submit(RunRequest(pin.target, pin.targetId, name))
    }

    private fun pinText(label: String, st: Int): String = when {
        st == 1 -> "■ $label"
        st >= 2 -> "#${st - 1} $label"
        else -> label
    }

    private fun shortLabel(label: String): String {
        val t = label.trim()
        if (t.isEmpty()) return "?"
        val cps = t.codePointCount(0, t.length)
        val ascii = t.all { it.code < 128 }
        val n = if (ascii) min(3, cps) else min(2, cps)
        return t.substring(0, t.offsetByCodePoints(0, n))
    }

    private fun openApp(route: String?) {
        val i = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (route != null) putExtra(OverlayHost.EXTRA_START_ROUTE, route)
        }
        runCatching { startActivity(i) }
    }

    private fun formatElapsed(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    // ───────────────────────── 视图工具 ─────────────────────────

    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private fun rounded(fill: Int, radius: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius.toFloat()
        if (Color.alpha(stroke) > 0) setStroke(dp(1), stroke)
    }

    private fun circleBg(fill: Int, stroke: Int, strokeW: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        setStroke(strokeW, stroke)
    }

    private fun dashedCircle(fill: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        setStroke(dp(2), 0xFFFFD166.toInt(), dp(4).toFloat(), dp(3).toFloat())
    }

    private fun circleText(text: String, size: Int, fill: Int, sp: Float): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        background = circleBg(fill, 0x66FFFFFF, dp(1))
        elevation = dp(4).toFloat()
    }

    private fun smallButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        background = rounded(0x33FFFFFF, dp(10), 0x00000000)
        setPadding(dp(10), dp(5), dp(10), dp(5))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) }
        setOnClickListener { onClick() }
    }

    private fun panelButton(text: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        minHeight = dp(40)
        background = rounded(color, dp(10), 0x00000000)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        setOnClickListener { onClick() }
    }

    private fun sectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFF9FB0C3.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setPadding(dp(2), dp(10), 0, dp(4))
    }

    private fun addGrid(parent: LinearLayout, items: List<View>, cols: Int) {
        var i = 0
        while (i < items.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                val cell: View = items.getOrNull(i + c) ?: View(this)
                row.addView(
                    cell,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    },
                )
            }
            parent.addView(row, LinearLayout.LayoutParams(-1, -2))
            i += cols
        }
    }

    private class CappedScrollView(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = View.MeasureSpec.getMode(heightMeasureSpec)
            val size = View.MeasureSpec.getSize(heightMeasureSpec)
            val cap = if (mode == View.MeasureSpec.UNSPECIFIED) maxHeightPx else min(size, maxHeightPx)
            super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST))
        }
    }

    // ───────────────────────── 前台通知 ─────────────────────────

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "悬浮窗", NotificationManager.IMPORTANCE_MIN).apply {
                    setShowBadge(false)
                    description = "游戏内悬浮窗运行中"
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(OverlayHost.EXTRA_START_ROUTE, OverlayHost.ROUTE_OVERLAY)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val hide = PendingIntent.getService(
            this, 2, Intent(this, OverlayHostService::class.java).setAction(ACTION_HIDE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 3, Intent(this, OverlayHostService::class.java).setAction(ACTION_STOP_RUN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_overlay_controller_silhouette)
            .setContentTitle("小胡悬浮窗运行中")
            .setContentText("点按进入悬浮窗管理")
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .addAction(0, "隐藏悬浮窗", hide)
            .addAction(0, "停止脚本", stop)
            .build()
        runCatching { startForeground(NOTIF_ID, n) }
    }

    companion object {
        @Volatile
        var instance: OverlayHostService? = null
            internal set

        val running: Boolean get() = instance != null

        const val ACTION_HIDE = "com.aixiaohuadb.overlay.HIDE"
        const val ACTION_STOP_RUN = "com.aixiaohuadb.overlay.STOP_RUN"
        private const val CHANNEL_ID = "overlay_host_v2"
        private const val NOTIF_ID = 4101
        private const val ORB_DP = 52
        private const val KEY_ORB = "orb"
        private const val KEY_PANEL = "panel"
        private const val KEY_EDIT = "edit"
        private const val KEY_VOICE = "voice"
        private const val KEY_REC = "rec"
        private const val ViewGroupWrap = WindowManager.LayoutParams.WRAP_CONTENT

        private fun pinKey(pin: OverlayPin) = "pin:${pin.id}"
    }
}
