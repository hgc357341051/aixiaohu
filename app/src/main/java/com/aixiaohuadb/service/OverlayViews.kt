package com.aixiaohuadb.service

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Switch
import androidx.core.content.ContextCompat
import com.aixiaohuadb.R
import com.aixiaohuadb.service.MacroDelayMode
import com.aixiaohuadb.service.MacroDelayProfile
import com.aixiaohuadb.service.MACRO_QUICK_DELAYS_MS
import com.aixiaohuadb.service.formatDelayMs

/** 悬浮控件视图工厂与样式；参数调整通过回调交回服务处理 */
internal object OverlayViews {
    private const val PANEL_BG = 0xF2121A2A.toInt()
    private const val PANEL_STROKE = 0x8C5EEAD4.toInt()
    private const val PANEL_STROKE_BRIGHT = 0xFF5EEAD4.toInt()
    private const val BALL_CENTER = 0xFF22D3EE.toInt()
    private const val BALL_EDGE = 0xFF0E7490.toInt()
    private const val BALL_MODE_ACCESSIBILITY = 0xFF5EEAD4.toInt()
    private const val BALL_MODE_VOICE = 0xFF22D3EE.toInt()
    private const val BALL_MODE_ADB = 0xFF34D399.toInt()
    private const val BALL_MODE_DISABLED = 0xFF94A3B8.toInt()
    private const val CAPTURE_BG = 0x66121A2A.toInt()
    private const val MARKER_BG = 0xFF5EEAD4.toInt()
    private const val OK_FLASH = 0xFF22C55E.toInt()
    private const val FAIL_FLASH = 0xFFEF4444.toInt()
    private const val INK = 0xFFE6EDF5.toInt()
    private const val MUTED = 0xFFA9B8CA.toInt()

    private fun dp(context: Context, v: Float): Int =
        (v * context.resources.displayMetrics.density).toInt()

    private fun rounded(context: Context, radiusDp: Float, bg: Int, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(bg)
            setStroke(dp(context, 1.2f), stroke)
        }

