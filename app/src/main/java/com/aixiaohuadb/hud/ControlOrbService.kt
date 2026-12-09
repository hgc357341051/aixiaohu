package com.aixiaohuadb.hud

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Control Orb：安全角悬浮球 + 展开竖轨（听/录/跑/App）。
 * 动作通过 [actions] 发出，由 UI/App 层消费。
 */
class ControlOrbService : Service() {

    private lateinit var windowManager: WindowManager
    private var rootView: View? = null
    private var orbParams: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                removeHud()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> showHudIfPermitted()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeHud()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun showHudIfPermitted() {
        if (!Settings.canDrawOverlays(this)) return
        if (rootView != null) return

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xF0121A2A.toInt())
                setStroke(dp(1), 0x663DD6C6)
            }
        }
        listOf(
            "听" to HudAction.Listen,
            "录" to HudAction.Record,
            "跑" to HudAction.RunCurrent,
            "App" to HudAction.OpenApp,
        ).forEach { (label, action) ->
            rail.addView(
                TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setPadding(dp(10), dp(12), dp(10), dp(12))
                    setOnClickListener {
                        _actions.tryEmit(action)
                        collapseRail(rail)
                    }
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).also { it.bottomMargin = dp(4) },
            )
        }

        val orb = TextView(this).apply {
            text = "听"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC0F766E.toInt())
                setStroke(dp(2), 0xFF5EEAD4.toInt())
            }
            minimumWidth = dp(52)
            minimumHeight = dp(52)
            setOnClickListener {
                val open = rail.visibility != View.VISIBLE
                rail.visibility = if (open) View.VISIBLE else View.GONE
                _railOpen.value = open
                text = if (open) "收" else "听"
            }
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(rail)
            addView(orb, LinearLayout.LayoutParams(dp(52), dp(52)).also {
                it.topMargin = dp(8)
                it.gravity = Gravity.END
            })
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = dp(18)
            y = dp(96)
        }

        runCatching { windowManager.addView(column, params) }
        rootView = column
        orbParams = params
        _running.value = true
    }

    private fun collapseRail(rail: LinearLayout) {
        rail.visibility = View.GONE
        _railOpen.value = false
        (rootView as? LinearLayout)?.let { root ->
            (root.getChildAt(1) as? TextView)?.text = "听"
        }
    }

    private fun removeHud() {
        rootView?.let { view -> runCatching { windowManager.removeView(view) } }
        rootView = null
        orbParams = null
        _running.value = false
        _railOpen.value = false
    }

    companion object {
        private const val ACTION_STOP = "com.aixiaohuadb.hud.STOP"

        private val _railOpen = MutableStateFlow(false)
        val railOpen: StateFlow<Boolean> = _railOpen.asStateFlow()

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        private val _actions = MutableSharedFlow<HudAction>(extraBufferCapacity = 8)
        val actions: SharedFlow<HudAction> = _actions.asSharedFlow()

        fun start(context: Context) {
            context.startService(Intent(context, ControlOrbService::class.java))
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, ControlOrbService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}

enum class HudAction {
    Listen,
    Record,
    RunCurrent,
    OpenApp,
}
