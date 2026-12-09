package com.aixiaohuadb.hud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.aixiaohuadb.R
import com.aixiaohuadb.ui.MainActivity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 唯一游戏内悬浮宿主（FGS）：Orb + 竖轨 + 收藏 Peek。
 * 无大面板；动作经 [actions] 交给 AppContainer。
 */
class HudHostService : Service() {

    private lateinit var windowManager: WindowManager
    private var rootView: View? = null
    private var params: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        instance = this
        _hostState.value = HudHostState.Ready
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                removeHud()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_FAVORITES -> {
                val labels = intent.getStringArrayListExtra(EXTRA_FAVORITE_LABELS).orEmpty()
                val ids = intent.getLongArrayExtra(EXTRA_FAVORITE_IDS)?.toList().orEmpty()
                applyFavorites(ids, labels)
            }
            ACTION_RECORDING_CHROME -> {
                val on = intent.getBooleanExtra(EXTRA_RECORDING, false)
                _hostState.value = if (on) HudHostState.RecordingChrome else HudHostState.Ready
                updateOrbChrome(on)
            }
            else -> showHudIfPermitted()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeHud()
        instance = null
        _hostState.value = HudHostState.Stopped
        _running.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "游戏内控制", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("小胡")
            .setContentText("游戏内 Orb 运行中")
            .setSmallIcon(R.drawable.ic_overlay_controller_silhouette)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun showHudIfPermitted() {
        if (!Settings.canDrawOverlays(this)) {
            _hostState.value = HudHostState.Stopped
            stopSelf()
            return
        }
        if (rootView != null) return

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val peek = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (favoriteIds.isEmpty()) View.GONE else View.VISIBLE
            tag = "peek"
        }
        rebuildPeek(peek, dp)

        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xF0080E18.toInt())
                setStroke(dp(1), 0x663DF5C8)
            }
            tag = "rail"
        }
        listOf(
            "听" to HudAction.Listen,
            "录" to HudAction.Record,
            "跑" to HudAction.RunCurrent,
            "App" to HudAction.OpenApp,
        ).forEach { (label, action) ->
            rail.addView(railButton(label, dp) {
                _actions.tryEmit(action)
                collapseRail(rail)
            })
        }

        val orb = TextView(this).apply {
            text = "胡"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 16f
            background = orbDrawable(dp, recording = false)
            minimumWidth = dp(56)
            minimumHeight = dp(56)
            tag = "orb"
            setOnClickListener {
                val open = rail.visibility != View.VISIBLE
                rail.visibility = if (open) View.VISIBLE else View.GONE
                _railOpen.value = open
                _hostState.value = if (open) HudHostState.RailOpen else HudHostState.Ready
            }
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(peek)
            addView(rail, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).also { it.topMargin = dp(8) })
            addView(orb, LinearLayout.LayoutParams(dp(56), dp(56)).also {
                it.topMargin = dp(8)
                it.gravity = Gravity.END
            })
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = dp(14)
            y = dp(96)
        }

        bindDrag(column, lp, dp)
        runCatching { windowManager.addView(column, lp) }
        rootView = column
        params = lp
        _running.value = true
        _hostState.value = HudHostState.Ready
    }

    private fun railButton(label: String, dp: (Int) -> Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(0xFF3DF5C8.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xCC101C2A.toInt())
                setStroke(dp(1), 0xFF3A4D63.toInt())
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).also { it.bottomMargin = dp(6) }
        }

    private fun orbDrawable(dp: (Int) -> Int, recording: Boolean) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (recording) 0xCC7F1D1D.toInt() else 0xCC0F766E.toInt())
        setStroke(dp(2), if (recording) 0xFFFF4D6D.toInt() else 0xFF3DF5C8.toInt())
    }

    private fun updateOrbChrome(recording: Boolean) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val orb = rootView?.findViewWithTag<TextView>("orb") ?: return
        orb.background = orbDrawable(::dp, recording)
        orb.text = if (recording) "录" else "胡"
    }

    private var favoriteIds: List<Long> = emptyList()
    private var favoriteLabels: List<String> = emptyList()

    private fun applyFavorites(ids: List<Long>, labels: List<String>) {
        favoriteIds = ids.take(4)
        favoriteLabels = labels.take(4)
        val peek = rootView?.findViewWithTag<LinearLayout>("peek") ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        rebuildPeek(peek, ::dp)
        peek.visibility = if (favoriteIds.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun rebuildPeek(peek: LinearLayout, dp: (Int) -> Int) {
        peek.removeAllViews()
        favoriteIds.forEachIndexed { index, id ->
            val label = favoriteLabels.getOrNull(index)?.take(1) ?: "${index + 1}"
            peek.addView(
                TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setTextColor(0xFFE8F0F8.toInt())
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(0xCC101C2A.toInt())
                        setStroke(dp(1), 0xFF3A4D63.toInt())
                    }
                    setOnClickListener { _actions.tryEmit(HudAction.RunFavorite(id)) }
                },
                LinearLayout.LayoutParams(dp(44), dp(44)).also { it.bottomMargin = dp(6) },
            )
        }
    }

    private fun bindDrag(view: View, lp: WindowManager.LayoutParams, dp: (Int) -> Int) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        val slop = dp(6)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                        dragging = true
                    }
                    if (dragging) {
                        lp.x = (startX - dx).coerceAtLeast(0)
                        lp.y = (startY - dy).coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(v, lp) }
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    private fun collapseRail(rail: LinearLayout) {
        rail.visibility = View.GONE
        _railOpen.value = false
        if (_hostState.value != HudHostState.RecordingChrome) {
            _hostState.value = HudHostState.Ready
        }
    }

    private fun removeHud() {
        rootView?.let { runCatching { windowManager.removeView(it) } }
        rootView = null
        params = null
        _running.value = false
        _railOpen.value = false
    }

    companion object {
        private const val ACTION_STOP = "com.aixiaohuadb.hud.HOST_STOP"
        private const val ACTION_SET_FAVORITES = "com.aixiaohuadb.hud.SET_FAVORITES"
        private const val ACTION_RECORDING_CHROME = "com.aixiaohuadb.hud.RECORDING_CHROME"
        private const val EXTRA_FAVORITE_IDS = "fav_ids"
        private const val EXTRA_FAVORITE_LABELS = "fav_labels"
        private const val EXTRA_RECORDING = "recording"
        private const val CHANNEL_ID = "hud_host"
        private const val NOTIF_ID = 1011

        @Volatile
        private var instance: HudHostService? = null

        private val _railOpen = MutableStateFlow(false)
        val railOpen: StateFlow<Boolean> = _railOpen.asStateFlow()

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        private val _hostState = MutableStateFlow(HudHostState.Stopped)
        val hostState: StateFlow<HudHostState> = _hostState.asStateFlow()

        private val _actions = MutableSharedFlow<HudAction>(extraBufferCapacity = 8)
        val actions: SharedFlow<HudAction> = _actions.asSharedFlow()

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, HudHostService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, HudHostService::class.java).setAction(ACTION_STOP))
        }

        fun setFavorites(context: Context, ids: List<Long>, labels: List<String>) {
            val intent = Intent(context, HudHostService::class.java)
                .setAction(ACTION_SET_FAVORITES)
                .putExtra(EXTRA_FAVORITE_IDS, ids.toLongArray())
                .putStringArrayListExtra(EXTRA_FAVORITE_LABELS, ArrayList(labels))
            context.startService(intent)
        }

        fun setRecordingChrome(context: Context, recording: Boolean) {
            val intent = Intent(context, HudHostService::class.java)
                .setAction(ACTION_RECORDING_CHROME)
                .putExtra(EXTRA_RECORDING, recording)
            context.startService(intent)
        }
    }
}

enum class HudHostState {
    Stopped,
    Ready,
    RailOpen,
    RecordingChrome,
    RunningFeedback,
}

sealed class HudAction {
    data object Listen : HudAction()
    data object Record : HudAction()
    data object RunCurrent : HudAction()
    data object OpenApp : HudAction()
    data class RunFavorite(val macroId: Long) : HudAction()
}
