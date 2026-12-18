package mj.android.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mj.android.net.name
import mj.android.ui.tiles.TileFace
import mj.rules.api.*
import mj.shared.RoomView

enum class Position { BOTTOM, RIGHT, TOP, LEFT }

fun position(mySeat: Int, seat: Int) = Position.entries[(seat - mySeat + SEATS) % SEATS]

internal fun RoundView.handWithDrawnLast(): List<Tile> {
    val tiles = myHand.toMutableList()
    // 补杠响应结束前，规则层仍把第四张记在手牌中。桌面上它已移到碰牌旁。
    if (robSeat == mySeat) robTile?.let { tiles.remove(it) }
    myDrawn?.let { if (tiles.remove(it)) tiles.add(it) }
    return tiles
}

private fun RoundView.addingTile(seat: SeatView) = robTile.takeIf { robSeat == seat.seat }

private fun RoundView.visibleBacks(seat: SeatView): Int {
    val pending = addingTile(seat) != null && seat.handCount == 14 - 3 * seat.melds.size
    return if (pending) seat.handCount - 1 else seat.handCount
}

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

@Composable
fun Table(room: RoomView, round: RoundView, enabled: Boolean, play: (Int, Int, Action) -> Unit) {
    val seats = round.seats.associateBy { position(round.mySeat, it.seat) }
    val self = seats.getValue(Position.BOTTOM)
    val top = seats.getValue(Position.TOP)
    val left = seats.getValue(Position.LEFT)
    val right = seats.getValue(Position.RIGHT)
    val act = { action: Action -> play(round.roundNo, round.decisionId, action) }

    Box(Modifier.fillMaxSize().background(Brush.radialGradient(
        listOf(Color(0xff238469), Color(0xff11604f), Color(0xff083c35)), radius = Float.POSITIVE_INFINITY,
    ))) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Gold.copy(.08f), size.height * .4f, style = Stroke(1.dp.toPx()))
            drawCircle(Gold.copy(.08f), size.height * .39f, style = Stroke(1.dp.toPx()))
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.height(46.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Player(room, round, top)
                Backs(round.visibleBacks(top))
                Melds(top.melds, round.addingTile(top), 20.dp)
            }
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Opponent(room, round, left, Modifier.weight(1f))
                River(round, left, Modifier.width(127.dp).fillMaxHeight())
                Column(Modifier.width(196.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    River(round, top, Modifier.weight(1f).fillMaxWidth())
                    Row(Modifier.height(52.dp).clip(RoundedCornerShape(26.dp)).background(Dark.copy(.8f))
                        .border(1.dp, Gold.copy(.6f), RoundedCornerShape(26.dp)).padding(horizontal = 17.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Label("第 ${round.roundNo}/${room.totalRounds} 局", 13, Mist)
                        Label("余 ${round.wallRemaining} 张", 17, Gold, true)
                    }
                    River(round, self, Modifier.weight(1f).fillMaxWidth())
                }
                River(round, right, Modifier.width(127.dp).fillMaxHeight())
                Opponent(room, round, right, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Player(room, round, self)
                Box(Modifier.weight(1f)) {
                    round.hint(room)?.let { Label(it.text, 13, it.color) }
                }
                Actions(round.legal, round.robTile != null, enabled, act)
            }
            Hand(round, self, enabled, act)
        }
    }
}

@Composable
private fun Player(room: RoomView, round: RoundView, view: SeatView) {
    val player = room.seats[view.seat] ?: return
    val active = if (round.phase == Phase.DING_QUE) !view.dingQueChosen else view.seat == round.currentSeat
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.clip(shape).background(if (active) Gold else Dark.copy(.82f))
        .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Avatar(player.player.avatar, 30.dp)
        Column {
            Label(player.player.nickname, 13, if (active) Dark else Paper, true, Modifier.widthIn(max = 70.dp))
            val status = when {
                !player.online -> "离线"
                view.won != null -> "已胡"
                view.missingSuit != null -> "缺${view.missingSuit?.label}"
                view.dingQueChosen -> "已定缺"
                else -> "定缺中"
            }
            Label("$status  ${player.total.signed()}", 11, if (active) Ink else Mint)
        }
        if (view.seat == round.dealer) {
            Label("庄", 12, Paper, true, Modifier.background(Red, CircleShape).padding(4.dp, 1.dp))
        }
    }
}

@Composable
private fun Opponent(room: RoomView, round: RoundView, seat: SeatView, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Player(room, round, seat)
        Backs(round.visibleBacks(seat))
        seat.melds.chunked(2).forEach { Melds(it, round.addingTile(seat), 18.dp) }
    }
}

