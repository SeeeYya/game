package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mj.android.net.TableEvent
import mj.rules.api.RoundEvent
import mj.rules.api.WinEvent
import mj.rules.api.WinRecord

/** 结算前保留最后桌面的时长，够播完胡牌和得分动画。 */
internal const val FINALE_MILLIS = 2800L

internal enum class Look(val light: Color, val deep: Color, val glow: Color) {
    PENG(Color(0xffd9ffe6), Color(0xff0e7a48), Color(0xff4be39a)),
    GANG(Color(0xffdcf1ff), Color(0xff1c5aa8), Color(0xff63b6ff)),
    HU(Color(0xfffff3b0), Color(0xffb3261a), Color(0xffffc23d)),
    PLAIN(Color(0xfffff6dc), Color(0xff39564d), Color(0xffd8e8d0)),
}

private class Cue(
    val text: String,
    val place: Alignment,
    val look: Look,
    val millis: Int,
    val size: Int = 58,
    val detail: String = "",
    val wait: Int = 0,
)

private fun place(side: Position) = when (side) {
    Position.BOTTOM -> BiasAlignment(0f, .34f)
    Position.RIGHT -> BiasAlignment(.56f, -.16f)
    Position.TOP -> BiasAlignment(0f, -.62f)
    Position.LEFT -> BiasAlignment(-.56f, -.16f)
}

/** 得分数字靠近各家头像，避开同侧的大字。 */
private fun scorePlace(side: Position) = when (side) {
    Position.BOTTOM -> BiasAlignment(-.76f, .3f)
    Position.RIGHT -> BiasAlignment(.93f, -.7f)
    Position.TOP -> BiasAlignment(-.42f, -.72f)
    Position.LEFT -> BiasAlignment(-.93f, -.7f)
}

internal fun WinRecord.shout(): String {
    val names = score.items.map { it.name }
    return when {
        WinEvent.QIANG_GANG.label in names -> "抢杠胡"
        WinEvent.GANG_SHANG_HUA.label in names -> "杠上开花"
        WinEvent.HAI_DI_LAO.label in names -> "海底捞"
        fromSeat == null -> "自摸"
        else -> "胡"
    }
}

private fun TableEvent.cues(mySeat: Int, name: (Int) -> String): List<Cue> {
    val event = event
    val middle = BiasAlignment(0f, -.14f)
    // 两侧同时有胡字时放到上方，互不遮挡。
    val high = BiasAlignment(0f, -1f)
    return when (event) {
        is RoundEvent.Dealt -> listOf(Cue("开局", middle, Look.PLAIN, 1300, 50, "${name(event.dealer)} 坐庄"))
        is RoundEvent.Melded -> {
            val at = place(position(mySeat, event.seat))
            listOf(if (event.meld.kind.isGang) Cue("杠", at, Look.GANG, 1000, 68) else Cue("碰", at, Look.PENG, 900, 64))
        }
        is RoundEvent.Won -> event.wins.map {
            val text = it.shout()
            val detail = if (it.scoreHidden) it.source(name) else "${it.score.pattern}  ${it.score.total} 番"
            Cue(text, place(position(mySeat, it.seat)), Look.HU, 2300, if (text.length > 2) 48 else 72,
                "${name(it.seat)}  $detail")
        } + listOfNotNull(Cue("一炮多响", high, Look.HU, 2000, 46, wait = 250).takeIf { event.wins.size > 1 })
        is RoundEvent.Ended -> listOfNotNull(
            Cue("流局", if (event.result.wins.isEmpty()) middle else high, Look.PLAIN, 1900, 56, "牌已摸完，查叫结算").takeIf { event.result.chaJiao.isNotEmpty() },
        )
        else -> emptyList()
    }
}

/** 正在播放的事件。bottom 为开始播放时位于下方的座位，换座后随旧视角淡出。 */
private class Playing(val event: TableEvent, val bottom: Int)

