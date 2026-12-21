package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

/** 各家出牌的起点（窗口像素坐标）。本人为点击或拖出的那张手牌，其余为暗牌中心。只在动画开始时读取，不触发重组。 */
internal class Launches {
    private val points = mutableMapOf<Position, Offset>()
    operator fun get(side: Position) = points[side]
    operator fun set(side: Position, point: Offset) { points[side] = point }
}

private fun LayoutCoordinates.middle() = positionInRoot() + size.toSize().center

internal fun Modifier.launches(from: Launches, side: Position) = onGloballyPositioned { from[side] = it.middle() }

internal fun Modifier.launchPoint(into: Array<Offset>) = onGloballyPositioned { into[0] = it.middle() }

/** 拖出后等待桌面更新的时间，到时手牌仍未变化则视为没打出，牌回到手中。 */
private const val THROWN_MILLIS = 400L

/** 拖动中的手牌。位移只在绘制时读取，拖动不会引起整排手牌重组。 */
internal class HandDrag(private val line: Float) {
    /** 离开原位的手牌序号，没有则为 -1。 */
    var index by mutableIntStateOf(-1)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private var held by mutableStateOf(false)
    private var thrown = false

    /** 已拖过出牌线，此时松手即出牌。 */
    val armed by derivedStateOf { held && offset.y <= -line }

    /** 同一时刻只拖一张牌，第二根手指不生效。 */
    fun start(tile: Int): Boolean {
        if (held) return false
        index = tile
        offset = Offset.Zero
        held = true
        return true
    }

    fun move(by: Offset) { offset += by }

    fun release(throwing: Boolean) {
        thrown = throwing
        held = false
    }

    /** 松手后没有打出的牌弹回原位。打出的牌停在松手处，等桌面更新后从那里飞向牌河。 */
    @Composable
    fun Settle(enabled: Boolean) {
        LaunchedEffect(this, held, enabled) {
            if (held || index < 0 || thrown && !enabled) return@LaunchedEffect
            if (thrown) delay(THROWN_MILLIS)
            animate(Offset.VectorConverter, offset, Offset.Zero, animationSpec = spring(.8f, Spring.StiffnessMedium)) { value, _ ->
                if (!held) offset = value
            }
            index = -1
        }
    }
}

/** 按住手牌拖动，拖过出牌线后松手即 discard。 */
@Composable
internal fun Modifier.dragOut(drag: HandDrag, index: Int, enabled: Boolean, discard: () -> Unit): Modifier {
    val allowed by rememberUpdatedState(enabled)
    val action by rememberUpdatedState(discard)
    return pointerInput(drag, index) {
        var mine = false
        detectDragGestures(
            onDragStart = { mine = allowed && drag.start(index) },
            onDragEnd = {
                if (mine) {
                    val throwing = drag.armed && allowed
                    drag.release(throwing)
                    if (throwing) action()
                }
            },
            onDragCancel = { if (mine) drag.release(false) },
        ) { _, amount -> if (mine) drag.move(amount) }
    }
}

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
