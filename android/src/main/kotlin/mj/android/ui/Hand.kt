package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import mj.android.ui.table.OWN_MELD_START
import mj.android.ui.table.WON_ARROW_OUT
import mj.android.ui.table.ownMeldsWidth
import mj.android.ui.tiles.TILE_RATIO
import mj.android.ui.tiles.TileFace
import mj.rules.api.*

private val HAND_HEIGHT = 82.dp
private val HAND_TILE = 50.dp
private val GROUP_GAP = 10.dp
/** 胡张与其余手牌的间距。 */
private val WON_GAP = 24.dp
/** 手牌向上拖过这段距离后松手即出牌，牌已基本离开手牌行。 */
private val DISCARD_LINE = 52.dp

/** 本家手牌。牌组已平放在桌面左下角，手牌占用其右侧的余下宽度。 */
@Composable
internal fun Hand(round: RoundView, self: SeatView, enabled: Boolean, launch: Launch, modifier: Modifier, act: (Action) -> Unit) {
    var selected by remember(round.roundNo, round.decisionId, round.myHand) { mutableIntStateOf(-1) }
    val line = with(LocalDensity.current) { DISCARD_LINE.toPx() }
    // 手牌或决策变化后重建，未完成的拖动随之作废。
    val drag = remember(round.roundNo, round.decisionId, round.myHand, line) { HandDrag(line) }
    drag.Settle(enabled)
    val groups = self.won?.let { win ->
        val rest = if (round.myHand.size % 3 == 2) round.myHand - win.tile else round.myHand
        listOf(rest, listOf(win.tile))
    } ?: round.handGroups()
    val groupGap = if (self.won != null) WON_GAP else GROUP_GAP
    val tiles = groups.flatten()
    val gaps = groups.runningFold(0) { start, group -> start + group.size }.drop(1)
    val missing = tiles.any { it.suit == self.missingSuit }
    val drawnTile = round.myDrawn.takeIf { it != round.addingTile(self) }
    val drawnIndex = drawnTile?.let { new ->
        tiles.indexOfLast { (it.suit == self.missingSuit) == (new.suit == self.missingSuit) }
    }
    // 开局从左到右依次落牌，中途回到牌桌时直接显示。
    val dealing = remember(round.roundNo) { Animatable(if (round.phase == Phase.DING_QUE) 0f else 1f) }
    LaunchedEffect(round.roundNo) { dealing.animateTo(1f, tween(900, easing = LinearEasing)) }
    val entering = LocalEntering.current
    val arrival = remember(round.roundNo, round.wallRemaining) { Animatable(if (drawnTile != null && !entering()) 0f else 1f) }
    LaunchedEffect(arrival) { arrival.animateTo(1f, tween(260, easing = FastOutSlowInEasing)) }
    // 胡张在其余手牌合拢后落到右侧。
    val landing = remember(round.roundNo, self.won) { Animatable(if (self.won != null && !entering()) 0f else 1f) }
    LaunchedEffect(landing) { landing.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
    val melds = if (self.melds.isEmpty()) 0.dp else (OWN_MELD_START + ownMeldsWidth(self.melds.size)).dp
    BoxWithConstraints(modifier.fillMaxWidth().padding(start = melds).height(HAND_HEIGHT)) {
        val width = minOf(HAND_TILE, (maxWidth - 8.dp - groupGap * (groups.size - 1)) / tiles.size.coerceAtLeast(1) - .6.dp)
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(.6.dp, Alignment.CenterHorizontally)) {
            tiles.forEachIndexed { index, tile ->
                val fresh = index == drawnIndex
                if (index in gaps) Spacer(Modifier.width(groupGap - .6.dp))
                val discard = Action.Discard(tile)
                val dim = missing && tile.suit != self.missingSuit
                val canDiscard = enabled && !dim && discard in round.legal
                val dragged = drag.index == index
                val raised by animateDpAsState(if (selected == index && !dragged) 13.dp else 0.dp, spring(.5f, Spring.StiffnessMedium))
                val place = remember { arrayOf(Offset.Zero) }
                val throwOut = {
                    selected = -1
                    launch.from(place[0] + if (dragged) drag.offset else Offset.Zero)
                    act(discard)
                }
                Box(Modifier.zIndex(if (dragged) 1f else 0f).height(HAND_HEIGHT).launchPoint(place).drop {
                    if (self.won != null && index == tiles.lastIndex) landing.value
                    else if (fresh && dealing.value == 1f) arrival.value
                    else (dealing.value * (tiles.size + 5) - index).div(5).coerceIn(0f, 1f)
                }.dragOut(drag, index, canDiscard, throwOut).clickable(enabled = canDiscard) {
                    if (selected == index) throwOut() else selected = index
                }.padding(bottom = 4.dp), contentAlignment = Alignment.BottomCenter) {
                    HandShadow(Modifier.size(width, width * TILE_RATIO))
                    TileFace(tile, width, Modifier.graphicsLayer {
                        translationY = -raised.toPx()
                        if (dragged) {
                            translationX = drag.offset.x
                            translationY = drag.offset.y
                            // 离手的牌略微放大并随拖动方向倾斜。
                            scaleX = 1.08f
                            scaleY = 1.08f
                            rotationZ = (drag.offset.x / size.width * 2.4f).coerceIn(-9f, 9f)
                        }
                    }, dim, if (dragged) drag.armed else selected == index)
                    self.won?.fromSeat?.takeIf { index == tiles.lastIndex }?.let {
                        FromArrow(position(round.mySeat, it), Modifier.size(width, width * TILE_RATIO))
                    }
                }
            }
        }
    }
}

/** 胡张上指向点炮者的箭头，样式与桌面上的一致，跨在朝向对方的牌边上。 */
@Composable
private fun FromArrow(to: Position, modifier: Modifier) {
    Canvas(modifier) {
        val out = size.width * WON_ARROW_OUT
        val center = when (to) {
            Position.TOP -> Offset(size.width / 2, size.height * .133f - out)
            Position.BOTTOM -> Offset(size.width / 2, size.height + out)
            Position.LEFT -> Offset(-out, size.height * .56f)
            Position.RIGHT -> Offset(size.width + out, size.height * .56f)
        }
        val turn = when (to) { Position.TOP -> 0f; Position.RIGHT -> 90f; Position.BOTTOM -> 180f; Position.LEFT -> -90f }
        fun outline(scale: Float) = Path().apply {
            val r = size.width * scale
            moveTo(center.x, center.y - r)
            lineTo(center.x + .82f * r, center.y + .72f * r)
            lineTo(center.x, center.y + .36f * r)
            lineTo(center.x - .82f * r, center.y + .72f * r)
            close()
        }
        rotate(turn, center) {
            drawPath(outline(.34f), Color(0xff7a3300))
            drawPath(outline(.26f), Color(0xffffb52e))
        }
    }
}

/** 立牌在绒面上的投影，抬起牌时留在原处。 */
@Composable
private fun HandShadow(modifier: Modifier) {
    Canvas(modifier) {
        // 逐层外扩的圆角矩形叠出柔边。
        repeat(5) { i ->
            val spread = size.width * .016f * (i + 1)
            drawRoundRect(Color(0x1c000000), Offset(-spread, size.height * .1f), Size(size.width + 2 * spread, size.height * .9f + spread),
                CornerRadius(size.width * .1f + spread))
        }
    }
}
