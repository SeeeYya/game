package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** 大字背后的光：底光、落字瞬间的冲击环、放射光芒和带拖尾的火星。 */
internal fun DrawScope.burst(look: Look, time: Float, millis: Int, big: Boolean) {
    val c = size.center
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(0f to look.glow.copy(.75f), .4f to look.glow.copy(.3f), 1f to Color.Transparent, center = c, radius = r), r, c)
    if (big) {
        rays(look.glow, r, 12, time * 60f, .085f)
        rays(Color.White, r * .8f, 9, -time * 40f, .035f)
    }
    for (delay in if (big) listOf(0f, .22f) else listOf(0f)) {
        val ring = ((time * millis / 620f) - delay).coerceIn(0f, 1f)
        if (ring > 0 && ring < 1) {
            val eased = 1 - (1 - ring) * (1 - ring)
            drawCircle(look.glow.copy(1 - ring), r * (.25f + .75f * eased), c, style = Stroke(r * .12f * (1 - ring) + 1f))
        }
    }
    val random = Random(7)
    repeat(if (big) 46 else 22) {
        val angle = random.nextFloat() * 2 * PI.toFloat()
        val speed = .6f + random.nextFloat() * .7f
        val life = (time * millis / (600f + random.nextFloat() * 700f)).coerceIn(0f, 1f)
        fun at(t: Float): Offset {
            val far = r * speed * (1 - (1 - t) * (1 - t))
            return c + Offset(cos(angle) * far, sin(angle) * far + r * .34f * t * t)
        }
        if (life < 1) drawLine(if (it % 3 == 0) Color.White else look.glow, at((life - .1f).coerceAtLeast(0f)), at(life),
            r * .026f * (1.4f - life), StrokeCap.Round, alpha = 1 - life)
    }
}

private fun DrawScope.rays(color: Color, r: Float, count: Int, turn: Float, half: Float) = rotate(turn) {
    val path = Path().apply {
        repeat(count) {
            moveTo(center.x, center.y)
            for (side in floatArrayOf(-half, half)) {
                val angle = it * 2 * PI.toFloat() / count + side
                lineTo(center.x + r * cos(angle), center.y + r * sin(angle))
            }
            close()
        }
    }
    drawPath(path, Brush.radialGradient(0f to color.copy(.8f), .5f to color.copy(.35f), 1f to Color.Transparent, center = center, radius = r))
}

private class Flake(random: Random) {
    val x = random.nextFloat()
    val sway = random.nextFloat() * 6.28f
    val speed = .75f + random.nextFloat() * .6f
    val spin = 2f + random.nextFloat() * 5f
    val wait = random.nextFloat() * .35f
    val size = 4.5f + random.nextFloat() * 4f
    val color = listOf(Color(0xffffd34d), Color(0xffff5a3c), Color(0xfffff0b8), Color(0xffffa42b), Color(0xff57d79a))[random.nextInt(5)]
}

private const val CELEBRATION_MILLIS = 2600

/** 胡牌时压暗四周，金箔与彩纸从上方飘落。 */
@Composable
internal fun Celebration() {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) { time.animateTo(1f, tween(CELEBRATION_MILLIS, easing = LinearEasing)) }
    val flakes = remember { Random(11).let { random -> List(70) { Flake(random) } } }
    Canvas(Modifier.toScreenEdges().fillMaxSize()) {
        val t = time.value
        val fade = minOf(t * 12, (1 - t) * 5, 1f).coerceAtLeast(0f)
        drawRect(Brush.radialGradient(0f to Color(0x33000000), 1f to Color(0xc0000000), center = center, radius = size.width * .6f), alpha = fade)
        // 落字瞬间的一闪。
        val flash = 1 - abs(t * CELEBRATION_MILLIS - 130) / 130
        if (flash > 0) drawRect(Color(0xfffff1c4), alpha = flash * .16f)
        for (flake in flakes) {
            val life = (t - flake.wait * .5f) * flake.speed * 1.5f
            if (life !in 0f..1f) continue
            val w = flake.size.dp.toPx()
            val at = Offset(size.width * flake.x + sin(life * 7 + flake.sway) * 16.dp.toPx(), (size.height + 2 * w) * life * (.55f + .45f * life) - w)
            rotate(flake.sway * 57 + life * 260, at) {
                // 绕自身长轴翻转，忽宽忽窄。
                scale(1f, abs(cos(life * flake.spin * 3 + flake.sway)).coerceAtLeast(.12f), at) {
                    drawRect(flake.color, at - Offset(w / 2, w * .32f), Size(w, w * .64f), alpha = fade)
                }
            }
        }
    }
}

private const val COINS = 9
private const val COIN_MILLIS = 1500

/** 金币从付分的玩家飞向得分的玩家。 */
@Composable
internal fun CoinFlight(net: List<Int>, mySeat: Int) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) { time.animateTo(1f, tween(COIN_MILLIS, 450, LinearEasing)) }
    val routes = remember(net) {
        val payers = net.indices.filter { net[it] < 0 }
        val winners = net.indices.filter { net[it] > 0 }
        payers.flatMap { from -> winners.map { to -> position(mySeat, from) to position(mySeat, to) } }
    }
    Canvas(Modifier.fillMaxSize()) {
        val now = time.value * COIN_MILLIS
        if (now <= 0f || time.value >= 1f) return@Canvas
        routes.forEachIndexed { route, (from, to) ->
            val a = cardCenter(from)
            val b = cardCenter(to)
            val normal = (b - a).let { Offset(-it.y, it.x) } * .16f
            repeat(COINS) { i ->
                val p = ((now - i * 65 - route * 40) / 720).coerceIn(0f, 1f)
                if (p <= 0f || p >= 1f) return@repeat
                val eased = p * p * (3 - 2 * p)
                val bend = 4 * p * (1 - p) * (1 + (i % 3 - 1) * .5f)
                coin(a + (b - a) * eased + normal * bend, 6.5.dp.toPx() * (1 + .35f * bend.coerceAtMost(1f)), now * .012f + i)
            }
        }
    }
}

/** 各家玩家卡头像的中心，与 [Table] 中的摆放一致。 */
private fun DrawScope.cardCenter(side: Position) = when (side) {
    Position.LEFT -> Offset(46.dp.toPx(), 106.dp.toPx())
    Position.RIGHT -> Offset(size.width - 46.dp.toPx(), 106.dp.toPx())
    Position.TOP -> Offset((topPlayerStart(size.width.toDp()) + 19.dp).toPx(), 22.dp.toPx())
    Position.BOTTOM -> Offset(46.dp.toPx(), size.height - 145.dp.toPx())
}

private fun DrawScope.coin(at: Offset, r: Float, spin: Float) {
    val turn = cos(spin)
    scale(abs(turn).coerceAtLeast(.18f), 1f, at) {
        drawCircle(Color(0xff8a4a00), r * 1.1f, at + Offset(0f, r * .12f))
        drawCircle(Brush.verticalGradient(listOf(Color(0xfffff2a8), Color(0xffffb41f)), at.y - r, at.y + r), r, at)
        drawCircle(Color(0xffd98300), r * .74f, at, style = Stroke(r * .13f))
        drawRect(Color(0xffb86a00), at - Offset(r * .24f, r * .24f), Size(r * .48f, r * .48f))
    }
}
