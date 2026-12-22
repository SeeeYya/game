package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.ceil
import mj.android.net.name
import mj.android.net.net
import mj.android.ui.tiles.TILE_RATIO
import mj.android.ui.tiles.TileFace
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

private val OPPONENT_WIDTH = 150.dp
private val HAND_HEIGHT = 82.dp
private const val RIVER_TILE = 22f
private const val RIVER_GAP = 1f
private val CENTER_WIDTH = ((RIVER_TILE + RIVER_GAP) * 7 + RIVER_GAP).dp
/** 手牌向上拖过这段距离后松手即出牌，牌已基本离开手牌行。 */
private val DISCARD_LINE = 52.dp

@Composable
fun Table(room: RoomView, round: RoundView, enabled: Boolean, play: (Int, Int, Action) -> Unit) {
    val seats = round.seats.associateBy { position(round.mySeat, it.seat) }
    val self = seats.getValue(Position.BOTTOM)
    val top = seats.getValue(Position.TOP)
    val left = seats.getValue(Position.LEFT)
    val right = seats.getValue(Position.RIGHT)
    val launches = remember { Launches() }
    val act = { action: Action -> play(round.roundNo, round.decisionId, action) }

    Box(Modifier.fillMaxSize()) {
        Felt()
        // 四家牌河共用方桌，左右留出暗牌和玩家信息，底部避开手牌和操作按钮。
        Row(Modifier.align(Alignment.Center).padding(horizontal = OPPONENT_WIDTH + 12.dp, vertical = 4.dp)
            .aspectRatio(1f).drawBehind {
                val corner = CornerRadius(8.dp.toPx())
                drawRoundRect(Color(0x0c8fffd6), cornerRadius = corner)
                drawRoundRect(Dark.copy(.42f), cornerRadius = corner, style = Stroke(2.dp.toPx()))
                drawRoundRect(Mint.copy(.34f), Offset(0f, 1.dp.toPx()), size, corner, Stroke(.7.dp.toPx()))
            }.padding(start = 10.dp, end = 10.dp, top = 50.dp, bottom = HAND_HEIGHT + 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val flank = Modifier.weight(1f).padding(start = 4.dp, end = 4.dp, bottom = 54.dp)
                .heightIn(max = 210.dp).fillMaxHeight()
            River(round, left, launches, flank)
            Column(Modifier.width(CENTER_WIDTH).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                River(round, top, launches, Modifier.weight(1f).fillMaxWidth())
                Compass(round, Modifier.padding(vertical = 3.dp))
                River(round, self, launches, Modifier.weight(1f).fillMaxWidth())
            }
            River(round, right, launches, flank)
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // 顶部两侧留给房间信息与菜单。
            Row(Modifier.padding(start = 202.dp, end = 222.dp).height(50.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Player(room, round, top)
                WonMark(top)
                TopHand(round.visibleBacks(top), round.holdsDrawn(top), Modifier.launches(launches, Position.TOP))
                Melds(round.roundNo, top.melds, round.addingTile(top), 18.dp, tag = Alignment.BottomEnd to DpOffset(0.dp, 16.dp))
            }
            Row(Modifier.fillMaxWidth().weight(1f).padding(top = 3.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Opponent(room, round, left, launches)
                Opponent(room, round, right, launches)
            }
            // 长昵称的等待提示只占左侧，给本家最后一行弃牌留出空间。
            Row(Modifier.align(Alignment.Start).fillMaxWidth(.5f).padding(end = CENTER_WIDTH / 2).height(46.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Player(room, round, self)
                WonMark(self)
                round.hint(room)?.let {
                    Label(it.text, 13, it.color, modifier = Modifier.background(Dark.copy(.5f), CircleShape).padding(12.dp, 4.dp))
                }
            }
            Hand(round, self, enabled, launches, act)
        }
        if (round.legal.any { it is Action.DingQue }) {
            DingQue(round, enabled, Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp), act)
        } else {
            Actions(round, enabled, Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 90.dp), act)
        }
    }
}

/** 方形桌心居中，外侧绒面延伸到手牌下方，木边沿两侧向远处收窄。 */
@Composable
private fun Felt() {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xff211b1e), Color(0xff422920), Color(0xff241918))))
        val rim = 16.dp.toPx()
        val felt = Path().apply {
            moveTo(w * .115f, -rim)
            lineTo(w * .885f, -rim)
            lineTo(w * 1.04f, h + rim)
            lineTo(-w * .04f, h + rim)
            close()
        }
        drawPath(felt, Color(0xff130f10), style = Stroke(rim * 2))
        drawPath(felt, Color(0xff533226), style = Stroke(rim * 1.7f))
        drawPath(felt, Brush.radialGradient(listOf(Color(0xff248e70), Color(0xff0b6954), Color(0xff04332e)),
            center, w * .51f))
        drawPath(felt, Gold.copy(.72f), style = Stroke(1.dp.toPx()))
    }
}

