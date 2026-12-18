package mj.android

import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import mj.android.net.ClientState
import mj.android.net.MatchHistory
import mj.android.net.NetworkDiagnostics
import mj.android.ui.GameApp
import mj.android.ui.Settings
import mj.android.ui.SettingsPage
import mj.shared.RoomStatus
import mj.shared.RoomView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w840dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @Test fun login() = capture("login", ClientState(BuildConfig.DEFAULT_SERVER_URL))
    @Test fun settings() = capture("settings", Fixtures.state, SettingsPage.GENERAL)
    @Test fun diagnostics() = capture("diagnostics", Fixtures.state.copy(
        diagnostics = NetworkDiagnostics(
            network = "Wi-Fi",
            samples = listOf(27, 30, 52, 28, 39, 28, 23, 31, 96, 27, 25, 24, 28, 23, 40, 35, 41, 39, 36, 28),
            reconnects = listOf(720, 2613, 438),
        ),
    ), SettingsPage.DIAGNOSTICS)
    @Test fun lobby() = capture("lobby", Fixtures.state)
    @Test fun waiting() = room("waiting", Fixtures.waiting)
    @Test fun dingQue() = room("dingque", Fixtures.playing(Fixtures.dingQue))
    @Test fun actions() = room("actions", Fixtures.playing(Fixtures.actions))
    @Test fun responding() = room("responding", Fixtures.playing(Fixtures.responding))
    @Test fun drawn() = room("drawn", Fixtures.playing(Fixtures.drawn))
    @Test fun other() = room("other-turn", Fixtures.playing(Fixtures.other))
    @Test fun settlement() = room("settlement", Fixtures.settlement)
    @Test fun ranking() = room("ranking", Fixtures.settlement.copy(
        status = RoomStatus.FINISHED, totalRounds = 4, roundNo = 4, mySeat = null,
        seats = List(4) { null }, history = Fixtures.detail.rounds, match = Fixtures.completed,
    ))
    @Test fun matches() = capture("matches", Fixtures.state.copy(history = MatchHistory(Fixtures.matches)))
    @Test fun matchDetail() = capture("match-detail", Fixtures.state.copy(
        history = MatchHistory(Fixtures.matches, Fixtures.completed.roomId, Fixtures.detail),
    ))
    @Test fun robbing() = room("rob-kong", Fixtures.playing(Fixtures.robbing))
    @Test fun melds() = room("melds", Fixtures.playing(Fixtures.melds))

    private fun room(name: String, room: RoomView) =
        capture(name, Fixtures.state.copy(roomId = room.roomId, room = room))

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String, state: ClientState, settings: SettingsPage? = null) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent {
                GameApp(state, {}, { _, _, _ -> }, { _, _ -> }, {}, {}, {}, {}, {})
                if (settings != null) {
                    // 使用固定示例版本，避免每次提交改变截图。
                    Settings(state, settings, {}, {}, version = "0.1.24+0b22ff0")
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
            val path = "screenshots/$name.png"
            if (settings == null) activity.findViewById<View>(android.R.id.content).captureRoboImage(path)
            else captureScreenRoboImage(path)
        }
    }
}
