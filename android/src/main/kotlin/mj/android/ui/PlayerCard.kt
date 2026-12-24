package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mj.android.net.net
import mj.android.ui.tiles.TileFace
import mj.rules.api.*
import mj.shared.RoomView

private val CARD_WIDTH = 76.dp
private val CardShape = RoundedCornerShape(9.dp)

/** 竖排玩家卡：头像、昵称、分数，已胡时在下方挂出胡张。 */
@Composable
internal fun PlayerCard(room: RoomView, round: RoundView, view: SeatView, modifier: Modifier) {
    val player = room.seats[view.seat] ?: return
    val active = round.acting(view)
    Column(modifier.width(CARD_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
        Portrait(player.player.avatar, 44.dp, active, player.online) {
            Badges(round, view, Modifier.align(Alignment.TopEnd).offset(x = 14.dp, y = (-1).dp))
        }
        Column(Modifier.offset(y = (-3).dp).fillMaxWidth().plate(active).padding(horizontal = 4.dp, vertical = 1.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Label(player.player.nickname, 11, if (active) Gold else Paper, true)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Score(player.total + round.payments.net()[view.seat])
                if (view.won == null) Watchers(room.watchers(view.seat))
            }
            round.status(view, player.online)?.let { Label(it.text, 10, it.color, true) }
        }
        view.won?.let { WonMark(it, Modifier.offset(y = (-1).dp)) }
    }
}

/** 横排玩家卡，用于对家。 */
@Composable
internal fun PlayerRow(room: RoomView, round: RoundView, view: SeatView, modifier: Modifier) {
    val player = room.seats[view.seat] ?: return
    val active = round.acting(view)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Portrait(player.player.avatar, 38.dp, active, player.online) {
            Badges(round, view, Modifier.align(Alignment.BottomStart).offset(x = (-9).dp))
        }
        Column(Modifier.padding(start = 2.dp).plate(active).padding(horizontal = 7.dp, vertical = 1.dp)) {
            Label(player.player.nickname, 11, if (active) Gold else Paper, true, Modifier.widthIn(max = 56.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Score(player.total + round.payments.net()[view.seat])
                if (view.won == null) Watchers(room.watchers(view.seat))
                round.status(view, player.online)?.let { Label(it.text, 10, it.color, true) }
            }
        }
    }
    view.won?.let { WonMark(it, modifier.offset(x = 30.dp, y = 42.dp)) }
}

private fun RoundView.acting(view: SeatView) = when (phase) {
    Phase.DING_QUE -> !view.dingQueChosen
    else -> phase == Phase.PLAYING && view.seat == currentSeat
}

private fun RoundView.status(view: SeatView, online: Boolean): Hint? = when {
    !online -> Hint("离线", Color(0xffff9a8a))
    phase == Phase.DING_QUE -> Hint(if (view.dingQueChosen) "已定缺" else "定缺中", Mint)
    else -> null
}

private fun Modifier.plate(active: Boolean) = background(
    Brush.verticalGradient(listOf(Color(0xe0172521), Color(0xe0060e0c))), CardShape,
).border(1.dp, if (active) Gold else Gold.copy(.28f), CardShape)

/** 本局已公开的收付即时计入，与服务端局末入账后的累计一致。本人胡牌前收付不下发，分数不变。分数变化时跳动一下。 */
@Composable
private fun Score(value: Int) {
    val bump = remember { Animatable(1f) }
    var last by remember { mutableIntStateOf(value) }
    LaunchedEffect(value) {
        if (value != last) {
            last = value
            bump.snapTo(1.5f)
            bump.animateTo(1f, spring(.45f, Spring.StiffnessLow))
        }
    }
    Label(value.signed(), 14, when {
        value > 0 -> Color(0xffffcf57)
        value < 0 -> Color(0xff9fd0ff)
        else -> Paper
    }, true, Modifier.graphicsLayer {
        scaleX = bump.value
        scaleY = bump.value
    })
}

@Composable
private fun Portrait(avatar: Int, size: Dp, active: Boolean, online: Boolean, badges: @Composable BoxScope.() -> Unit) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (active) Halo(size)
        Box(Modifier.alpha(if (online) 1f else .45f)) { Avatar(avatar, size) }
        badges()
    }
}

@Composable
private fun Badges(round: RoundView, view: SeatView, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (view.seat == round.dealer) Badge("庄", Color(0xfff0a020), Color(0xffb35a00))
        view.missingSuit?.let { suit ->
            key(round.roundNo) {
                Badge(suit.label, lerp(suit.tint, Color.White, .12f), lerp(suit.tint, Color.Black, .3f), Modifier.pop())
            }
        }
    }
}

@Composable
private fun Badge(text: String, light: Color, deep: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(5.dp)
    Box(modifier.size(18.dp).background(Brush.verticalGradient(listOf(light, deep)), shape)
        .border(1.dp, Color(0xccfff0cf), shape), contentAlignment = Alignment.Center) {
        Label(text, 11, Color.White, true)
    }
}

/** 行动中玩家头像外的光环：呼吸的底光加一道绕行的亮弧。 */
@Composable
private fun Halo(size: Dp) {
    val loop = rememberInfiniteTransition()
    val pulse = loop.animateFloat(.55f, 1f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse))
    val turn = loop.animateFloat(0f, 360f, infiniteRepeatable(tween(1800, easing = LinearEasing)))
    Canvas(Modifier.requiredSize(size * 1.5f).graphicsLayer { alpha = pulse.value }) {
        val r = this.size.minDimension / 2
        drawCircle(Brush.radialGradient(0f to Color(0xffffb52e), .62f to Color(0xccffa51e), 1f to Color(0x00ff9500)), r)
    }
    Canvas(Modifier.requiredSize(size * 1.14f).graphicsLayer { rotationZ = turn.value }) {
        val width = 2.4.dp.toPx()
        drawArc(Brush.sweepGradient(listOf(Color(0x00fff3b8), Color(0xfffffbe0))), 12f, 300f, false,
            Offset(width / 2, width / 2), androidx.compose.ui.geometry.Size(this.size.width - width, this.size.height - width),
            style = Stroke(width, cap = StrokeCap.Round))
    }
}

/** 已胡玩家的印记与胡张。 */
@Composable
private fun WonMark(win: WinRecord, modifier: Modifier) {
    Row(modifier.pop(), verticalAlignment = Alignment.CenterVertically) {
        BrushText("胡", 26, Color(0xffffe27a), Color(0xffa31a10))
        TileFace(win.tile, 20.dp, Modifier.padding(start = 3.dp))
    }
}
