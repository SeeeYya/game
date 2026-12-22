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
        for (round in listOf(Fixtures.dingQue, Fixtures.actions, Fixtures.melds, Fixtures.crowded, Fixtures.robbing)) {
            val pieces = round.pieces(camera)
            assertEquals(pieces.size, pieces.map { it.key }.toSet().size)
            for (piece in pieces) {
                val at = camera.project(piece.pose.x, piece.pose.y, piece.pose.z)
                assertTrue("$piece 在 $at", at.x in 0f..840f && at.y in 0f..400f)
            }
        }
    }

    @Test fun `牌河牌组与立牌互不重叠`() {
        val flat = Fixtures.crowded.pieces(camera).filter { it.key.slot != 3 && it.pose.tilt % 180 == 0f }
        for ((i, a) in flat.withIndex()) for (b in flat.drop(i + 1)) {
            fun half(p: Pose, across: Boolean) = p.width * (if (across == (p.yaw % 180 == 0f)) 1f else TILE_H) / 2
            val gapX = Math.abs(a.pose.x - b.pose.x) - half(a.pose, true) - half(b.pose, true)
            val gapY = Math.abs(a.pose.y - b.pose.y) - half(a.pose, false) - half(b.pose, false)
            assertTrue("${a.key} 与 ${b.key} 重叠", gapX > -.1f || gapY > -.1f)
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

    @Test fun `暗杠只亮出上面一张`() {
        val seat = Fixtures.actions.seats.first { s -> s.melds.any { it.kind == MeldKind.AN_GANG } }.seat
        val meld = Fixtures.actions.pieces(camera).filter { it.key.seat == seat && it.key.zone == Zone.MELD }
        assertEquals(listOf(null, null, null, Tiles.parse("3p").single()), meld.map { it.tile })
    }
}
