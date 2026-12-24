package mj.android.ui.table

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import mj.android.ui.LocalEntering
import kotlin.math.abs

private val GEM_WIDTH = 17.dp
private val GEM_HEIGHT = 30.dp

/** 悬在最新弃牌上方的宝石指针，上下浮动，只改图层位移。 */
@Composable
internal fun Gem(camera: Camera, pose: Pose) {
    // 等弃牌落桌再出现。
    val entering = LocalEntering.current
    val shown = remember { Animatable(if (entering()) 1f else 0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(160, 300)) }
    val loop = rememberInfiniteTransition()
    val bob = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(560, easing = FastOutSlowInEasing), RepeatMode.Reverse))
    val twinkle = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)))
    val at = camera.above(pose, pose.width * .15f)
    with(LocalDensity.current) {
        val base = Modifier.offset(at.x.toDp() - GEM_WIDTH / 2, at.y.toDp() - GEM_HEIGHT)
        Canvas(base.size(GEM_WIDTH, GEM_HEIGHT).graphicsLayer {
            translationY = -5.dp.toPx() * bob.value - 14.dp.toPx() * (1 - shown.value)
            alpha = shown.value
        }) {
            val w = size.width
            val top = size.height * .16f
            val girdle = size.height * .34f
            val tip = size.height * .86f
            fun facet(color: Color, points: List<Offset>) = drawPath(Path().apply {
                moveTo(points[0].x, points[0].y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }, color)
            drawCircle(Brush.radialGradient(listOf(Color(0x99ffd23d), Color(0x00ffb300)), Offset(w / 2, girdle), w), w, Offset(w / 2, girdle))
            val a = Offset(w * .26f, top)
            val b = Offset(w * .74f, top)
            val left = Offset(0f, girdle)
            val right = Offset(w, girdle)
            val inL = Offset(w * .33f, girdle)
            val inR = Offset(w * .67f, girdle)
            val end = Offset(w / 2, tip)
            facet(Color(0xffffe98a), listOf(left, a, inL))
            facet(Color(0xfffff7cf), listOf(a, b, inR, inL))
            facet(Color(0xffffcf3a), listOf(b, right, inR))
            facet(Color(0xffffc11f), listOf(left, inL, end))
            facet(Color(0xffffe25e), listOf(inL, inR, end))
            facet(Color(0xffe58a00), listOf(inR, right, end))
        }
        // 棱角处一闪而过的高光。
        Canvas(base.size(GEM_WIDTH, GEM_HEIGHT).graphicsLayer {
            translationY = -5.dp.toPx() * bob.value
            val t = twinkle.value
            alpha = if (t < .3f) shown.value * (1 - abs(t - .15f) / .15f) else 0f
        }) {
            val c = Offset(size.width * .82f, size.height * .2f)
            val r = size.width * .38f
            drawLine(Color.White, c - Offset(r, 0f), c + Offset(r, 0f), 1.dp.toPx(), StrokeCap.Round)
            drawLine(Color.White, c - Offset(0f, r), c + Offset(0f, r), 1.dp.toPx(), StrokeCap.Round)
        }
    }
}
