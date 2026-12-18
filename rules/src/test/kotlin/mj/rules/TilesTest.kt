package mj.rules

import mj.rules.api.Tile
import mj.rules.api.Tiles
import kotlin.test.Test
import kotlin.test.assertEquals

class TilesTest {
    @Test
    fun parseRoundTrips() {
        val tiles = Tiles.parse("123w 456s 789p 123z")
        assertEquals(listOf(0, 1, 2, 12, 13, 14, 24, 25, 26, 27, 28, 29), tiles.map { it.id })
        assertEquals(tiles, Tiles.parse(tiles.joinToString("") { it.code }))
        assertEquals("红中", Tile.ZHONG.label)
        assertEquals("九筒", Tiles.parse("9p").single().label)
    }
}
