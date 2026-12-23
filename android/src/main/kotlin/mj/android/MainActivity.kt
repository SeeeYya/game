package mj.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import mj.android.net.GameClient
import mj.android.ui.GameApp
import mj.android.update.Updater

class MainActivity : ComponentActivity() {
    private val client: GameClient by viewModels()
    private val updater: Updater by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        lifecycleScope.launch(Dispatchers.Default) {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                playTableSounds(applicationContext, client.state)
            }
        }
        // 调试包与正式包签名不同，无法覆盖安装，不自动提示。
        if (!BuildConfig.DEBUG) lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { updater.autoCheck() }
        }
        val music = BackgroundMusic(applicationContext)
        lifecycleScope.launch(Dispatchers.Default) {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { music.play(client.state) }
        }
        setContent {
            val state by client.state.collectAsStateWithLifecycle()
            val update by updater.state.collectAsStateWithLifecycle()
            GameApp(
                state, client::send, client::play, client::login, client::restore, client::logout,
                client::dismissNotice, client::showHistory, client::backFromHistory, client::setMusicEnabled,
                client::setSoundEnabled, client::setVoiceEnabled, client::setVoice, client::setVibrationEnabled,
                update, updater::checkNow, updater::download, { updater.install(this) }, updater::dismiss,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        updater.resume(this)
    }

    override fun onStart() {
        super.onStart()
        client.checkConnection()
    }
}
