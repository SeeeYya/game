package mj.android.ui.table

import androidx.compose.ui.geometry.Offset
import kotlin.math.ceil
import mj.android.ui.Position
import mj.android.ui.addingTile
import mj.android.ui.downCount
import mj.android.ui.holdsDrawn
import mj.android.ui.position
import mj.android.ui.visibleBacks
import mj.rules.api.*

internal enum class Zone { RIVER, MELD, HAND }

/** HAND 中刚摸的牌与胡张各占一个 slot，其余为 0。 */
internal const val DRAWN_SLOT = 1
internal const val WON_SLOT = 2

/** 牌在桌上的身份，跨快照不变，动画据此认出新出现的牌。MELD 的 index 为牌组序号、slot 为组内位置。 */
internal data class Key(val zone: Zone, val seat: Int, val index: Int, val slot: Int = 0)

internal data class Piece(
    val key: Key,
    /** 牌面朝向桌外或扣放、看不到牌面时为 null。 */
    val tile: Tile?,
    val pose: Pose,
    val highlighted: Boolean = false,
    /** 供牌人方向，画在牌面上的箭头。 */
    val arrow: Position? = null,
)

/** 各家自己视角下的坐标：a 向其右手边，b 朝向其本人。 */
internal data class Seating(val yaw: Float) {
    private val c = cosDeg(yaw)
    private val s = sinDeg(yaw)
    fun x(a: Float, b: Float) = a * c + b * s
    fun y(a: Float, b: Float) = a * s - b * c
}

internal val Position.seating: Seating
    get() = Seating(when (this) {
        Position.BOTTOM -> 0f
        Position.RIGHT -> 90f
        Position.TOP -> 180f
        Position.LEFT -> -90f
    })

private const val GAP = .7f
private const val RIVER_TILE = 22.5f

/** 牌河的起点、纵深和每行可用长度。上下两家在方位盘两侧，左右两家在其外侧。 */
private class RiverBounds(val start: Float, val depth: Float, val length: Float)

private val CenterRiver = RiverBounds(46f, 99f, 164f)
private val SideRiver = RiverBounds(88f, 122f, 188f)

/** 左右两家立牌与亮牌所在的两条道，以及亮牌道的半长。 */
private const val SIDE_HAND = 286f
private const val SIDE_MELD = 236f
private const val SIDE_END = 130f
/** 下家亮牌的近端先让开右下角的操作按钮，牌组缩到 SIDE_MELD_MIN 仍放不下时才占用按钮后面。 */
private const val RIGHT_MELD_NEAR = 62f
private const val RIGHT_MELD_FAR = 152f
private const val SIDE_MELD_MIN = 22f
private const val TOP_LANE = 173f
/** 对家整排相对桌心的偏移，负值在屏幕上偏右，给左侧的玩家卡让位。 */
private const val TOP_CENTER = -50f
private const val HAND_TILE = 17.5f
private const val DRAWN_GAP = 7f
/** 胡牌后扣倒的手牌宽度，以及翻开的胡张与它们的间距。 */
private const val TOP_DOWN_TILE = 19.5f
private const val TOP_WON_TILE = 24f
private const val SIDE_WON_TILE = 25f
private const val WON_GAP = 9f
private const val SIDE_WON_GAP = 11f
/** 对家胡牌后整排左移，碰杠不碰右上角的菜单。 */
private const val TOP_WON_SHIFT = 4f
private const val SIDE_MELD_TILE = 27f
private const val TOP_MELD_TILE = 21f
private const val MELD_GAP = 6f

/** 本家牌组排在手牌左侧，尺寸按屏幕 dp 给出，再反投影到桌面。 */
internal const val OWN_MELD_TILE = 42f
internal const val OWN_MELD_GAP = 9f
internal const val OWN_MELD_START = 14f
private const val OWN_MELD_BOTTOM = 35f

internal fun ownMeldsWidth(count: Int) = count * (OWN_MELD_TILE * 3 + OWN_MELD_GAP)