/** 行动中的座位多一张刚摸的牌，与其余暗牌隔开显示。 */
private fun RoundView.holdsDrawn(seat: SeatView) =
    phase == Phase.PLAYING && currentSeat == seat.seat && robTile == null && seat.handCount % 3 == 2

@Composable
private fun Player(room: RoomView, round: RoundView, view: SeatView) {
    val player = room.seats[view.seat] ?: return
    val active = if (round.phase == Phase.DING_QUE) !view.dingQueChosen
        else round.phase == Phase.PLAYING && view.seat == round.currentSeat
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            if (active) Halo()
            Avatar(player.player.avatar, 35.dp)
            if (view.seat == round.dealer) {
                Badge("庄", Color(0xffd08a1d), Modifier.align(Alignment.TopStart))
            }
            view.missingSuit?.let { suit ->
                key(round.roundNo) { Badge(suit.label, suit.tint, Modifier.align(Alignment.BottomEnd).pop()) }
            }
        }
        Column(Modifier.padding(start = 3.dp).clip(RoundedCornerShape(8.dp)).background(Dark.copy(.62f))
            .padding(horizontal = 7.dp, vertical = 2.dp)) {
            Label(player.player.nickname, 12, if (active) Gold else Paper, true, Modifier.widthIn(max = 66.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // 本局已发生的收付即时计入，与服务端局末入账后的累计一致。
                Label((player.total + round.payments.net()[view.seat]).signed(), 13, Color(0xffffc95c), true)
                val status = when {
                    !player.online -> "离线"
                    round.phase == Phase.DING_QUE -> if (view.dingQueChosen) "已定缺" else "定缺中"
                    else -> null
                }
                status?.let { Label(it, 11, if (player.online) Mint else Color(0xffff9a8a)) }
            }
        }
    }
}

/** 已胡玩家的印记与胡张。 */
@Composable
private fun WonMark(view: SeatView) {
    val win = view.won ?: return
    Row(Modifier.pop(), verticalAlignment = Alignment.CenterVertically) {
        BrushText("胡", 24, Color(0xfffff3b0), Color(0xffb3261a))
        TileFace(win.tile, 17.dp, Modifier.padding(start = 3.dp))
    }
}

/** 行动中玩家头像外的呼吸光环。循环动画独占图层，每帧只重录自身，否则会带着整张桌面一起重录。 */
@Composable
private fun Halo() {
    val pulse by rememberInfiniteTransition().animateFloat(
        0f, 1f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    )
    Canvas(Modifier.size(40.dp).graphicsLayer()) {
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(Gold, Color(0x00ffb020)), radius = r * (1.15f + .25f * pulse)), r * (1.15f + .25f * pulse))
        drawCircle(Color(0xffffc24d), r * .94f, style = Stroke(2.dp.toPx()), alpha = .6f + .4f * pulse)
    }
}

@Composable
private fun Badge(text: String, fill: Color, modifier: Modifier) {
    Box(modifier.size(17.dp).background(fill, CircleShape).border(1.dp, Paper, CircleShape), contentAlignment = Alignment.Center) {
        Label(text, 10, Paper, true)
    }
}

