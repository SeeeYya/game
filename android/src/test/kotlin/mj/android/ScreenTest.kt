package mj.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Insets
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.DisplayCutout
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.core.view.allViews
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import mj.android.net.ClientState
import mj.android.net.MatchHistory
import mj.android.net.NetworkDiagnostics
import mj.android.ui.GameApp
import mj.android.ui.SCREEN_ON_MILLIS
import mj.android.ui.Settings
import mj.android.ui.SettingsPage
import mj.android.net.reduce
import mj.android.ui.UpdateDialog
import mj.android.ui.WATCH_HOLD_MILLIS
import mj.android.update.Release
import mj.android.update.UpdateState
import mj.android.update.UpdateStep
import mj.rules.api.*
import mj.shared.ClientMsg
import mj.shared.ExtendVote
import mj.shared.RoomStatus
import mj.shared.RoomView
import mj.shared.ServerMsg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w840dp-h400dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @Test fun login() = capture("login", ClientState(BuildConfig.DEFAULT_SERVER_URL))
    @Test fun settings() = capture("settings", Fixtures.state, SettingsPage.GENERAL)
    @Test fun update() {
        val release = Release(60, "0.1.60+abc1234", file = "", size = 7_940_000, sha256 = "",
            notes = "· 牌面改为线下常见的绿红黑样式\n· 本人胡牌前不显示他人的牌型和番数\n· 断线后更快重连，入座后保持亮屏")
        for ((name, update) in listOf(
            "update" to UpdateState(UpdateStep.AVAILABLE, release),
            "update-downloading" to UpdateState(UpdateStep.DOWNLOADING, release, progress = .42f),
        )) show({ Fixtures.state }, { UpdateDialog(update, {}, {}, {}) }) {
            settle(SETTLE)
            captureScreenRoboImage("screenshots/$name.png")
        }
    }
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
    @Test fun dingQueChosen() = room("dingque-chosen", Fixtures.playing(Fixtures.dingQueChosen))
    @Test fun actions() = room("actions", Fixtures.playing(Fixtures.actions))
    @Test fun responding() = room("responding", Fixtures.playing(Fixtures.responding))
    @Test fun drawn() = room("drawn", Fixtures.playing(Fixtures.drawn))
    @Test fun other() = room("other-turn", Fixtures.playing(Fixtures.other))
    /** 本人胡牌后在牌局进行中打开战绩，默认停在上一局。 */
    @Test fun lastRound() {
        val room = Fixtures.playing(Fixtures.watching.copy(roundNo = 2)).copy(roundNo = 2, history = listOf(Fixtures.result))
        val state = Fixtures.state.copy(roomId = room.roomId, room = room)
        show({ state }) {
            settle(SETTLE)
            drag(640f, 23f, 640f, 23f)
            settle(SETTLE)
            save("screenshots/last-round.png")
            drag(560f, 340f, 560f, 120f)
            settle(SETTLE)
            save("screenshots/last-round-details.png")
        }
    }
    @Test fun settlement() = room("settlement", Fixtures.settlement)
    @Test fun lastRoundVoting() = room("extend-pending", Fixtures.settlement.copy(
        totalRounds = 2, extend = ExtendVote(0, 8, listOf(true, null, true, null)),
    ))
    @Test fun ranking() = room("ranking", Fixtures.settlement.copy(
        status = RoomStatus.FINISHED, totalRounds = 4, roundNo = 4, mySeat = null,
        seats = List(4) { null }, history = Fixtures.detail.rounds, match = Fixtures.completed,
    ))
    @Test fun matches() = capture("matches", Fixtures.state.copy(history = MatchHistory(Fixtures.matches)))
    @Test fun matchDetail() = capture("match-detail", Fixtures.state.copy(
        history = MatchHistory(Fixtures.matches, Fixtures.completed.roomId, Fixtures.detail),
    ))
    @Test fun robbing() = room("rob-kong", Fixtures.playing(Fixtures.robbing))
    @Test fun won() {
        for ((name, round) in Fixtures.won) room("won-$name", Fixtures.playing(round))
    }
    @Test fun melds() = room("melds", Fixtures.playing(Fixtures.melds))

    /** 动画定格：先显示 before，再切到 after，截取之后各时刻的画面。 */
    @Test fun animations() {
        val before = Fixtures.state.copy(roomId = Fixtures.room.roomId, room = Fixtures.playing(Fixtures.other.copy(
            seats = Fixtures.actions.seats.map { if (it.seat == 3) it.copy(discards = it.discards.dropLast(1)) else it })))
        fun next(round: RoundView, vararg events: RoundEvent, status: RoomStatus = RoomStatus.PLAYING) = before.reduce(
            ServerMsg.RoomUpdate(Fixtures.playing(round).copy(version = 18, status = status), events.toList()), 1)
        val tile = Tiles.parse("1w").single()
        animate("fly", before, next(Fixtures.actions, RoundEvent.Discarded(3, tile)), 60, 140, 320)
        val meld = Meld(MeldKind.PENG, Tiles.parse("9w").single(), 2)
        animate("peng", before, next(Fixtures.other.copy(seats = Fixtures.other.seats.map {
            if (it.seat == 1) it.copy(handCount = 8, melds = it.melds + meld) else it
        }), RoundEvent.Melded(1, meld)), 120, 400)
        val win = Fixtures.win.copy(seat = 0, tile = tile, fromSeat = null)
        val second = Fixtures.win.copy(fromSeat = 2)
        animate("hu", before, next(Fixtures.other.copy(payments = (1..3).map { Payment(it, 0, 15, "自摸") }), RoundEvent.Won(listOf(win))), 150, 900)
        animate("hidden-hu", before, next(Fixtures.other, RoundEvent.Won(listOf(second.concealed()))), 900)
        animate("double-hu", before, next(Fixtures.other.copy(payments = listOf(Payment(2, 1, 15, ""), Payment(2, 3, 15, ""))),
            RoundEvent.Won(listOf(second, second.copy(seat = 3)))), 900)
        val sides = Fixtures.won.getValue("sides")
        animate("won-fall", before, next(sides, RoundEvent.Won(sides.seats.mapNotNull { it.won })), 60, 160, 300, 460, 900)
        val self = Fixtures.won.getValue("self")
        animate("won-self", before, next(self, RoundEvent.Won(self.seats.mapNotNull { it.won })), 120, 900)
        val ended = before.reduce(ServerMsg.RoomUpdate(Fixtures.settlement.copy(version = 18),
            listOf(RoundEvent.Won(listOf(second)), RoundEvent.Ended(Fixtures.result))), 1)
        animate("finale", before, ended, 900, 3000)
    }

    /** 拖动出牌：未过出牌线弹回，过线松手打出，非缺门牌拖不动。 */
    @Test fun dragToDiscard() {
        val played = mutableListOf<Action>()
        val room = Fixtures.playing(Fixtures.drawn)
        val state = Fixtures.state.copy(roomId = room.roomId, room = room)
        show({ state }, play = { _, _, action -> played += action }) {
            settle(SETTLE)
            // 摸到的 6 筒在最右侧，左边第一张是不能打的 1 万。
            val y = 350f
            val drawn = 768f
            drag(drawn, y, drawn - 60, y - 30) { save("build/animations/drag-low.png") }
            settle(800)
            save("build/animations/drag-back.png")
            assertEquals(emptyList<Action>(), played)
            drag(240f, y, 240f, y - 120)
            assertEquals(emptyList<Action>(), played)
            drag(drawn, y, drawn - 160, y - 120) { save("build/animations/drag-armed.png") }
            assertEquals(listOf<Action>(Action.Discard(Tiles.parse("6p").single())), played)
            settle(100)
            save("build/animations/drag-thrown.png")
            // 桌面始终未更新时牌回到手中，可以重新拖出。
            settle(1200)
            save("build/animations/drag-returned.png")
            drag(drawn, y, drawn - 160, y - 120)
            assertEquals(2, played.size)
        }
    }

    /** 入座后保持亮屏。牌桌久无变化、整场结束或离座后交还系统设置。 */
    @Test fun screenStaysOnWhileTableIsActive() {
        val playing = Fixtures.playing(Fixtures.other)
        var state by mutableStateOf(Fixtures.state)
        show({ state }) {
            fun litAfter(room: RoomView?): Boolean {
                state = Fixtures.state.copy(roomId = room?.roomId, room = room)
                settle(FRAME * 2)
                return lit
            }
            settle(FRAME)
            assertEquals(false, lit)
            assertEquals(true, litAfter(Fixtures.waiting))
            assertEquals(true, litAfter(playing))
            idle(SCREEN_ON_MILLIS - 1000)
            assertEquals(true, litAfter(playing.copy(version = playing.version + 1)))
            idle(SCREEN_ON_MILLIS - 1000)
            assertEquals(true, lit)
            idle(1000)
            assertEquals(false, lit)
            assertEquals(true, litAfter(playing.copy(version = playing.version + 2)))
            assertEquals(false, litAfter(Fixtures.settlement.copy(status = RoomStatus.FINISHED, version = playing.version + 3)))
            assertEquals(true, litAfter(Fixtures.settlement))
            assertEquals(false, litAfter(null))
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun votes() {
        val room = Fixtures.playing(Fixtures.other)
        val state = Fixtures.state.copy(roomId = room.roomId, room = room)
        show({ state }) {
            settle(SETTLE)
            drag(689f, 23f, 689f, 23f)
            settle(SETTLE)
            captureScreenRoboImage("screenshots/vote-menu.png")
        }
        val asked = state.copy(room = room.copy(extend = ExtendVote(1, 8, listOf(null, true, null, null))))
        show({ asked }) {
            settle(SETTLE)
            captureScreenRoboImage("screenshots/vote-extend.png")
        }
    }

    /** 胡牌后换到别家视角：整桌平滑淡入，中途不闪不跳；被观看者胡牌后自动换到下一家。 */
    @Test fun watching() {
        fun room(round: RoundView, version: Long, vararg watching: Int?) = Fixtures.playing(round).let { room ->
            room.copy(version = version, seats = room.seats.mapIndexed { i, seat -> seat?.copy(watching = watching[i]) })
        }
        val start = Fixtures.state.copy(roomId = Fixtures.room.roomId, room = room(Fixtures.spectating, 17, null, null, null, null))
        var state by mutableStateOf(start)
        val sent = mutableListOf<ClientMsg>()
        show({ state }, send = { sent += it }) {
            settle(SETTLE)
            val own = save("screenshots/watching-self.png")
            drag(WATCH_NEXT, WATCH_Y, WATCH_NEXT, WATCH_Y)
            assertEquals(listOf<ClientMsg>(ClientMsg.Watch(1)), sent)
            val frames = turn("turn", 30)
            state = start.copy(room = room(Fixtures.spectating, 18, 1, null, null, null))
            settle(SETTLE)
            val watched = save("screenshots/watching.png")
            // 与新画面的差距只减不增，且没有哪一帧突然跳变。
            val left = (listOf(own) + frames).map { it.distance(watched) }
            println("turn: ${left.map { "%.2f".format(it) }}")
            left.zipWithNext { a, b ->
                assertTrue("画面回跳：$left", b <= a + left.first() * .03)
                assertTrue("画面突跳：$left", a - b <= left.first() * .2)
            }

            state = start.copy(room = room(Fixtures.spectating.copy(seats = Fixtures.spectating.seats.map {
                if (it.seat == 1) it.copy(won = Fixtures.win, handCount = 10, hand = it.hand!!.minus(it.drawn!!), drawn = null) else it
            }), 19, 1, null, null, null))
            settle(WATCH_HOLD_MILLIS - 200)
            assertEquals(1, sent.size)
            turn("turn-next", 45)
            assertEquals(listOf<ClientMsg>(ClientMsg.Watch(1), ClientMsg.Watch(2)), sent)

            // 过渡途中又改选：先播完再转回自己，同样不跳变。
            drag(WATCH_LAST, WATCH_Y, WATCH_LAST, WATCH_Y)
            turn("turn-change-a", 3)
            // 点击本身占去十余帧，松手时前一次过渡仍未播完。
            drag(WATCH_SELF, WATCH_Y, WATCH_SELF, WATCH_Y)
            val back = turn("turn-change-b", 60)
            assertEquals(ClientMsg.Watch(null), sent.last())
            val steps = back.zipWithNext { a, b -> a.distance(b) }
            assertTrue("改选时画面突跳：$steps", steps.all { it <= left.first() * .2 })
        }
    }

    /** 逐帧绘制。布局只在绘制时进行，过渡期间不能跳过。 */
    private fun Stage.turn(name: String, frames: Int) = List(frames) {
        settle(FRAME)
        save("build/animations/$name-${"%02d".format(it)}.png")
    }

    private fun Bitmap.distance(other: Bitmap): Double {
        var sum = 0L
        for (y in 0 until height step 5) for (x in 0 until width step 5) {
            val a = getPixel(x, y)
            val b = other.getPixel(x, y)
            for (shift in listOf(0, 8, 16)) sum += kotlin.math.abs((a shr shift and 255) - (b shr shift and 255))
        }
        return sum / (width * height / 25.0)
    }

    private fun animate(name: String, before: ClientState, after: ClientState, vararg frames: Long) {
        var state by mutableStateOf(before)
        show({ state }) {
            settle(SETTLE)
            state = after
            var now = 0L
            for (frame in frames) {
                settle(frame - now)
                now = frame
                save("build/animations/$name-$frame.png")
            }
        }
    }

    /**
     * 用独立的 Recomposer 和手动帧时钟驱动界面。牌桌有循环动画，交给系统时钟会永远等不到空闲，
     * 且 Compose 的全局帧调度器绑定首个用例的 Choreographer，之后的用例会停在首帧。
     */
    private fun show(
        state: () -> ClientState,
        extra: @Composable () -> Unit = {},
        play: (Int, Int, Action) -> Unit = { _, _, _ -> },
        send: (ClientMsg) -> Unit = {},
        check: Stage.() -> Unit,
    ) {
        val clock = BroadcastFrameClock()
        val context = Handler(Looper.getMainLooper()).asCoroutineDispatcher() + clock
        val recomposer = Recomposer(context)
        val scope = CoroutineScope(context)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent(recomposer) {
                GameApp(state(), send, play, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                extra()
            }
            Stage(controller.get(), clock).check()
        }
        recomposer.cancel()
        scope.cancel()
    }

    private class Stage(val activity: ComponentActivity, private val clock: BroadcastFrameClock) {
        private var now = 0L

        /** 是否有界面要求保持亮屏。 */
        val lit get() = activity.window.decorView.allViews.any { it.keepScreenOn }

        /** 只推进主线程时钟，不产生新帧，用于跳过较长的等待。 */
        fun idle(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

        fun settle(millis: Long) {
            val end = now + millis
            while (now < end) {
                now = minOf(now + FRAME, end)
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FRAME))
                clock.sendFrame(now * 1_000_000)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        /** 坐标单位为 dp。 */
        fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float, beforeRelease: () -> Unit = {}) {
            val view = activity.findViewById<View>(android.R.id.content)
            val density = activity.resources.displayMetrics.density
            val down = SystemClock.uptimeMillis()
            fun touch(action: Int, part: Float) {
                val x = (fromX + (toX - fromX) * part) * density
                val y = (fromY + (toY - fromY) * part) * density
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
                settle(FRAME)
            }
            touch(MotionEvent.ACTION_DOWN, 0f)
            for (step in 1..10) touch(MotionEvent.ACTION_MOVE, step / 10f)
            beforeRelease()
            touch(MotionEvent.ACTION_UP, 1f)
        }

        /** 模拟屏幕短边正中的挖孔，size 为系统要求避让的像素数。 */
        fun cutout(size: Int, left: Boolean) {
            val view = activity.findViewById<View>(android.R.id.content)
            val middle = view.height / 2
            val hole = if (left) Rect(0, middle - size / 2, size, middle + size / 2)
            else Rect(view.width - size, middle - size / 2, view.width, middle + size / 2)
            val safe = if (left) Insets.of(size, 0, 0, 0) else Insets.of(0, 0, size, 0)
            val cutout = DisplayCutout(safe, hole.takeIf { left }, null, hole.takeIf { !left }, null)
            view.dispatchApplyWindowInsets(WindowInsets.Builder().setDisplayCutout(cutout)
                .setInsets(WindowInsets.Type.displayCutout(), safe).build())
        }

        // 对 View 截图的接口会等待界面空闲，这里直接绘制到位图。
        fun save(path: String): Bitmap {
            val view = activity.findViewById<View>(android.R.id.content)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            bitmap.captureRoboImage(path)
            return bitmap
        }
    }

    @Test fun crowded() = room("crowded", Fixtures.playing(Fixtures.crowded))

    /** 超宽手机与平板的牌桌，检查底图补边和各处间距。 */
    @Config(qualifiers = "zh-rCN-w960dp-h400dp-land-xhdpi")
    @Test fun wide() = room("table-wide", Fixtures.playing(Fixtures.crowded))
    @Config(qualifiers = "zh-rCN-w1024dp-h768dp-land-xhdpi")
    @Test fun tablet() = room("table-tablet", Fixtures.playing(Fixtures.crowded))

    /** 挖孔屏：内容避开挖孔，背景仍铺满整个屏幕，两侧不露底色。 */
    @Test fun cutout() {
        val playing = Fixtures.playing(Fixtures.crowded)
        val table = Fixtures.state.copy(roomId = playing.roomId, room = playing)
        for ((name, state) in listOf("lobby" to Fixtures.state, "table" to table)) for (left in listOf(true, false)) {
            show({ state }) {
                // 首帧之后界面才开始监听边距。
                settle(SETTLE)
                val plain = save("build/animations/cutout-none.png")
                cutout(CUTOUT, left)
                settle(SETTLE)
                val bitmap = save("screenshots/cutout-$name-${if (left) "left" else "right"}.png")
                assertFalse("$name 内容没有避开挖孔", bitmap.sameAs(plain))
                val x = if (left) 2 else bitmap.width - 3
                val strip = (0 until bitmap.height).map { bitmap.getPixel(x, it) }
                assertTrue("$name 边缘露出底色", strip.toSet().size > 20)
            }
        }
    }

    private fun room(name: String, room: RoomView) =
        capture(name, Fixtures.state.copy(roomId = room.roomId, room = room))

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String, state: ClientState, settings: SettingsPage? = null) = show({ state }, {
        // 使用固定示例版本，避免每次提交改变截图。
        if (settings != null) Settings(state, settings, {}, {}, {}, {}, {}, {}, {}, version = "0.1.24+0b22ff0")
    }) {
        settle(SETTLE)
        val path = "screenshots/$name.png"
        if (settings == null) save(path) else captureScreenRoboImage(path)
    }

    private companion object {
        /** 入场动画全部播完所需的毫秒数。 */
        const val SETTLE = 1600L
        const val CUTOUT = 80
        /** 观看选择条中下家的位置，单位 dp。 */
        const val WATCH_NEXT = 683f
        /** 下家胡牌后只剩两家时，自己与上家的位置。 */
        const val WATCH_SELF = 697f
        const val WATCH_LAST = 797f
        const val WATCH_Y = 288f
        const val FRAME = 16L
    }
}