internal fun river(count: Int, side: Position): List<Pose> {
    val bounds = if (side == Position.LEFT || side == Position.RIGHT) SideRiver else CenterRiver
    fun perRow(width: Float) = (bounds.length / (width + GAP)).toInt()
    var width = RIVER_TILE
    while (width > 11f && ceil(count / perRow(width).toFloat()) * (width * TILE_H + GAP) > bounds.depth) width -= .5f
    val per = perRow(width)
    val seating = side.seating
    return List(count) { i ->
        val a = (i % per - (per - 1) / 2f) * (width + GAP)
        val b = bounds.start + (i / per + .5f) * (width * TILE_H + GAP)
        Pose.lying(seating.x(a, b), seating.y(a, b), seating.yaw, width)
    }
}

/** 左右两家亮牌的起点（持牌人左手端）和牌宽。 */
private fun sideMelds(side: Position, count: Int): Pair<Float, Float> {
    fun fit(room: Float) = minOf(SIDE_MELD_TILE, (room - (count - 1) * MELD_GAP) / (3 * count.coerceAtLeast(1)))
    if (side == Position.LEFT) return -SIDE_END to fit(2 * SIDE_END)
    val clear = fit(RIGHT_MELD_NEAR + RIGHT_MELD_FAR)
    return if (clear >= SIDE_MELD_MIN) -RIGHT_MELD_NEAR to clear else -SIDE_END to fit(SIDE_END + RIGHT_MELD_FAR)
}

/** 一组碰杠，从持牌人左手端排起：三张并排，第四张叠在中间。暗杠两侧扣放，只亮上面一张。 */
private fun RoundView.meldPieces(seat: SeatView, camera: Camera): List<Piece> {
    val side = position(mySeat, seat.seat)
    val seating = side.seating
    val adding = addingTile(seat)
    val sideways = side == Position.LEFT || side == Position.RIGHT
    val count = seat.melds.size
    // 对家的牌组与手牌相连，整体居中。
    val (start, width) = if (sideways) sideMelds(side, count)
        else topCenter(seat) - (topHandWidth(seat) + topMeldsWidth(count)) / 2 to TOP_MELD_TILE
    return seat.melds.flatMapIndexed { index, meld ->
        val quad = meld.kind != MeldKind.PENG || meld.tile == adding
        val hidden = meld.kind == MeldKind.AN_GANG
        List(if (quad) 4 else 3) { slot ->
            // 中间一张和叠在上面的第四张同列。
            val column = if (slot == 3) 1 else slot
            val level = if (slot == 3) 1 else 0
            val pose = if (side == Position.BOTTOM) ownMeld(camera, index, column, level, !hidden || slot == 3) else {
                val a = start + index * (3 * width + MELD_GAP) + (column + .5f) * width
                val b = if (sideways) SIDE_MELD else TOP_LANE
                Pose.lying(seating.x(a, b), seating.y(a, b), seating.yaw, width, level, !hidden || slot == 3)
            }
            Piece(
                Key(Zone.MELD, seat.seat, index, slot),
                meld.tile.takeIf { !hidden || slot == 3 }, pose,
                highlighted = slot == 3 && meld.tile == adding,
                arrow = meld.fromSeat?.takeIf { slot == (if (quad) 3 else 1) && meld.tile != adding }?.let { position(mySeat, it) },
            )
        }
    }
}

private fun ownMeld(camera: Camera, index: Int, column: Int, level: Int, faceUp: Boolean): Pose {
    val unit = camera.scale
    val x = OWN_MELD_START + index * (OWN_MELD_TILE * 3 + OWN_MELD_GAP) + (column + .5f) * OWN_MELD_TILE
    // 画布高度由相机反推：原点以下的部分随屏幕增高。
    val bottom = camera.viewHeight / unit - OWN_MELD_BOTTOM
    val base = camera.ground(Offset(x * unit, bottom * unit))
    val width = OWN_MELD_TILE / camera.zoom(base.y, 0f)
    return Pose.lying(base.x, base.y, 0f, width, level, faceUp)
}

private fun topHandWidth(seat: SeatView) =
    if (seat.won == null) seat.handCount * (HAND_TILE + GAP)
    else seat.downCount * (TOP_DOWN_TILE + GAP) + WON_GAP + TOP_WON_TILE
private fun topCenter(seat: SeatView) = if (seat.won == null) TOP_CENTER else TOP_CENTER + TOP_WON_SHIFT
private fun topMeldsWidth(count: Int) = count * (3 * TOP_MELD_TILE + MELD_GAP)

