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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import mj.android.net.TableEvent
import mj.rules.api.RoundEvent
import mj.rules.api.WinEvent
import mj.rules.api.WinRecord

/** 结算前保留最后桌面的时长，够播完胡牌和得分动画。 */
internal const val FINALE_MILLIS = 2800L

private enum class Look(val light: Color, val deep: Color, val glow: Color) {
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
    Position.RIGHT -> BiasAlignment(.74f, -.16f)
    Position.TOP -> BiasAlignment(0f, -.62f)
    Position.LEFT -> BiasAlignment(-.74f, -.16f)
}

/** 得分数字靠近各家头像，避开同侧的大字。 */
private fun scorePlace(side: Position) = when (side) {
    Position.BOTTOM -> BiasAlignment(-.78f, .24f)
    Position.RIGHT -> BiasAlignment(.9f, -.62f)
    Position.TOP -> BiasAlignment(-.5f, -.74f)
    Position.LEFT -> BiasAlignment(-.9f, -.62f)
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

private fun TableEvent.cues(name: (Int) -> String): List<Cue> {
    val event = event
    val middle = BiasAlignment(0f, -.14f)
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
        } + listOfNotNull(Cue("一炮多响", middle, Look.HU, 2000, 46, wait = 250).takeIf { event.wins.size > 1 })
        is RoundEvent.Ended -> listOfNotNull(
            Cue("流局", middle, Look.PLAIN, 1900, 56, "牌已摸完，查叫结算").takeIf { event.result.chaJiao.isNotEmpty() },
        )
        else -> emptyList()
    }
}

/** 碰杠胡大字与得分飘字。只播放进入界面之后到达的事件，不拦截触摸。 */
@Composable
internal fun TableEffects(events: List<TableEvent>, name: (Int) -> String) {
    var seen by remember { mutableLongStateOf(events.lastOrNull()?.id ?: 0) }
    val playing = remember { mutableStateListOf<TableEvent>() }
    LaunchedEffect(events) {
        playing += events.filter { it.id > seen }
        events.lastOrNull()?.let { seen = it.id }
    }
    Box(Modifier.fillMaxSize()) {
        playing.forEach { event ->
            key(event.id) {
                val cues = remember { event.cues(name) }
                var left by remember { mutableIntStateOf(cues.size + if (event.net == null) 0 else 1) }
                cues.forEach { cue -> Shout(cue, Modifier.align(cue.place)) { left-- } }
                event.net?.let { net ->
                    FloatingScores(net, event.mySeat) { left-- }
                }
                LaunchedEffect(left) { if (left <= 0) playing -= event }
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
        Canvas(Modifier.size(if (big) 210.dp else 130.dp).graphicsLayer { alpha = enter() * leave() }) {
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

/** 描边毛笔字。 */
@Composable
internal fun BrushText(text: String, size: Int, light: Color, deep: Color, modifier: Modifier = Modifier) {
    val style = TextStyle(fontFamily = BrushFont, fontSize = size.sp, lineHeight = (size * 1.1f).sp)
    Box(modifier) {
        Text(text, maxLines = 1, softWrap = false, style = style.copy(color = deep,
            drawStyle = Stroke(size * .42f, join = StrokeJoin.Round, cap = StrokeCap.Round)))
        Text(text, maxLines = 1, softWrap = false, style = style.copy(
            brush = Brush.verticalGradient(listOf(Color.White, light, light))))
    }
}

/** 两端渐隐的深色飘带底。 */
private fun Modifier.ribbon() = background(Brush.horizontalGradient(
    listOf(Color.Transparent, Color(0xd9220f0a), Color(0xd9220f0a), Color.Transparent),
))

private fun DrawScope.burst(look: Look, time: Float, millis: Int, big: Boolean) {
    val c = size.center
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(listOf(look.glow.copy(.6f), look.glow.copy(.18f), Color.Transparent), c, r), r, c)
    // 落字瞬间扩散的圆环
    val ring = (time * millis / 520f).coerceIn(0f, 1f)
    if (ring < 1) drawCircle(look.glow.copy(1 - ring), r * (.3f + .7f * ring), c, style = Stroke(r * .09f * (1 - ring) + 1f))
    if (big) rotate(time * 70f, c) {
        repeat(14) {
            rotate(it * 360f / 14, c) {
                val ray = Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(c.x - r * .07f, c.y - r)
                    lineTo(c.x + r * .07f, c.y - r)
                    close()
                }
                drawPath(ray, Brush.radialGradient(listOf(look.glow.copy(.6f), Color.Transparent), c, r))
            }
        }
    }
    val random = Random(7)
    repeat(if (big) 34 else 14) {
        val angle = random.nextFloat() * 2 * PI.toFloat()
        val speed = .55f + random.nextFloat() * .75f
        val life = (time * millis / (700f + random.nextFloat() * 700f)).coerceIn(0f, 1f)
        val far = r * speed * (1 - (1 - life) * (1 - life))
        val at = c + Offset(cos(angle) * far, sin(angle) * far + r * .3f * life * life)
        drawCircle(if (it % 3 == 0) Color.White else look.glow, r * .022f * (1.6f - life), at, alpha = 1 - life)
    }
}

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
