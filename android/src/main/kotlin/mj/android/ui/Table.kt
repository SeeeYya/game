package mj.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import mj.android.net.name
import mj.android.ui.table.*
import mj.rules.api.*
import mj.shared.RoomView

enum class Position { BOTTOM, RIGHT, TOP, LEFT }

fun position(mySeat: Int, seat: Int) = Position.entries[(seat - mySeat + SEATS) % SEATS]

/**
 * 手牌从左到右的分组，组间留空。缺门牌整组放在最右，刚摸的牌单独成组：
 * 摸到缺门牌时排在最末，否则排在缺门牌左侧。
 */
internal fun RoundView.handGroups(): List<List<Tile>> {
    val tiles = myHand.toMutableList()
    // 补杠响应结束前，规则层仍把第四张记在手牌中。桌面上它已移到碰牌旁。
    if (robSeat == mySeat) robTile?.let { tiles.remove(it) }
    val drawn = listOfNotNull(myDrawn?.takeIf { tiles.remove(it) })
    val missingSuit = seats.first { it.seat == mySeat }.missingSuit
    val (missing, kept) = tiles.partition { it.suit == missingSuit }
    val groups = if (drawn.any { it.suit == missingSuit }) listOf(kept, missing, drawn) else listOf(kept, drawn, missing)
    return groups.filter { it.isNotEmpty() }
}

/** 推荐定缺的花色：张数最少的一门，张数相同时取对子和搭子最少的一门。 */
internal fun recommendedMissingSuit(hand: List<Tile>): Suit {
    fun links(tiles: List<Tile>) = tiles.indices.sumOf { i ->
        tiles.drop(i + 1).sumOf { (3 - abs(it.rank - tiles[i].rank)).coerceAtLeast(0) }
    }
    val suits = Suit.NUMBERED.associateWith { suit -> hand.filter { it.suit == suit } }
    return Suit.NUMBERED.minWith(compareBy({ suits.getValue(it).size }, { links(suits.getValue(it)) }))
}

internal fun RoundView.addingTile(seat: SeatView) = robTile.takeIf { robSeat == seat.seat }

internal fun RoundView.visibleBacks(seat: SeatView): Int {
    val pending = addingTile(seat) != null && seat.handCount == 14 - 3 * seat.melds.size
    return if (pending) seat.handCount - 1 else seat.handCount
}

/** 不含胡张的手牌数。自摸的那张在规则层仍计入手牌。 */
internal val SeatView.downCount get() = if (won != null && handCount % 3 == 2) handCount - 1 else handCount

internal fun Meld.faces(addingTile: Tile?): List<Tile?> = when {
    kind == MeldKind.AN_GANG -> listOf(null, tile, tile, null)
    kind == MeldKind.PENG && tile != addingTile -> List(3) { tile }
    else -> List(4) { tile }
}

internal data class Hint(val text: String, val color: Color)

internal const val WAITING_OTHERS = "等待其他玩家"

/**
 * 操作栏左侧的提示。弃牌或抢杠响应窗口内（出牌或补杠者不在 waitingFor 中）不点名，
 * 以免暴露谁有碰杠胡；本人有操作时只显示按钮。定缺进度与当前摸打座位本就公开，照常点名。
 */
internal fun RoundView.hint(room: RoomView): Hint? {
    val responding = phase == Phase.PLAYING && currentSeat !in waitingFor
    val others = waitingFor.filter { it != mySeat }
    return when {
        responding && legal.isEmpty() -> Hint(WAITING_OTHERS, Mist)
        !responding && others.isNotEmpty() -> Hint("等待 " + others.joinToString("、") { room.name(it) }, Mist)
        passedHu -> Hint("过手胡", Gold)
        legal.any { it is Action.Discard } -> Hint("请选择出牌", Mint)
        else -> null
    }
}

/** 行动中的座位多一张刚摸的牌，与其余暗牌隔开显示。 */
internal fun RoundView.holdsDrawn(seat: SeatView) =
    phase == Phase.PLAYING && currentSeat == seat.seat && robTile == null && seat.handCount % 3 == 2

/** 对家玩家卡的左边距。桌面居中，屏幕更宽时卡片随之右移，不压到上家的碰杠。 */
internal fun topPlayerStart(width: Dp) = maxOf(196.dp, width / 2 - 224.dp)

/** round 的 mySeat 为下方的座位，观看他人时即被观看者。hints 为 false 时不显示提示，位置让给观看选择条。 */
@Composable
fun Table(room: RoomView, round: RoundView, enabled: Boolean, hints: Boolean = true, play: (Int, Int, Action) -> Unit) {
    val seats = round.seats.associateBy { position(round.mySeat, it.seat) }
    val self = seats.getValue(Position.BOTTOM)
    val launch = remember { Launch() }
    val act = { action: Action -> play(round.roundNo, round.decisionId, action) }

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { launch.origin = it.positionInRoot() }) {
        val camera = rememberCamera(maxWidth, maxHeight)
        TableScene(round, camera, launch)
        round.seats.firstOrNull { round.addingTile(it) != null }?.let { AddingTag(round, it, camera) }

        // 三家的玩家卡贴着屏幕边缘，立牌与碰杠都在桌面上，互不遮挡。
        PlayerRow(room, round, seats.getValue(Position.TOP), Modifier.align(Alignment.TopStart).padding(start = topPlayerStart(maxWidth), top = 3.dp))
        PlayerCard(room, round, seats.getValue(Position.LEFT), Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 84.dp))
        PlayerCard(room, round, seats.getValue(Position.RIGHT), Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = 84.dp))
        PlayerCard(room, round, self, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 88.dp))
        round.hint(room)?.takeIf { hints }?.let {
            // 平时放在右下角的按钮位，不压牌河与碰杠。定缺时中间是按钮，右侧留给下家立牌，挪到左边；
            // 过手胡提示会与碰杠按钮同时出现，移到中间。
            val place = when {
                round.legal.any { it is Action.DingQue } -> Modifier.align(Alignment.BottomStart).padding(start = 102.dp)
                round.legal.any { it == Action.Pass } -> Modifier.align(Alignment.BottomCenter)
                else -> Modifier.align(Alignment.BottomEnd).padding(end = 14.dp)
            }
            Label(it.text, 13, it.color, modifier = place.padding(bottom = 92.dp)
                .widthIn(max = 160.dp).background(Color(0xb3041a16), CircleShape).padding(12.dp, 4.dp))
        }
        Hand(round, self, enabled, launch, Modifier.align(Alignment.BottomStart), act)
        if (round.legal.any { it is Action.DingQue }) {
            DingQue(round, enabled, Modifier.align(Alignment.BottomCenter).padding(bottom = 94.dp), act)
        } else {
            Actions(round, enabled, Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 94.dp), act)
        }
    }
}

/** 补杠等待抢杠期间，标在第四张牌上方。 */
@Composable
private fun AddingTag(round: RoundView, seat: SeatView, camera: Camera) {
    val piece = remember(round, camera) { round.pieces(camera).firstOrNull { it.key.seat == seat.seat && it.highlighted } } ?: return
    val at = camera.above(piece.pose, piece.pose.width * .9f)
    with(LocalDensity.current) {
        Label("补杠", 12, Dark, true, Modifier.offset(at.x.toDp() - 17.dp, at.y.toDp() - 18.dp).pop()
            .background(Gold, CircleShape).padding(horizontal = 6.dp))
    }
}