/** 三家对手的立牌，局末亮出手牌时翻开平放。 */
private fun RoundView.handPieces(seat: SeatView): List<Piece> {
    val side = position(mySeat, seat.seat)
    if (side == Position.BOTTOM) return emptyList()
    seat.won?.let { return wonPieces(seat, it) }
    val seating = side.seating
    val open = result?.hands?.getOrNull(seat.seat)?.tiles
    val count = open?.size ?: visibleBacks(seat)
    val drawn = open == null && holdsDrawn(seat)
    val pitch = HAND_TILE + GAP
    val b = if (side == Position.TOP) TOP_LANE else SIDE_HAND
    val center = if (side == Position.TOP) topCenter(seat) + topMeldsWidth(seat.melds.size) / 2 else 0f
    return List(count) { i ->
        val last = drawn && i == count - 1
        val a = center + (i - (count - 1) / 2f) * pitch + if (last) DRAWN_GAP else 0f
        val x = seating.x(a, b)
        val y = seating.y(a, b)
        Piece(
            Key(Zone.HAND, seat.seat, i, if (last) DRAWN_SLOT else 0), open?.get(i),
            if (open != null) Pose.lying(x, y, seating.yaw, HAND_TILE)
            else Pose.standing(x, y, seating.yaw, HAND_TILE),
        )
    }
}

/** 胡牌者的手牌扣在桌上，胡张翻开隔在一端：对家在远离碰杠的一侧，左右两家在远处。箭头指向点炮的人，自摸没有箭头。 */
private fun RoundView.wonPieces(seat: SeatView, win: WinRecord): List<Piece> {
    val side = position(mySeat, seat.seat)
    val seating = side.seating
    val top = side == Position.TOP
    val open = result?.hands?.getOrNull(seat.seat)?.tiles
    val count = open?.size ?: seat.downCount
    val width = if (top) TOP_DOWN_TILE else HAND_TILE
    val wonWidth = if (top) TOP_WON_TILE else SIDE_WON_TILE
    val pitch = width + GAP
    val b = if (top) TOP_LANE else SIDE_HAND
    // 从扣放的一端排向胡张。左右两家的近端与立牌时对齐，只向远处伸长。
    val start = if (top) topCenter(seat) + (topMeldsWidth(seat.melds.size) - topHandWidth(seat)) / 2
        else -count * (HAND_TILE + GAP) / 2
    val towards = if (side == Position.LEFT) -1 else 1
    return List(count + 1) { i ->
        val won = i == count
        // 扣放的牌与立牌时一样从持牌人左手排到右手，上家的胡张在左手边，要倒着数。
        val order = if (won || towards > 0) i else count - 1 - i
        val a = towards * (start + order * pitch + if (won) (if (top) WON_GAP else SIDE_WON_GAP) + wonWidth / 2 else pitch / 2)
        Piece(
            Key(Zone.HAND, seat.seat, i, if (won) WON_SLOT else 0), if (won) win.tile else open?.get(i),
            Pose.lying(seating.x(a, b), seating.y(a, b), seating.yaw, if (won) wonWidth else width, faceUp = won || open != null),
            arrow = win.fromSeat?.takeIf { won }?.let { position(mySeat, it) },
        )
    }
}

/** 整张桌面的摆放，只由牌局快照决定。 */
internal fun RoundView.pieces(camera: Camera): List<Piece> = seats.flatMap { seat ->
    val side = position(mySeat, seat.seat)
    val poses = river(seat.discards.size, side)
    val last = robTile == null && lastDiscardSeat == seat.seat
    seat.discards.mapIndexed { i, tile ->
        Piece(Key(Zone.RIVER, seat.seat, i), tile, poses[i], highlighted = last && i == seat.discards.lastIndex)
    } + meldPieces(seat, camera) + handPieces(seat)
}

/** 对手手牌所在的位置，出牌、碰杠和胡牌标记都从这里出发。 */
internal fun handSpot(side: Position): Pose {
    val seating = side.seating
    val a = if (side == Position.TOP) TOP_CENTER else 0f
    val b = when (side) {
        Position.TOP -> TOP_LANE
        Position.BOTTOM -> 210f
        else -> SIDE_HAND
    }
    return Pose.standing(seating.x(a, b), seating.y(a, b), seating.yaw, HAND_TILE)
}
