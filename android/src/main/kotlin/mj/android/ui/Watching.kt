package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import mj.android.net.name
import mj.rules.api.*
import mj.shared.RoomView

/** 被观看的玩家胡牌后停留的时长，等胡牌大字播完再换人。 */
internal const val WATCH_HOLD_MILLIS = 2400L

/** 整桌换座的过渡时长。 */
internal const val TURN_MILLIS = 300

/** 本人胡牌后可以观看的座位：仍未胡的各家，从下家起。旧服务端不下发手牌，此时为空。 */
internal fun RoundView.watchable(): List<Int> =
    if (phase != Phase.PLAYING || seats[mySeat].won == null) emptyList()
    else (1 until SEATS).map { (mySeat + it) % SEATS }.filter { seats[it].won == null && seats[it].hand != null }

/** 换到 seat 的视角：该家手牌在下方，只能看不能操作。看不到其手牌时仍为本人视角。 */
internal fun RoundView.seenFrom(seat: Int): RoundView {
    val hand = seats[seat].hand
    if (seat == mySeat || hand == null) return this
    return copy(
        mySeat = seat,
        // 终局画面补了收尾事件，手牌以亮出的为准。
        myHand = result?.hands?.getOrNull(seat)?.tiles ?: hand,
        myDrawn = seats[seat].drawn.takeIf { result == null },
        legal = emptyList(), passedHu = false,
    )
}

/** 正在观看 seat 的人数，掉线的不算。 */
internal fun RoomView.watchers(seat: Int) = seats.count { it != null && it.online && it.watching == seat }

/** 本人所选的观看座位，null 为自己。换局后复位，重连或重开 App 后接着看原来的人。 */
@Composable
internal fun rememberWatching(room: RoomView?, online: Boolean, connection: Long, send: (Int?) -> Unit): MutableState<Int?> {
    val saved = room?.mySeat?.let { room.seats[it]?.watching }
    val watching = remember(room?.roomId, room?.roundNo) { mutableStateOf(saved) }
    val options = room?.round?.watchable().orEmpty()
    val seat = watching.value
    val latest by rememberUpdatedState(options)
    val left = seat != null && options.isNotEmpty() && seat !in options
    LaunchedEffect(watching, seat, left) {
        if (seat != null && left) {
            delay(WATCH_HOLD_MILLIS)
            watching.value = latest.minByOrNull { (it - seat + SEATS) % SEATS }
        }
    }
    // 服务端的记录与选择不一致就补发，重连前丢失的选择也由此送达。
    LaunchedEffect(seat, saved, online, connection, left, options.isEmpty()) {
        if (online && seat != saved && !left && options.isNotEmpty()) send(seat)
    }
    return watching
}

/**
 * 换座过渡。整桌（牌、手牌、玩家卡）作为一个图层，新视角叠在旧视角上面淡入。旧视角全程不透明，
 * 中途不会变暗，也不会只换一半。过渡期间又换座时，先播完再转到最新选择。
 */
@Stable
internal class SeatTurn(seat: Int) {
    var seat by mutableIntStateOf(seat)
        private set
    var incoming by mutableStateOf<Int?>(null)
        private set
    private val progress = Animatable(0f)

    /** 正在转到或已停在的座位。 */
    val target get() = incoming ?: seat

    suspend fun to(next: Int) {
        if (next == seat) return
        progress.snapTo(0f)
        incoming = next
        // 新桌面首帧较重，先在透明状态下画好，再开始计时，避免一开始就跳过几帧。
        repeat(2) { withFrameNanos {} }
        progress.animateTo(1f, tween(TURN_MILLIS, easing = FastOutSlowInEasing))
        seat = next
        incoming = null
    }

    /** 大字和飘分没有底色，旧视角的须随过渡淡出。 */
    fun effectAlpha(of: Int) = when {
        of == incoming -> progress.value
        of != seat -> 0f
        incoming != null -> 1 - progress.value
        else -> 1f
    }

    @Composable
    fun Layers(content: @Composable (seat: Int) -> Unit) {
        for (shown in listOfNotNull(seat, incoming)) key(shown) {
            val entering = { shown == incoming }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (entering()) progress.value else 1f }) {
                CompositionLocalProvider(LocalEntering provides entering) { content(shown) }
            }
        }
    }
}

/** 所在图层是否正随换座淡入。此时出现的牌和徽章早已在桌上，直接就位，不播入场动画。 */
internal val LocalEntering = staticCompositionLocalOf { { false } }

/** round 不同即换新，直接就位。seat 为 null 表示牌桌未显示，保持原座位，尚无座位时用 mySeat。 */
@Composable
internal fun rememberSeatTurn(round: Any?, mySeat: Int?, seat: Int?): SeatTurn {
    val turn = remember(round) { SeatTurn(seat ?: mySeat ?: 0) }
    val wanted by rememberUpdatedState(seat)
    LaunchedEffect(turn) { snapshotFlow { wanted }.collect { if (it != null) turn.to(it) } }
    return turn
}

/** 观看对象选择条，占用胡牌后不再出现的操作按钮位。 */
@Composable
internal fun WatchBar(room: RoomView, options: List<Int>, watching: Int?, modifier: Modifier, choose: (Int?) -> Unit) {
    Row(modifier.background(Color(0xcc041a16), CircleShape).border(1.dp, Gold.copy(.28f), CircleShape).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Eye(Mist, Modifier.padding(start = 9.dp, end = 5.dp).size(17.dp, 11.dp))
        for (seat in listOf(null) + options) {
            val chosen = seat == watching
            Box(Modifier.clip(CircleShape).background(if (chosen) Gold else Color.Transparent)
                .clickable { choose(seat) }.padding(horizontal = 11.dp, vertical = 6.dp)) {
                Label(seat?.let(room::name) ?: "自己", 13, if (chosen) Dark else Paper, chosen, Modifier.widthIn(max = 66.dp))
            }
        }
    }
}

/** 小眼睛与观看人数，无人观看时不显示。 */
@Composable
internal fun Watchers(count: Int) {
    if (count == 0) return
    Row(Modifier.clearAndSetSemantics { contentDescription = "$count 人观看" }, verticalAlignment = Alignment.CenterVertically) {
        Eye(Mint, Modifier.size(12.dp, 8.dp))
        Label("$count", 10, Mint, true, Modifier.padding(start = 2.dp))
    }
}

@Composable
private fun Eye(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val line = size.height * .14f
        val middle = size.height / 2
        drawPath(Path().apply {
            moveTo(line, middle)
            quadraticTo(size.width / 2, -middle + line * 2, size.width - line, middle)
            quadraticTo(size.width / 2, size.height + middle - line * 2, line, middle)
            close()
        }, color, style = Stroke(line, join = StrokeJoin.Round))
        drawCircle(color, size.height * .22f, Offset(size.width / 2, middle))
    }
}
