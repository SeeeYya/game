package mj.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import mj.android.R
import mj.android.ui.tiles.TileFace
import mj.rules.api.*

private val PengTint = Color(0xff17915a)
private val GangTint = Color(0xff2468b4)
private val HuTint = Color(0xffcf3321)
private val PassTint = Color(0xff5c6f6c)

@Composable
internal fun DingQue(round: RoundView, enabled: Boolean, modifier: Modifier, act: (Action) -> Unit) {
    val suits = round.legal.filterIsInstance<Action.DingQue>()
    val recommended = recommendedMissingSuit(round.myHand)
    Row(modifier.pop(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        BrushText("定缺", 32, Color(0xffffe9a0), Color(0xff5a2a0a))
        suits.forEach { option ->
            val count = round.myHand.count { it.suit == option.suit }
            val best = option.suit == recommended
            val art = when (option.suit) {
                Suit.WAN -> R.drawable.btn_wan
                Suit.TIAO -> R.drawable.btn_tiao
                else -> R.drawable.btn_tong
            }
            Medallion(art, option.suit.tint, 62.dp, enabled, "定缺${option.suit.label}",
                attention = best, note = if (best) "推荐 $count 张" else "$count 张") { act(option) }
        }
    }
}

@Composable
internal fun Actions(round: RoundView, enabled: Boolean, modifier: Modifier, act: (Action) -> Unit) {
    val order = listOf(Action.Peng::class, Action.Gang::class, Action.Hu::class, Action.Pass::class)
    val options = round.legal.filter { it::class in order }.sortedBy { order.indexOf(it::class) }
    if (options.isEmpty()) return
    key(round.decisionId) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            options.forEachIndexed { i, action ->
                Box(Modifier.pop(wait = i * 45)) {
                    val click = { act(action) }
                    when (action) {
                        Action.Peng -> Medallion(R.drawable.btn_peng, PengTint, 58.dp, enabled, "碰", click = click)
                        is Action.Gang -> Medallion(R.drawable.btn_gang, GangTint, 58.dp, enabled, "杠 ${action.tile.label}",
                            tile = action.tile, click = click)
                        Action.Hu -> Medallion(R.drawable.btn_hu, HuTint, 74.dp, enabled, if (round.robTile != null) "抢杠胡" else "胡",
                            attention = true, note = if (round.robTile != null) "抢杠" else null, click = click)
                        Action.Pass -> Medallion(R.drawable.btn_pass, PassTint, 50.dp, enabled, "过", click = click)
                        else -> Unit
                    }
                }
            }
        }
    }
}

/** 金边珐琅圆章按钮，按下时下沉。attention 带旋转光芒和扩散光圈，用于胡牌和推荐的定缺花色。 */
@Composable
private fun Medallion(
    @DrawableRes art: Int,
    tint: Color,
    size: Dp,
    enabled: Boolean,
    description: String,
    attention: Boolean = false,
    note: String? = null,
    tile: Tile? = null,
    click: () -> Unit,
) {
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .9f else 1f, spring(.5f, Spring.StiffnessMedium))
    Box(contentAlignment = Alignment.Center) {
        if (attention) Glory(tint, size)
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension / 2
            val at = center.copy(y = center.y + r * .14f)
            drawCircle(Brush.radialGradient(0f to Color(0xb0000000), .8f to Color(0x90000000), 1f to Color.Transparent, center = at, radius = r * 1.12f),
                r * 1.12f, at)
        }
        Image(painterResource(art), description, Modifier.size(size).graphicsLayer {
            scaleX = press
            scaleY = press
        }.clip(CircleShape).clickable(touches, null, enabled, onClick = click).semantics { contentDescription = description },
            colorFilter = if (enabled) null else ColorFilter.tint(Color(0xff7d8a88), BlendMode.Modulate))
        tile?.let { TileFace(it, 21.dp, Modifier.align(Alignment.TopEnd).offset(7.dp, (-7).dp)) }
        note?.let {
            Label(it, 11, Paper, true, Modifier.align(Alignment.BottomCenter).offset(y = 7.dp)
                .background(lerp(tint, Color.Black, .62f), CircleShape).padding(horizontal = 8.dp))
        }
    }
}

@Composable
private fun Glory(tint: Color, size: Dp) {
    val loop = rememberInfiniteTransition()
    val pulse = loop.animateFloat(.65f, 1f, infiniteRepeatable(tween(560, easing = FastOutSlowInEasing), RepeatMode.Reverse))
    val turn = loop.animateFloat(0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)))
    val wave = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearOutSlowInEasing)))
    val glow = lerp(tint, Color(0xffffe27a), .65f)
    // 光芒超出按钮，但不撑大按钮占位。
    Box(Modifier.size(size), contentAlignment = Alignment.Center) { Canvas(Modifier.requiredSize(size * 1.9f).graphicsLayer {
        alpha = pulse.value
        rotationZ = turn.value
    }) {
        val r = this.size.minDimension / 2
        drawCircle(Brush.radialGradient(0f to glow, .5f to glow.copy(.6f), .72f to glow.copy(.16f), 1f to Color.Transparent), r)
        val rays = Path().apply {
            repeat(12) {
                moveTo(center.x, center.y)
                for (side in floatArrayOf(-.07f, .07f)) {
                    val angle = it * PI.toFloat() / 6 + side
                    lineTo(center.x + r * cos(angle), center.y + r * sin(angle))
                }
                close()
            }
        }
        drawPath(rays, Brush.radialGradient(0f to glow, .5f to glow.copy(.75f), 1f to Color.Transparent, radius = r))
    } }
    Canvas(Modifier.size(size).graphicsLayer {
        scaleX = 1 + .55f * wave.value
        scaleY = scaleX
        alpha = (1 - wave.value) * .8f
    }) { drawCircle(glow, style = Stroke(2.dp.toPx())) }
}