@Composable
private fun Opponent(room: RoomView, round: RoundView, seat: SeatView, launches: Launches) {
    val side = position(round.mySeat, seat.seat)
    val onLeft = side == Position.LEFT
    Row(Modifier.width(OPPONENT_WIDTH).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
        val info = @Composable {
            Column(Modifier.weight(1f), horizontalAlignment = if (onLeft) Alignment.Start else Alignment.End,
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Player(room, round, seat)
                WonMark(seat)
                Spacer(Modifier.height(2.dp))
                // “补杠”标签放在牌组靠桌心的一侧，不遮牌也不挡分数。
                val tag = if (onLeft) Alignment.TopEnd to DpOffset(36.dp, 4.dp) else Alignment.TopStart to DpOffset((-36).dp, 4.dp)
                seat.melds.forEach { Melds(round.roundNo, listOf(it), round.addingTile(seat), 17.dp, known = seat.melds, tag = tag) }
            }
        }
        val hand = @Composable {
            SideHand(round.visibleBacks(seat), round.holdsDrawn(seat), onLeft,
                Modifier.padding(horizontal = 7.dp).launches(launches, side))
        }
        if (onLeft) { info(); hand() } else { hand(); info() }
    }
}

/** 对家立着的暗牌，只见牌背与顶面。 */
@Composable
private fun TopHand(count: Int, drawn: Boolean, modifier: Modifier) {
    Canvas(modifier.size((count * 11 + 5).dp, 20.dp).semantics { contentDescription = "$count 张暗牌" }) {
        val w = 10.5.dp.toPx()
        repeat(count) { i ->
            val x = i * 11.dp.toPx() + if (drawn && i == count - 1) 4.dp.toPx() else 0f
            standing(Offset(x, 0f), Size(w, size.height), Offset(0f, 0f), Size(w, size.height * .26f))
        }
    }
}

/** 左右两家立着的暗牌，从侧面看由远及近依次遮挡。 */
@Composable
private fun SideHand(count: Int, drawn: Boolean, onLeft: Boolean, modifier: Modifier) {
    Canvas(modifier.size(13.dp, (count * 11 + 10).dp).semantics { contentDescription = "$count 张暗牌" }) {
        val h = 16.dp.toPx()
        val strip = size.width * .34f
        repeat(count) { i ->
            val y = i * 11.dp.toPx() + if (drawn && i == count - 1) 4.dp.toPx() else 0f
            standing(Offset(0f, y), Size(size.width, h), Offset(if (onLeft) size.width - strip else 0f, 0f), Size(strip, h))
        }
    }
}

private fun DrawScope.standing(at: Offset, size: Size, ivory: Offset, ivorySize: Size) {
    val radius = CornerRadius(1.8.dp.toPx())
    drawRoundRect(Color(0x55000000), at + Offset(0f, 1.2.dp.toPx()), size, radius)
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xff45c587), Color(0xff15804b)), at.y, at.y + size.height), at, size, radius)
    drawRoundRect(Color(0xfff4efdd), at + ivory, ivorySize, radius)
    drawRoundRect(Color(0x66083c25), at, size, radius, Stroke(.7.dp.toPx()))
}

@Composable
private fun Melds(
    roundNo: Int,
    melds: List<Meld>,
    addingTile: Tile?,
    maxTileWidth: Dp,
    modifier: Modifier = Modifier,
    known: List<Meld> = melds,
    tag: Pair<Alignment, DpOffset> = Alignment.TopEnd to DpOffset(0.dp, (-15).dp),
) {
    // 进入牌桌时已有的牌组直接显示，之后新增或升级的牌组弹入。
    val initial = remember(roundNo) { known.toSet() }
    if (melds.isEmpty()) return
    BoxWithConstraints(modifier) {
        val faces = melds.map { it.faces(addingTile) }
        val count = faces.sumOf { it.size }
        // 先量完可点击的手牌，再按剩余像素均分牌组，防止多杠时挤掉最后一张手牌。
        val width = with(LocalDensity.current) {
            val gaps = (melds.size - 1) * 7.dp.roundToPx()
            minOf(maxTileWidth, ((constraints.maxWidth - gaps) / count).coerceAtLeast(1).toDp())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            melds.forEachIndexed { index, meld ->
                val adding = meld.tile == addingTile
                key(meld) {
                    Box(Modifier.pop(meld !in initial)) {
                        Row {
                            faces[index].forEachIndexed { i, tile -> TileFace(tile, width, highlighted = adding && i == 3) }
                        }
                        if (adding) {
                            Label("补杠", 11, Dark, true, Modifier.align(tag.first).offset(tag.second.x, tag.second.y)
                                .background(Gold, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp))
                        }
                    }
                }
            }
        }
    }
}

