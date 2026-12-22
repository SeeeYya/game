package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import mj.rules.api.Phase
import mj.rules.api.RoundView
import mj.rules.api.SEATS

internal val COMPASS_SIZE = 78.dp

private val sides = listOf(
    Position.BOTTOM to Alignment.BottomCenter, Position.RIGHT to Alignment.CenterEnd,
    Position.TOP to Alignment.TopCenter, Position.LEFT to Alignment.CenterStart,
)

/** 牌桌中央的方位盘：亮起的一侧是当前行动人，庄家为东，中间是余牌数。盘面与 [Halo] 同样独占图层。 */
@Composable
internal fun Compass(round: RoundView, modifier: Modifier = Modifier) {
    val active = position(round.mySeat, round.currentSeat).takeIf { round.phase == Phase.PLAYING }
    val pulse by rememberInfiniteTransition().animateFloat(
        .55f, 1f, infiniteRepeatable(tween(620, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    )
    Box(modifier.size(COMPASS_SIZE), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val w = size.width
            val corner = CornerRadius(w * .2f)
            drawRoundRect(Color(0x66000000), Offset(0f, w * .04f), size, corner)
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xff3c4a4c), Color(0xff141d1f))), cornerRadius = corner)
            drawRoundRect(Gold.copy(.55f), Offset(w * .015f, w * .015f), Size(w * .97f, w * .97f), corner, Stroke(w * .018f))
            sides.forEachIndexed { i, (side, _) ->
                rotate(-90f * i) {
                    val wedge = Path().apply {
                        moveTo(w * .2f, w * .93f)
                        lineTo(w * .8f, w * .93f)
                        lineTo(w * .67f, w * .71f)
                        lineTo(w * .33f, w * .71f)
                        close()
                    }
                    drawPath(wedge, Color.Black.copy(.32f))
                    if (side == active) {
                        drawPath(wedge, Brush.verticalGradient(listOf(Color(0xffffe9a0), Color(0xffff9a1f)), w * .7f, w * .95f), alpha = pulse)
                        drawPath(wedge, Color(0xffffc24d), alpha = pulse * .5f, style = Stroke(w * .05f, join = StrokeJoin.Round))
                    }
                }
            }
            drawCircle(Color(0xff0a1719), w * .235f)
            drawCircle(Color(0xff4f8f7c), w * .235f, style = Stroke(w * .015f))
        }
        sides.forEachIndexed { i, (side, align) ->
            val wind = "东南西北"[(round.mySeat + i - round.dealer + SEATS) % SEATS].toString()
            Label(wind, 10, if (side == active) Dark else Mist, true, Modifier.align(align).padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Label("${round.wallRemaining}", 18, if (round.wallRemaining <= 10) Color(0xffff9a6b) else Gold, true)
        }
    }
}