@Composable
private fun Backs(count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        repeat(count) { TileFace(null, 10.dp) }
    }
}

@Composable
private fun Melds(melds: List<Meld>, addingTile: Tile?, maxTileWidth: Dp, modifier: Modifier = Modifier) {
    if (melds.isEmpty()) return
    BoxWithConstraints(modifier) {
        val faces = melds.map { it.faces(addingTile) }
        val count = faces.sumOf { it.size }
        // 先量完可点击的手牌，再按剩余像素均分牌组，防止多杠时挤掉最后一张手牌。
        val width = with(LocalDensity.current) {
            val gaps = (melds.size - 1) * 8.dp.roundToPx() + (count - melds.size) * 1.dp.roundToPx()
            minOf(maxTileWidth, ((constraints.maxWidth - gaps) / count).coerceAtLeast(1).toDp())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            melds.forEachIndexed { index, meld ->
                val adding = meld.tile == addingTile
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (adding) {
                        Label("补杠", 11, Dark, true, Modifier.align(Alignment.End)
                            .background(Gold, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp))
                    } else {
                        Label(meld.kind.label, 10, Gold, true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        faces[index].forEachIndexed { i, tile ->
                            TileFace(tile, width, highlighted = adding && i == 3)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun River(round: RoundView, seat: SeatView, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val count = seat.discards.size
        if (count == 0) return@BoxWithConstraints
        // 牌河增长时增加行数并等比缩牌，最后一张始终可见。
        var cols = (maxWidth.value / 21f).toInt().coerceAtLeast(1)
        fun rows() = (count + cols - 1) / cols
        while (cols < count && maxHeight.value / rows() / 1.38f < maxWidth.value / (cols + 1)) cols++
        val width = minOf(20f, maxWidth.value / cols - 1.2f, (maxHeight.value / rows() - 1.2f) / 1.38f).dp
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            seat.discards.chunked(cols).forEachIndexed { row, tiles ->
                Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    tiles.forEachIndexed { col, tile ->
                        val last = round.robTile == null && round.lastDiscardSeat == seat.seat && round.lastDiscard == tile &&
                            row * cols + col == count - 1
                        TileFace(tile, width, highlighted = last)
                    }
                }
            }
        }
    }
}

@Composable
private fun Actions(legal: List<Action>, robbing: Boolean, enabled: Boolean, act: (Action) -> Unit) {
    val options = legal.filterNot { it is Action.Discard }
    if (options.isEmpty()) return
    Row(Modifier.widthIn(max = 460.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        if (options.any { it is Action.DingQue }) Label("定缺", 16, Gold, true)
        options.forEach { action ->
            val title = when (action) {
                is Action.DingQue -> action.suit.label
                Action.Pass -> "过"
                Action.Peng -> "碰"
                is Action.Gang -> "杠 " + action.tile.label
                Action.Hu -> if (robbing) "抢杠胡" else "胡"
                is Action.Discard -> return@forEach
            }
            val fill = when (action) {
                Action.Hu -> Red
                Action.Pass -> Dark
                else -> Gold
            }
            Pill(title, Modifier.widthIn(min = 58.dp), fill, if (fill == Gold) Dark else Paper, enabled) { act(action) }
        }
    }
}

@Composable
private fun Hand(round: RoundView, self: SeatView, enabled: Boolean, act: (Action) -> Unit) {
    var selected by remember(round.roundNo, round.decisionId, round.myHand) { mutableIntStateOf(-1) }
    val tiles = round.handWithDrawnLast()
    val missing = tiles.any { it.suit == self.missingSuit }
    val drawn = round.myDrawn != null && round.myDrawn != round.addingTile(self)
    Row(Modifier.height(80.dp), verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
        if (self.melds.isNotEmpty()) {
            Melds(self.melds, round.addingTile(self), 48.dp, Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
        }
        tiles.forEachIndexed { index, tile ->
            if (drawn && index == tiles.lastIndex) Spacer(Modifier.width(12.dp))
            val discard = Action.Discard(tile)
            val dim = missing && tile.suit != self.missingSuit
            val canDiscard = enabled && !dim && discard in round.legal
            val raised by animateDpAsState(if (selected == index) 11.dp else 0.dp)
            Box(Modifier.height(80.dp).clickable(enabled = canDiscard) {
                if (selected == index) {
                    selected = -1
                    act(discard)
                } else selected = index
            }, contentAlignment = Alignment.BottomCenter) {
                TileFace(tile, 48.dp, Modifier.offset(y = -raised), dim, selected == index)
            }
        }
    }
}