/** 牌河从各家自己视角的左上角起排，逐行向本家延伸，左右两家的牌面朝向各自座位。 */
@Composable
private fun River(round: RoundView, seat: SeatView, launches: Launches, modifier: Modifier) {
    val side = position(round.mySeat, seat.seat)
    val sideways = side == Position.LEFT || side == Position.RIGHT
    BoxWithConstraints(modifier) {
        val count = seat.discards.size
        // 进入牌桌时已有的弃牌不播放飞入。被碰杠胡走后再打出的牌重新计入。
        val settled = remember(round.roundNo) { intArrayOf(count) }
        settled[0] = minOf(settled[0], count)
        val length = if (sideways) maxHeight.value else maxWidth.value
        val depth = if (sideways) maxWidth.value else maxHeight.value
        // 侧放的牌厚度仍在屏幕下方，行进方向与纵深方向的尺寸要互换。
        fun along(width: Float) = (if (sideways) width * 1.14f else width) + RIVER_GAP
        fun across(width: Float) = width * (if (sideways) 1.24f else TILE_RATIO) + RIVER_GAP
        fun fits(width: Float) = ceil(count / (length / along(width)).toInt().toFloat()) * across(width) <= depth
        var width = RIVER_TILE
        while (width > 10f && !fits(width)) width -= .5f
        val per = (length / along(width)).toInt()
        val margin = (length - per * along(width)) / 2
        seat.discards.forEachIndexed { i, tile ->
            key(i, tile) {
                val slot = margin + i % per * along(width)
                val line = i / per * across(width)
                val x = when (side) {
                    Position.LEFT -> maxWidth.value - line - across(width)
                    Position.RIGHT -> line
                    Position.TOP -> maxWidth.value - slot - along(width)
                    Position.BOTTOM -> slot
                }
                val y = when (side) {
                    Position.BOTTOM -> line
                    Position.TOP -> maxHeight.value - line - across(width)
                    Position.LEFT -> slot
                    Position.RIGHT -> maxHeight.value - slot - along(width)
                }
                val last = round.robTile == null && round.lastDiscardSeat == seat.seat && i == count - 1
                Box(Modifier.offset(x.dp, y.dp).flight(launches[side].takeIf { i >= settled[0] })) {
                    TileFace(tile, width.dp, highlighted = last, turn = when (side) {
                        Position.LEFT -> 90
                        Position.RIGHT -> -90
                        else -> 0
                    })
                    if (last) Pointer(Modifier.align(Alignment.TopCenter))
                }
            }
        }
    }
}

