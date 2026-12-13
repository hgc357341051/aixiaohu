package com.aixiaohuadb.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aixiaohuadb.App
import com.aixiaohuadb.ui.theme.VoiceCtlTheme

class MainActivity : ComponentActivity() {

    /** singleTop 下 onNewIntent 递增，供 NavHost 消费 EXTRA_START_ROUTE。 */
    var intentEpoch by mutableIntStateOf(0)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        // edge-to-edge：状态栏/导航栏透明，内容由 Compose 侧 systemBarsPadding 避让。
        // 必须在 super.onCreate 之前，否则窗口已进入非沉浸式状态。
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // App 浅色工具风（见 themes.xml / Color.kt）；系统栏用深色图标。
        // HUD / OverlayHost 不走本 Activity Theme，保持游戏内深色半透明。
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        val app = application as App
        setContent {
            VoiceCtlTheme {
                val vm: AppViewModel = viewModel(factory = AppViewModelFactory(app.container))
                AppNavHost(
                    vm = vm,
                    container = app.container,
                    context = this@MainActivity,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intentEpoch++
    }
}