/** 碰杠胡大字与得分飘字。只播放进入界面之后到达的事件，不拦截触摸。 */
@Composable
internal fun TableEffects(events: List<TableEvent>, turn: SeatTurn, name: (Int) -> String) {
    var seen by remember { mutableLongStateOf(events.lastOrNull()?.id ?: 0) }
    val playing = remember { mutableStateListOf<Playing>() }
    LaunchedEffect(events) {
        playing += events.filter { it.id > seen }.map { Playing(it, turn.target) }
        events.lastOrNull()?.let { seen = it.id }
    }
    Box(Modifier.fillMaxSize()) {
        playing.forEach { item ->
            val event = item.event
            key(event.id) {
                if (event.event is RoundEvent.Won) Celebration()
                val cues = remember { event.cues(item.bottom, name) }
                var left by remember { mutableIntStateOf(cues.size + if (event.net == null) 0 else 1) }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = turn.effectAlpha(item.bottom) }) {
                    cues.forEach { cue -> Shout(cue, Modifier.align(cue.place)) { left-- } }
                    event.net?.let { net ->
                        CoinFlight(net, item.bottom)
                        FloatingScores(net, item.bottom) { left-- }
                    }
                }
                LaunchedEffect(left) { if (left <= 0) playing -= item }
            }
        }
    }
}

@Composable
private fun Shout(cue: Cue, modifier: Modifier, done: () -> Unit) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        time.animateTo(1f, tween(cue.millis, cue.wait, LinearEasing))
        done()
    }
    val slam = remember { CubicBezierEasing(.2f, 1.35f, .4f, 1f) }
    fun enter() = (time.value * cue.millis / 260f).coerceIn(0f, 1f)
    fun leave() = ((1 - time.value) * cue.millis / 260f).coerceIn(0f, 1f)
    val big = cue.look == Look.HU
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(if (big) 270.dp else 170.dp).graphicsLayer { alpha = enter() * leave() }) {
            burst(cue.look, time.value, cue.millis, big)
        }
        Column(Modifier.graphicsLayer {
            scaleX = 2.3f - 1.3f * slam.transform(enter())
            scaleY = scaleX
            alpha = enter() * leave()
        }, horizontalAlignment = Alignment.CenterHorizontally) {
            BrushText(cue.text, cue.size, cue.look.light, cue.look.deep)
            if (cue.detail.isNotEmpty()) {
                Label(cue.detail, 15, Gold, true, Modifier.ribbon().padding(horizontal = 26.dp, vertical = 3.dp))
            }
        }
    }
}

/** 立体毛笔字：投影、深色外描边、亮色内描边，字面自上而下渐变。 */
@Composable
internal fun BrushText(text: String, size: Int, light: Color, deep: Color, modifier: Modifier = Modifier) {
    val style = TextStyle(fontFamily = BrushFont, fontSize = size.sp, lineHeight = (size * 1.1f).sp)
    val line = with(LocalDensity.current) { size.sp.toPx() }
    fun outline(width: Float) = Stroke(line * width, join = StrokeJoin.Round, cap = StrokeCap.Round)
    // 四层文字叠成一个字，读屏只念一次。
    Box(modifier.clearAndSetSemantics { contentDescription = text }) {
        Text(text, Modifier.offset(y = (size * .06f).dp), maxLines = 1, softWrap = false,
            style = style.copy(color = Color(0x80000000), drawStyle = outline(.2f)))
        Text(text, maxLines = 1, softWrap = false, style = style.copy(color = lerp(deep, Color.Black, .3f), drawStyle = outline(.19f)))
        Text(text, maxLines = 1, softWrap = false, style = style.copy(color = deep, drawStyle = outline(.12f)))
        Text(text, maxLines = 1, softWrap = false, style = style.copy(
            brush = Brush.verticalGradient(0f to Color.White, .42f to light, .7f to lerp(light, deep, .18f), 1f to light)))
    }
}

/** 两端渐隐的深色飘带底。 */
private fun Modifier.ribbon() = background(Brush.horizontalGradient(
    listOf(Color.Transparent, Color(0xd9220f0a), Color(0xd9220f0a), Color.Transparent),
))

@Composable
private fun BoxScope.FloatingScores(net: List<Int>, mySeat: Int, done: () -> Unit) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        time.animateTo(1f, tween(1700, 550, LinearEasing))
        done()
    }
    net.forEachIndexed { seat, score ->
        if (score == 0) return@forEachIndexed
        val win = score > 0
        BrushText(score.signed(), 32, if (win) Color(0xffffe27a) else Color(0xffcfe4ff), if (win) Color(0xff9c3a10) else Color(0xff2c4a78),
            Modifier.align(scorePlace(position(mySeat, seat))).graphicsLayer {
                translationY = 14.dp.toPx() - 34.dp.toPx() * FastOutSlowInEasing.transform(time.value)
                alpha = minOf(time.value * 8, (1 - time.value) * 5, 1f)
            })
    }
}