/** 悬在最新弃牌上方、上下浮动的指针。 */
@Composable
private fun Pointer(modifier: Modifier) {
    val bob by rememberInfiniteTransition().animateFloat(
        0f, 1f, infiniteRepeatable(tween(480, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    )
    Canvas(modifier.size(13.dp, 16.dp)) {
        val lift = -size.height * (.72f + .3f * bob)
        val w = size.width
        val drop = Path().apply {
            moveTo(w / 2, size.height + lift)
            cubicTo(w * .42f, size.height * .72f + lift, 0f, size.height * .6f + lift, 0f, w / 2 + lift)
            cubicTo(0f, lift - w * .16f, w, lift - w * .16f, w, w / 2 + lift)
            cubicTo(w, size.height * .6f + lift, w * .58f, size.height * .72f + lift, w / 2, size.height + lift)
            close()
        }
        drawPath(drop, Brush.verticalGradient(listOf(Color(0xffffe07a), Color(0xffff7a1a)), lift, size.height + lift))
        drawPath(drop, Color(0xff8a3200), style = Stroke(1.dp.toPx()))
        drawCircle(Color.White.copy(.85f), w * .14f, Offset(w * .36f, w * .36f + lift))
    }
}

@Composable
private fun DingQue(round: RoundView, enabled: Boolean, modifier: Modifier, act: (Action) -> Unit) {
    val suits = round.legal.filterIsInstance<Action.DingQue>()
    val recommended = recommendedMissingSuit(round.myHand)
    Row(modifier.pop(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        BrushText("定缺", 30, Color(0xfffff3b0), Color(0xff5a3512))
        suits.forEach { option ->
            val count = round.myHand.count { it.suit == option.suit }
            val best = option.suit == recommended
            RoundButton(option.suit.label, option.suit.tint, 58.dp, 32, enabled, "定缺${option.suit.label}",
                attention = best, note = if (best) "推荐 $count 张" else "$count 张") { act(option) }
        }
    }
}

@Composable
private fun Actions(round: RoundView, enabled: Boolean, modifier: Modifier, act: (Action) -> Unit) {
    val order = listOf(Action.Peng::class, Action.Gang::class, Action.Hu::class, Action.Pass::class)
    val options = round.legal.filter { it::class in order }.sortedBy { order.indexOf(it::class) }
    if (options.isEmpty()) return
    key(round.decisionId) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            options.forEachIndexed { i, action ->
                Box(Modifier.pop(wait = i * 45)) {
                    val click = { act(action) }
                    when (action) {
                        Action.Peng -> RoundButton("碰", Color(0xff17915a), 60.dp, 36, enabled, "碰", click = click)
                        is Action.Gang -> RoundButton("杠", Color(0xff2468b4), 60.dp, 36, enabled, "杠 ${action.tile.label}",
                            tile = action.tile, click = click)
                        Action.Hu -> RoundButton("胡", Color(0xffcf3321), 70.dp, 44, enabled, if (round.robTile != null) "抢杠胡" else "胡",
                            attention = true, note = if (round.robTile != null) "抢杠" else null, click = click)
                        Action.Pass -> RoundButton("过", Color(0xff5c6f6c), 52.dp, 29, enabled, "过", click = click)
                        else -> Unit
                    }
                }
            }
        }
    }
}

/** 圆形大字按钮。attention 为呼吸光晕，用于胡牌和推荐的定缺花色。 */
@Composable
private fun RoundButton(
    text: String,
    tint: Color,
    size: Dp,
    glyph: Int,
    enabled: Boolean,
    description: String,
    attention: Boolean = false,
    note: String? = null,
    tile: Tile? = null,
    click: () -> Unit,
) {
    Box(contentAlignment = Alignment.Center) {
        if (attention) Glow(tint, size)
        Box(Modifier.size(size).clip(CircleShape).clickable(enabled = enabled, onClick = click)
            .semantics { contentDescription = description }
            .drawBehind {
                val r = this.size.minDimension / 2
                drawCircle(lerp(tint, Color.Black, .45f), r)
                drawCircle(Brush.verticalGradient(listOf(lerp(tint, Color.White, .42f), tint, lerp(tint, Color.Black, .25f))), r * .95f,
                    center - Offset(0f, r * .04f))
                scale(1f, .55f, Offset(center.x, 0f)) {
                    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(.5f), Color.Transparent), 0f, r * 1.7f), r * .78f, Offset(center.x, r))
                }
                drawCircle(Color(0xffffe9b8), r * .93f, style = Stroke(r * .06f))
                if (!enabled) drawCircle(Color(0x66203030), r)
            }, contentAlignment = Alignment.Center) {
            BrushText(text, glyph, Color(0xfffffbe6), lerp(tint, Color.Black, .55f))
        }
        tile?.let { TileFace(it, 19.dp, Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp)) }
        note?.let {
            Label(it, 11, Paper, true, Modifier.align(Alignment.BottomCenter).offset(y = 5.dp)
                .background(lerp(tint, Color.Black, .55f), CircleShape).padding(horizontal = 7.dp))
        }
    }
}

