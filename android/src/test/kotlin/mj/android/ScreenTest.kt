package mj.android

import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.github.takahirom.roborazzi.captureRoboImage
import mj.android.net.ClientState
import mj.android.net.MatchHistory
import mj.android.ui.GameApp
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

    private fun capture(name: String, state: ClientState) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent { GameApp(state, {}, { _, _, _ -> }, { _, _ -> }, {}, {}, {}, {}, {}) }
            shadowOf(Looper.getMainLooper()).idle()
            activity.findViewById<View>(android.R.id.content).captureRoboImage("screenshots/$name.png")
        }
    }
}