    /** 悬浮球：径向渐变球体 + 模式色描边，比纯色方块更精致 */
    private fun ballDrawable(context: Context, mode: ControlMode, enabled: Boolean): android.graphics.drawable.Drawable {
        val icon = androidx.core.content.ContextCompat.getDrawable(
            context,
            if (enabled) R.drawable.ic_overlay_controller else R.drawable.ic_overlay_controller_disabled,
        )
        val base = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x33121A2A.toInt())
            setStroke(dp(context, 2f), when {
                !enabled -> BALL_MODE_DISABLED
                mode == ControlMode.VOICE -> BALL_MODE_VOICE
                mode == ControlMode.ADB -> BALL_MODE_ADB
                else -> BALL_MODE_ACCESSIBILITY
            })
        }
        return icon?.let { LayerDrawable(arrayOf(base, it)) } ?: base
    }

    // ---------------- 悬浮球 ----------------

    fun createBall(context: Context): TextView = TextView(context).apply {
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        includeFontPadding = false
    }

    fun applyBallStyle(
        context: Context,
        view: TextView,
        params: WindowManager.LayoutParams,
        cfg: BallConfig,
        mode: ControlMode = ControlMode.DEFAULT,
        voiceEnabled: Boolean = true,
    ) {
        val sizePx = dp(context, cfg.sizeDp.toFloat())
        view.text = when (mode) {
            ControlMode.VOICE -> if (voiceEnabled) "胡" else "启"
            ControlMode.ADB -> "ADB"
            ControlMode.ACCESSIBILITY -> "手"
        }
        view.textSize = cfg.sizeDp * 0.22f
        view.alpha = cfg.alphaPercent / 100f
        view.background = ballDrawable(context, mode, voiceEnabled)
        params.width = sizePx
        params.height = sizePx
    }

    // ---------------- 指令/宏按钮 ----------------

    fun createButton(context: Context): TextView = TextView(context).apply {
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        includeFontPadding = false
    }

    fun applyButtonStyle(context: Context, view: TextView, params: WindowManager.LayoutParams, w: OverlayWidget) {
        val sizePx = dp(context, w.sizeDp.toFloat())
        val isCircle = w.label.length <= 2
        view.text = w.label
        view.textSize = if (isCircle) w.sizeDp * 0.30f else w.sizeDp * 0.20f
        view.alpha = w.alphaPercent / 100f
        val pad = dp(context, w.sizeDp * 0.08f)
        view.setPadding(pad, pad, pad, pad)
        view.background = rounded(context, if (isCircle) w.sizeDp / 2f else 16f, PANEL_BG, PANEL_STROKE)
        params.width = sizePx
        params.height = sizePx
    }

    /** 执行结果闪色；restore 由服务在 600ms 后回调还原正常样式 */
    fun flash(view: TextView, ok: Boolean, context: Context, labelLen: Int, radiusForSize: Int) {
        val isCircle = labelLen <= 2
        view.background = rounded(
            context,
            if (isCircle) radiusForSize / 2f else 16f,
            PANEL_BG,
            if (ok) OK_FLASH else FAIL_FLASH,
        )
    }

    // ---------------- 调节面板 ----------------

    class PanelCallbacks(
        val onSelectTarget: (String?) -> Unit,
        val onTargetFilterChange: (Int) -> Unit,
        val onSizeChange: (Int) -> Unit,
        val onAlphaChange: (Int) -> Unit,
        val onLockChange: (Boolean) -> Unit,
        val onBallVisibleChange: (Boolean) -> Unit,
        /** 选中宏按钮时的显隐；只隐藏悬浮件，宏与绑定保留。 */
        val onWidgetVisibleChange: (Boolean) -> Unit,
        val onDelayModeChange: (MacroDelayMode) -> Unit,
        val onUnifiedDelayMsChange: (Long) -> Unit,
        val onQuickDelayMsChange: (Long) -> Unit,
        val onModeChange: (ControlMode) -> Unit,
        val onVoiceBlocked: () -> Unit,
        val onPauseVoice: () -> Unit,
        val onResumeVoice: () -> Unit,
        val onStartRecord: () -> Unit,
        val onOpenSettings: () -> Unit,
        val onClose: () -> Unit,
        /** 页签切换/折叠仅改变本 View 内部可见性，回调用于让服务记住状态，跨重建不丢失。 */
        val onTabChange: (Int) -> Unit = {},
        val onToggleFold: () -> Unit = {},
    )

    /** 面板句柄：滑条文案在拖动中实时更新，不重建面板 */
    class PanelHolder(
        val root: LinearLayout,
        /** 仅头部可拖动，避免滑条/开关被手势误判为拖动。 */
        val dragHandle: View,
        val sizeLabel: TextView,
        val alphaLabel: TextView,
        val statusText: TextView,
        val voiceRow: LinearLayout,
    )

    /**
     * 游戏内调节面板。targets: (widgetId, label)，widgetId=null 表示悬浮球。
     * current 值用于初始化滑条/开关位置。
     */
    fun createPanel(
        context: Context,
        targets: List<Pair<String?, String>>,
        selectedId: String?,
        sizeDp: Int,
        alphaPercent: Int,
        locked: Boolean,
        ballVisible: Boolean,
        /** 当前选中宏按钮的显隐；选中悬浮球时忽略。 */
        widgetVisible: Boolean,
        /** 目标筛选：0 全部 / 1 显示中 / 2 已隐藏。 */
        targetFilter: Int,
        delayProfile: MacroDelayProfile,
        mode: ControlMode,
        statusText: String,
        voicePaused: Boolean,
        voiceEnabled: Boolean,
        /** 当前页签：0 常用 / 1 指令 / 2 设置。 */
        panelTab: Int = 0,
        /** 折叠后只保留标题拖拽条，进一步减少遮挡。 */
        folded: Boolean = false,
        /** 内容区高度上限（px）；由服务按屏幕高度计算，横屏也不会溢出。 */
        maxContentHeightPx: Int = Int.MAX_VALUE,
        cbs: PanelCallbacks,
    ): PanelHolder {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(context, 16f, PANEL_BG, PANEL_STROKE)
            setPadding(dp(context, 16f), dp(context, 14f), dp(context, 16f), dp(context, 14f))
        }
        fun text(s: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(context).apply {
                text = s
                textSize = size
                setTextColor(color)
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }

        // 分区标题：让「目标 / 外观 / 延迟 / 操作」一眼可辨，减少纵向扫视成本。
        fun sectionLabel(s: String): TextView = text(s, 10f, MUTED, bold = true).apply {
            setPadding(0, dp(context, 12f), 0, dp(context, 4f))
        }

        // 头部：标题 + 模式徽标 + 折叠 + 关闭。折叠后仅留此条，拖拽把手始终可用。
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(text("悬浮控制", 15f, INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val modeBadge = text(mode.label, 11f, when (mode) {
            ControlMode.ADB -> BALL_MODE_ADB
            ControlMode.VOICE -> BALL_MODE_VOICE
            ControlMode.ACCESSIBILITY -> BALL_MODE_ACCESSIBILITY
        }, bold = true).apply {
            background = rounded(context, 10f, 0xFF1A2536.toInt(), PANEL_STROKE)
            setPadding(dp(context, 8f), dp(context, 3f), dp(context, 8f), dp(context, 3f))
        }
        header.addView(modeBadge)
        // 折叠开关：收起后只剩标题条，横屏几乎不遮挡。
        header.addView(text(if (folded) "▸" else "▾", 15f, MUTED, bold = true).apply {
            tag = "panel_fold"
            setPadding(dp(context, 12f), 0, 0, 0)
            setOnClickListener { cbs.onToggleFold() }
        })
        header.addView(text("✕", 15f, MUTED, bold = true).apply {
            tag = "panel_close"
            setPadding(dp(context, 12f), 0, 0, 0)
            setOnClickListener { cbs.onClose() }
        })
        // 头部整行作为拖动把手；关闭/折叠按钮区域单独放行点击。
        header.tag = "panel_drag_handle"
        root.addView(header)

        // 状态行：语音 / 游戏 / 执行链真实状态
        val statusView = text(statusText, 11f, MUTED).apply {
            setPadding(0, dp(context, 6f), 0, 0)
        }
        root.addView(statusView)

        // 页签栏：常用 / 指令 / 设置，把原本纵向堆叠的分区拆成三页。
        val tabBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 10f), 0, 0)
        }
        val tabLabels = listOf("常用", "指令", "设置")
        tabLabels.forEachIndexed { index, label ->
            val active = index == panelTab
            tabBar.addView(text(label, 12f, if (active) Color.WHITE else MUTED, bold = active).apply {
                background = rounded(
                    context, 10f,
                    if (active) 0xFF0E7490.toInt() else 0xFF1A2536.toInt(),
                    if (active) PANEL_STROKE_BRIGHT else PANEL_STROKE,
                )
                gravity = Gravity.CENTER
                setPadding(dp(context, 4f), dp(context, 6f), dp(context, 4f), dp(context, 6f))
                setOnClickListener { if (!active) cbs.onTabChange(index) }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) setMargins(dp(context, 6f), 0, 0, 0)
                }
            })
        }
        root.addView(tabBar)

        // 内容区：三页共享一个高度受限的 ScrollView，横屏内容超出时滚动而非溢出屏幕。
        val contentScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                maxContentHeightPx.coerceAtMost(Int.MAX_VALUE),
            ).apply { setMargins(0, dp(context, 8f), 0, 0) }
        }
        val pages = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        contentScroll.addView(pages)

        fun actionButton(label: String, onClick: () -> Unit): TextView =
            text(label, 12f, INK).apply {
                background = rounded(context, 10f, 0xFF1A2536.toInt(), PANEL_STROKE)
                setPadding(dp(context, 12f), dp(context, 6f), dp(context, 6f), dp(context, 6f))
                setOnClickListener { onClick() }
            }
        fun smallChip(label: String, active: Boolean, onClick: () -> Unit): TextView =
            text(label, 10f, if (active) Color.WHITE else MUTED, bold = active).apply {
                background = rounded(
                    context, 9f,
                    if (active) 0xFF0E7490.toInt() else 0xFF1A2536.toInt(),
                    if (active) PANEL_STROKE_BRIGHT else PANEL_STROKE,
                )
                gravity = Gravity.CENTER
                setPadding(dp(context, 6f), dp(context, 4f), dp(context, 6f), dp(context, 4f))
                setOnClickListener { onClick() }
            }

        // ---- 页 0：常用（执行模式 + 快捷操作） ----
        val pageCommon = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pageCommon.addView(sectionLabel("执行模式"))
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 8f), 0, 0)
        }
        fun modeButton(label: String, target: ControlMode, enabled: Boolean = true): TextView = text(label, 11f,
            if (mode == target) Color.WHITE else if (enabled) MUTED else BALL_MODE_DISABLED, bold = mode == target).apply {
            background = rounded(
                context, 10f,
                if (mode == target) 0xFF0E7490.toInt() else 0xFF1A2536.toInt(),
                if (mode == target) PANEL_STROKE_BRIGHT else PANEL_STROKE,
            )
            gravity = Gravity.CENTER
            setPadding(dp(context, 4f), dp(context, 7f), dp(context, 4f), dp(context, 7f))
            alpha = if (enabled) 1f else 0.7f
            setOnClickListener {
                if (mode == target) return@setOnClickListener
                if (target == ControlMode.VOICE && !voiceEnabled) cbs.onVoiceBlocked()
                else cbs.onModeChange(target)
            }
        }
        modeRow.addView(modeButton(if (voiceEnabled) "语音" else "语音·未开", ControlMode.VOICE, voiceEnabled).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        modeRow.addView(modeButton("无障碍", ControlMode.ACCESSIBILITY).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(context, 6f), 0, 0, 0) }
        })
        modeRow.addView(modeButton("ADB", ControlMode.ADB).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(context, 6f), 0, 0, 0) }
        })
        pageCommon.addView(modeRow)
        pageCommon.addView(sectionLabel("快捷操作"))
        val voiceRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 8f), 0, 0)
        }
        voiceRow.addView(actionButton(if (voicePaused) "恢复语音" else "暂停语音",
            if (voicePaused) cbs.onResumeVoice else cbs.onPauseVoice).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        voiceRow.addView(actionButton("打开设置", cbs.onOpenSettings).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(context, 8f), 0, 0, 0) }
        })
        voiceRow.visibility = if (mode == ControlMode.VOICE) View.VISIBLE else View.GONE
        pageCommon.addView(voiceRow)
        val recordRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 8f), 0, 0)
        }
        recordRow.addView(actionButton("开始录制", cbs.onStartRecord).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        pageCommon.addView(recordRow)
        pages.addView(pageCommon)

        // ---- 页 1：指令（目标筛选 + 外观 + 位置显隐） ----
        val pageTargets = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pageTargets.addView(sectionLabel("目标 · ${targets.size - 1} 个按钮"))
        fun filterChip(label: String, index: Int): TextView = text(label, 11f,
            if (targetFilter == index) Color.WHITE else MUTED, bold = targetFilter == index).apply {
            background = rounded(
                context, 10f,
                if (targetFilter == index) 0xFF0E7490.toInt() else 0xFF1A2536.toInt(),
                if (targetFilter == index) PANEL_STROKE_BRIGHT else PANEL_STROKE,
            )
            gravity = Gravity.CENTER
            setPadding(dp(context, 8f), dp(context, 4f), dp(context, 8f), dp(context, 4f))
            setOnClickListener { if (targetFilter != index) cbs.onTargetFilterChange(index) }
        }
        val filterRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("全部", "显示中", "已隐藏").forEachIndexed { index, label ->
            filterRow.addView(filterChip(label, index).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) setMargins(dp(context, 6f), 0, 0, 0)
                }
            })
        }
        pageTargets.addView(filterRow)

        // 目标 chips：横向滚动，20+ 按钮也不撑高面板。
        val chips = HorizontalScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, dp(context, 10f), 0, 0) }
            isHorizontalScrollBarEnabled = false
        }
        val chipRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        targets.forEach { (id, label) ->
            val selected = id == selectedId
            val chip = text(label, 12f, if (selected) Color.WHITE else MUTED).apply {
                background = rounded(context, 14f, if (selected) 0xFF0E7490.toInt() else 0xFF1A2536.toInt(), PANEL_STROKE)
                setPadding(dp(context, 10f), dp(context, 4f), dp(context, 10f), dp(context, 4f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 0, dp(context, 6f), 0) }
                setOnClickListener { cbs.onSelectTarget(id) }
            }
            chipRow.addView(chip)
        }
        chips.addView(chipRow)
        pageTargets.addView(chips)

        pageTargets.addView(sectionLabel("外观 · 实时生效"))
        val sizeLabel = text("大小 ${sizeDp}dp", 12f, MUTED).apply {
            setPadding(0, dp(context, 8f), 0, 0)
        }
        pageTargets.addView(sizeLabel)
        pageTargets.addView(SeekBar(context).apply {
            max = OverlayWidget.MAX_SIZE_DP - OverlayWidget.MIN_SIZE_DP
            progress = sizeDp - OverlayWidget.MIN_SIZE_DP
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) cbs.onSizeChange(progress + OverlayWidget.MIN_SIZE_DP)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })
        val alphaLabel = text("不透明度 $alphaPercent%", 12f, MUTED).apply {
            setPadding(0, dp(context, 6f), 0, 0)
        }
        pageTargets.addView(alphaLabel)
        pageTargets.addView(SeekBar(context).apply {
            max = OverlayWidget.MAX_ALPHA - OverlayWidget.MIN_ALPHA
            progress = alphaPercent - OverlayWidget.MIN_ALPHA
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) cbs.onAlphaChange(progress + OverlayWidget.MIN_ALPHA)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })

        pageTargets.addView(sectionLabel("位置与显隐"))
        val lockRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 8f), 0, 0)
        }
        lockRow.addView(text("锁定位置（游戏内防误拖）", 12f, INK).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        lockRow.addView(Switch(context).apply { isChecked = locked; setOnCheckedChangeListener { _, c -> cbs.onLockChange(c) } })
        pageTargets.addView(lockRow)

        // 显隐：选中悬浮球时控球，选中宏按钮时控该按钮；隐藏只移除悬浮件，宏与绑定保留。
        val visRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 6f), 0, 0)
        }
        val visIsBall = selectedId == null
        val visLabel = if (visIsBall) "显示悬浮球" else "显示当前按钮"
        val visChecked = if (visIsBall) ballVisible else widgetVisible
        val visChanged = if (visIsBall) cbs.onBallVisibleChange else cbs.onWidgetVisibleChange
        visRow.addView(text(visLabel, 12f, INK).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        visRow.addView(Switch(context).apply {
            isChecked = visChecked
            setOnCheckedChangeListener { _, c -> visChanged(c) }
        })
        pageTargets.addView(visRow)
        pages.addView(pageTargets)

        // ---- 页 2：设置（延迟策略 + 高级入口） ----
        val pageSettings = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pageSettings.addView(sectionLabel("延迟 · 快捷同步"))
        val modeRowDelay = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "保留" to MacroDelayMode.KEEP,
            "统一" to MacroDelayMode.UNIFIED,
            "快捷" to MacroDelayMode.QUICK,
        ).forEachIndexed { index, (label, target) ->
            modeRowDelay.addView(
                smallChip(label, delayProfile.mode == target) { cbs.onDelayModeChange(target) }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index > 0) setMargins(dp(context, 6f), 0, 0, 0)
                    }
                },
            )
        }
        pageSettings.addView(modeRowDelay)

        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 6f), 0, 0)
        }
        MACRO_QUICK_DELAYS_MS.forEachIndexed { index, ms ->
            quickRow.addView(
                smallChip(
                    formatDelayMs(ms),
                    delayProfile.mode == MacroDelayMode.QUICK && delayProfile.quickMs == ms,
                ) { cbs.onQuickDelayMsChange(ms) }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index > 0) setMargins(dp(context, 4f), 0, 0, 0)
                    }
                },
            )
        }
        pageSettings.addView(quickRow)

        if (delayProfile.mode == MacroDelayMode.UNIFIED) {
            val unifiedRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(context, 6f), 0, 0)
            }
            unifiedRow.addView(smallChip("−0.1 秒", false) {
                cbs.onUnifiedDelayMsChange((delayProfile.unifiedMs - 100L).coerceAtLeast(0L))
            })
            unifiedRow.addView(text(formatDelayMs(delayProfile.unifiedMs), 11f, PANEL_STROKE_BRIGHT, bold = true).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            unifiedRow.addView(smallChip("+0.1 秒", false) {
                cbs.onUnifiedDelayMsChange((delayProfile.unifiedMs + 100L).coerceAtMost(60_000L))
            })
            pageSettings.addView(unifiedRow)
        }
        pageSettings.addView(text(
            when (delayProfile.mode) {
                MacroDelayMode.KEEP -> "沿用录制间隔；快捷档位可直接覆盖"
                MacroDelayMode.UNIFIED -> "所有步骤统一为同一秒数，宏工作台同步显示"
                MacroDelayMode.QUICK -> "快捷档位已同步到宏工作台，下一次点击即生效"
            },
            10f, MUTED,
        ).apply { setPadding(0, dp(context, 5f), 0, 0) })
        pageSettings.addView(sectionLabel("更多"))
        pageSettings.addView(actionButton("打开完整设置", cbs.onOpenSettings).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, dp(context, 8f), 0, 0) }
        })
        pages.addView(pageSettings)

        root.addView(contentScroll)
        // 按页签/折叠状态决定可见性：折叠时只留标题拖拽条；未折叠时只显示当前页。
        val showBody = !folded
        statusView.visibility = if (showBody) View.VISIBLE else View.GONE
        tabBar.visibility = if (showBody) View.VISIBLE else View.GONE
        contentScroll.visibility = if (showBody) View.VISIBLE else View.GONE
        pageCommon.visibility = if (showBody && panelTab == 0) View.VISIBLE else View.GONE
        pageTargets.visibility = if (showBody && panelTab == 1) View.VISIBLE else View.GONE
        pageSettings.visibility = if (showBody && panelTab == 2) View.VISIBLE else View.GONE
        return PanelHolder(root, header, sizeLabel, alphaLabel, statusView, voiceRow)
    }

    // ---------------- 命名窗（focusable） ----------------

    fun createNamingWindow(
        context: Context,
        initialName: String,
        onConfirm: (String, Boolean) -> Unit,
        onCancel: () -> Unit,
    ): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(context, 14f, PANEL_BG, PANEL_STROKE)
            setPadding(dp(context, 16f), dp(context, 14f), dp(context, 16f), dp(context, 14f))
        }
        root.addView(
            TextView(context).apply {
                text = "为录制的宏命名"
                textSize = 14f
                setTextColor(INK)
                typeface = Typeface.DEFAULT_BOLD
            },
        )
        val input = EditText(context).apply {
            setText(initialName)
            textSize = 13f
            setTextColor(Color.WHITE)
            hint = "如：连招三"
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, dp(context, 10f), 0, 0) }
        }
        root.addView(input)
        // 命名时直接决定新建按钮的显隐，避免保存后再进设置页找开关；默认显示。
        // 关闭只隐藏悬浮件，宏与语音绑定仍完整保留。
        val showButton = CheckBox(context).apply {
            text = "创建后显示悬浮按钮"
            isChecked = true
            textSize = 12f
            setTextColor(INK)
            setPadding(0, dp(context, 8f), 0, 0)
        }
        root.addView(showButton)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 10f), 0, 0)
        }
        fun btn(label: String, onClick: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(if (label == "保存") Color.WHITE else MUTED)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(context, 10f, if (label == "保存") 0xFF0E7490.toInt() else 0xFF1A2536.toInt(), PANEL_STROKE)
            gravity = Gravity.CENTER
            setPadding(dp(context, 12f), dp(context, 7f), dp(context, 12f), dp(context, 7f))
            setOnClickListener { onClick() }
        }
        row.addView(btn("取消", onCancel).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(btn("保存", { onConfirm(input.text.toString(), showButton.isChecked) }).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(context, 10f), 0, 0, 0)
            }
        })
        root.addView(row)
        return root
    }

    private fun recordButtonBackground(
        context: Context,
        primary: Boolean,
        enabled: Boolean = true,
    ): GradientDrawable = rounded(
        context,
        10f,
        when {
            !enabled -> 0xFF141C29.toInt()
            primary -> 0xFF0F766E.toInt()
            else -> 0xFF16202E.toInt()
        },
        when {
            !enabled -> 0xFF243041.toInt()
            primary -> 0xFF2DD4BF.toInt()
            else -> 0xFF334155.toInt()
        },
    )


    // ---------------- ADB 被动录制的屏幕控制胶囊 ----------------

    class AdbRecordChipCallbacks(
        val onFinish: () -> Unit,
        val onCancel: () -> Unit,
    )

    /**
     * 被动录制期间通知被关闭时的唯一可见控制：顶部小胶囊，显示步数并提供完成/取消。
     * 它不覆盖游戏触摸区（仅自身区域可点），也不依赖通知权限。
     */
    fun createAdbRecordChip(context: Context, cbs: AdbRecordChipCallbacks): LinearLayout {
        fun chipButton(label: String, primary: Boolean, onClick: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(context, 42f)
            minHeight = dp(context, 32f)
            setPadding(dp(context, 8f), 0, dp(context, 8f), 0)
            background = recordButtonBackground(context, primary)
            setOnClickListener { onClick() }
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(context, 14f, 0xFF0B1220.toInt(), 0xFF263449.toInt())
            setPadding(dp(context, 10f), dp(context, 6f), dp(context, 8f), dp(context, 6f))
            elevation = dp(context, 4f).toFloat()
        }
        root.addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFEF4444.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(dp(context, 7f), dp(context, 7f)).apply {
                rightMargin = dp(context, 7f)
            }
        })
        root.addView(TextView(context).apply {
            text = "录制中 · 0 步"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(INK)
            tag = "adb_record_count"
        })
        root.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        root.addView(chipButton("完成", true, cbs.onFinish).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 32f),
            ).apply { leftMargin = dp(context, 10f) }
        })
        root.addView(chipButton("取消", false, cbs.onCancel).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 32f),
            ).apply { leftMargin = dp(context, 4f) }
        })
        return root
    }

    fun updateAdbRecordChip(view: View, count: Int) {
        view.findViewWithTag<TextView>("adb_record_count")?.text = "录制中 · ${count.coerceAtLeast(0)} 步"
    }

    /** 面板切到语音模式时的二次确认：说明麦克风/模型/常驻通知 */
    fun createVoiceConfirmWindow(
        context: Context,
        onConfirm: () -> Unit,
        onCancel: () -> Unit,
    ): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(context, 14f, PANEL_BG, PANEL_STROKE)
            setPadding(dp(context, 18f), dp(context, 16f), dp(context, 18f), dp(context, 16f))
        }
        root.addView(TextView(context).apply {
            text = "开启语音识别？"
            textSize = 15f
            setTextColor(INK)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(context).apply {
            text = "将启动麦克风拾音、加载语音模型并显示常驻通知。关闭后物理释放，不会后台监听。"
            textSize = 12f
            setTextColor(MUTED)
            setPadding(0, dp(context, 10f), 0, 0)
        })
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 14f), 0, 0)
        }
        fun btn(label: String, primary: Boolean, onClick: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(
                context, 10f,
                if (primary) 0xFF0E7490.toInt() else 0xFF1A2536.toInt(), PANEL_STROKE,
            )
            gravity = Gravity.CENTER
            setPadding(dp(context, 12f), dp(context, 7f), dp(context, 12f), dp(context, 7f))
            setOnClickListener { onClick() }
        }
        row.addView(btn("取消", false, onCancel).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(btn("确认开启", true, onConfirm).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(context, 10f), 0, 0, 0)
            }
        })
        root.addView(row)
        return root
    }
}