/** 与 [Halo] 同样独占图层。 */
@Composable
private fun Glow(tint: Color, size: Dp) {
    val pulse by rememberInfiniteTransition().animateFloat(
        0f, 1f, infiniteRepeatable(tween(560, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    )
    Canvas(Modifier.size(size).graphicsLayer()) {
        val r = this.size.minDimension / 2 * (1.28f + .22f * pulse)
        val glow = lerp(tint, Color(0xffffe27a), .6f)
        drawCircle(Brush.radialGradient(listOf(glow, glow.copy(.55f), Color.Transparent), radius = r), r, alpha = .6f + .4f * pulse)
    }
}

@Composable
private fun Hand(round: RoundView, self: SeatView, enabled: Boolean, launches: Launches, act: (Action) -> Unit) {
    var selected by remember(round.roundNo, round.decisionId, round.myHand) { mutableIntStateOf(-1) }
    val line = with(LocalDensity.current) { DISCARD_LINE.toPx() }
    // 手牌或决策变化后重建，未完成的拖动随之作废。
    val drag = remember(round.roundNo, round.decisionId, round.myHand, line) { HandDrag(line) }
    drag.Settle(enabled)
    val groups = round.handGroups()
    val tiles = groups.flatten()
    val gaps = groups.runningFold(0) { start, group -> start + group.size }.drop(1)
    val missing = tiles.any { it.suit == self.missingSuit }
    val drawnTile = round.myDrawn.takeIf { it != round.addingTile(self) }
    val drawn = drawnTile != null
    val drawnIndex = drawnTile?.let { new ->
        tiles.indexOfLast { (it.suit == self.missingSuit) == (new.suit == self.missingSuit) }
    }
    // 开局从左到右依次落牌，中途回到牌桌时直接显示。
    val dealing = remember(round.roundNo) { Animatable(if (round.phase == Phase.DING_QUE) 0f else 1f) }
    LaunchedEffect(round.roundNo) { dealing.animateTo(1f, tween(800, easing = LinearEasing)) }
    val arrival = remember(round.roundNo, round.wallRemaining) { Animatable(if (drawn) 0f else 1f) }
    LaunchedEffect(arrival) { arrival.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
    Row(Modifier.height(HAND_HEIGHT), verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterHorizontally)) {
        if (self.melds.isNotEmpty()) {
            Melds(round.roundNo, self.melds, round.addingTile(self), 42.dp, Modifier.weight(1f, fill = false).padding(bottom = 4.dp))
            Spacer(Modifier.width(10.dp))
        }
        tiles.forEachIndexed { index, tile ->
            val fresh = index == drawnIndex
            if (index in gaps) Spacer(Modifier.width(12.dp))
            val discard = Action.Discard(tile)
            val dim = missing && tile.suit != self.missingSuit
            val canDiscard = enabled && !dim && discard in round.legal
            val dragged = drag.index == index
            val raised by animateDpAsState(if (selected == index && !dragged) 12.dp else 0.dp, spring(.55f, Spring.StiffnessMedium))
            val place = remember { arrayOf(Offset.Zero) }
            val throwOut = {
                selected = -1
                launches[Position.BOTTOM] = place[0] + if (dragged) drag.offset else Offset.Zero
                act(discard)
            }
            Box(Modifier.zIndex(if (dragged) 1f else 0f).height(HAND_HEIGHT).launchPoint(place).drop {
                if (fresh && dealing.value == 1f) arrival.value
                else (dealing.value * (tiles.size + 5) - index).div(5).coerceIn(0f, 1f)
            }.dragOut(drag, index, canDiscard, throwOut).clickable(enabled = canDiscard) {
                if (selected == index) throwOut() else selected = index
            }.padding(bottom = 4.dp), contentAlignment = Alignment.BottomCenter) {
                TileFace(tile, 48.dp, Modifier.offset(y = -raised).graphicsLayer {
                    if (dragged) {
                        translationX = drag.offset.x
                        translationY = drag.offset.y
                    }
                }, dim, if (dragged) drag.armed else selected == index)
            }
        }
    }
}
