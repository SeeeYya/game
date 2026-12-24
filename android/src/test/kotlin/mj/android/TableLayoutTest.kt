package mj.android

import mj.android.ui.Position
import mj.android.ui.position
import mj.android.ui.table.*
import mj.rules.api.MeldKind
import mj.rules.api.Tiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TableLayoutTest {
    private val camera = Camera.of(840f, 400f, 1f)

    @Test fun `屏幕坐标与桌面坐标互逆`() {
        for (z in listOf(0f, 40f)) {
            val back = camera.ground(camera.project(-120f, 85f, z), z)
            assertEquals(-120f, back.x, .01f)
            assertEquals(85f, back.y, .01f)
        }
    }

    @Test fun `每张牌都有唯一身份且落在屏幕内`() {
        for (round in listOf(Fixtures.dingQue, Fixtures.actions, Fixtures.melds, Fixtures.crowded, Fixtures.robbing) + Fixtures.won.values) {
            val pieces = round.pieces(camera)
            assertEquals(pieces.size, pieces.map { it.key }.toSet().size)
            for (piece in pieces) {
                val at = camera.project(piece.pose.x, piece.pose.y, piece.pose.z)
                assertTrue("$piece 在 $at", at.x in 0f..840f && at.y in 0f..400f)
            }
        }
    }

    @Test fun `牌河牌组与立牌互不重叠`() {
        for (round in listOf(Fixtures.crowded) + Fixtures.won.values) {
            val flat = round.pieces(camera).filter { it.key.slot != 3 && it.pose.tilt % 180 == 0f }
            for ((i, a) in flat.withIndex()) for (b in flat.drop(i + 1)) {
                fun half(p: Pose, across: Boolean) = p.width * (if (across == (p.yaw % 180 == 0f)) 1f else TILE_H) / 2
                val gapX = Math.abs(a.pose.x - b.pose.x) - half(a.pose, true) - half(b.pose, true)
                val gapY = Math.abs(a.pose.y - b.pose.y) - half(a.pose, false) - half(b.pose, false)
                assertTrue("${a.key} 与 ${b.key} 重叠", gapX > -.1f || gapY > -.1f)
            }
        }
    }

    @Test fun `上下家的碰杠不小于自己的弃牌`() {
        val round = Fixtures.actions
        val pieces = round.pieces(camera)
        for (seat in round.seats.filter { position(round.mySeat, it.seat) in listOf(Position.LEFT, Position.RIGHT) }) {
            val mine = pieces.filter { it.key.seat == seat.seat }
            assertTrue(mine.first { it.key.zone == Zone.MELD }.pose.width >= mine.first { it.key.zone == Zone.RIVER }.pose.width)
        }
    }

    /** 牌在持牌人自己视角下的横坐标，越大越靠其右手。 */
    private fun Piece.along(side: Position) = side.seating.let { pose.x * cosDeg(it.yaw) + pose.y * sinDeg(it.yaw) }

    @Test fun `四家的碰杠都从各自左手边排起`() {
        for (count in 1..4) for (side in Position.entries) {
            val melds = Fixtures.melds.seats[0].melds.take(count)
            val round = Fixtures.melds.copy(seats = Fixtures.melds.seats.map { it.copy(handCount = 13 - 3 * count, melds = melds) })
            val seat = round.seats.first { position(round.mySeat, it.seat) == side }.seat
            val mine = round.pieces(camera).filter { it.key.seat == seat }
            val starts = (0 until count).map { i -> mine.first { it.key == Key(Zone.MELD, seat, i) }.along(side) }
            assertEquals("$side $count 组", starts.sorted(), starts)
            if (side == Position.TOP) {
                val hand = mine.filter { it.key.zone == Zone.HAND }.minOf { it.along(side) }
                assertTrue(hand > mine.filter { it.key.zone == Zone.MELD }.maxOf { it.along(side) })
            }
        }
    }

    @Test fun `下家三组以内的碰杠不落到操作按钮后面`() {
        for (count in 1..3) {
            val melds = Fixtures.melds.seats[0].melds.take(count)
            val round = Fixtures.actions.copy(seats = Fixtures.actions.seats.map { if (it.seat == 1) it.copy(handCount = 13 - 3 * count, melds = melds) else it })
            for (piece in round.pieces(camera).filter { it.key.seat == 1 && it.key.zone == Zone.MELD }) {
                val low = camera.screenY(piece.pose.y - piece.pose.width / 2, 0f)
                // 最高的胡按钮高 74dp，底边距屏幕 94dp。
                assertTrue("$count 组时 ${piece.key} 低至 $low", low < 400 - 94 - 74)
            }
        }
    }

    @Test fun `胡牌后手牌扣下只翻开胡张`() {
        for ((name, round) in Fixtures.won) for (seat in round.seats) {
            val win = seat.won ?: continue
            val side = position(round.mySeat, seat.seat)
            if (side == Position.BOTTOM) continue
            val hand = round.pieces(camera).filter { it.key.seat == seat.seat && it.key.zone == Zone.HAND }
            val (won, down) = hand.partition { it.key.slot == WON_SLOT }
            assertEquals(name, 13 - 3 * seat.melds.size, down.size)
            assertTrue(name, down.all { it.tile == null && it.pose.tilt == 180f && it.arrow == null })
            val order = down.sortedBy { it.key.index }.map { it.along(side) }
            assertEquals(name, order.sorted(), order)
            assertEquals(name, win.tile, won.single().tile)
            assertEquals(name, 0f, won.single().pose.tilt)
            assertEquals(name, win.fromSeat?.let { position(round.mySeat, it) }, won.single().arrow)
        }
    }

    @Test fun `胡张与箭头不碰顶部文字`() {
        for ((name, round) in Fixtures.won) for (piece in round.pieces(camera).filter { it.key.slot == WON_SLOT && it.key.zone == Zone.HAND }) {
            val side = position(round.mySeat, piece.key.seat)
            if (side == Position.TOP) continue
            // 箭头朝远处时尖端越出牌边。
            val reach = piece.pose.width * (.5f + if (piece.arrow == Position.TOP) WON_ARROW_OUT + .34f else 0f)
            val top = camera.screenY(piece.pose.y + reach, piece.pose.width * TILE_D)
            assertTrue("$name $side 高至 $top", top > 31f)
        }
    }

    @Test fun `暗杠只亮出上面一张`() {
        val seat = Fixtures.actions.seats.first { s -> s.melds.any { it.kind == MeldKind.AN_GANG } }.seat
        val meld = Fixtures.actions.pieces(camera).filter { it.key.seat == seat && it.key.zone == Zone.MELD }
        assertEquals(listOf(null, null, null, Tiles.parse("3p").single()), meld.map { it.tile })
    }
}
