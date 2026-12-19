package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex

/** 各家出牌的起点（窗口像素坐标）。本人为点击的那张手牌，其余为暗牌中心。只在动画开始时读取，不触发重组。 */
internal class Launches {
    private val points = mutableMapOf<Position, Offset>()
    operator fun get(side: Position) = points[side]
    operator fun set(side: Position, point: Offset) { points[side] = point }
}

private fun LayoutCoordinates.middle() = positionInRoot() + size.toSize().center

internal fun Modifier.launches(from: Launches, side: Position) = onGloballyPositioned { from[side] = it.middle() }

internal fun Modifier.launchPoint(into: Array<Offset>) = onGloballyPositioned { into[0] = it.middle() }

/** 打出的牌从出牌人处飞到牌河落点，由大变小。start 为 null 时直接就位。 */
@Composable
internal fun Modifier.flight(start: Offset?): Modifier {
    val from = remember { start }
    val progress = remember { Animatable(if (from == null) 1f else 0f) }
    val flying by remember { derivedStateOf { progress.value < 1f } }
    var target by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
    return zIndex(if (flying) 1f else 0f).onPlaced { target = it.middle() }.graphicsLayer {
        val left = 1 - progress.value
        if (from != null) {
            translationX = (from.x - target.x) * left
            translationY = (from.y - target.y) * left
        }
        scaleX = 1 + left * .9f
        scaleY = scaleX
    }
}

/** 从上方落下并淡入，用于摸牌和发牌。 */
internal fun Modifier.drop(height: Dp = 34.dp, progress: () -> Float) = graphicsLayer {
    val p = progress()
    translationY = -height.toPx() * (1 - p)
    alpha = p
}

/** 弹入：先略微放大再落定，用于碰杠牌组、定缺徽章和操作按钮。 */
@Composable
internal fun Modifier.pop(animate: Boolean = true, wait: Int = 0): Modifier {
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(300, wait, CubicBezierEasing(.2f, 1.5f, .45f, 1f)))
    }
    return graphicsLayer {
        scaleX = .4f + .6f * progress.value
        scaleY = scaleX
        alpha = progress.value.coerceIn(0f, 1f)
    }
}
