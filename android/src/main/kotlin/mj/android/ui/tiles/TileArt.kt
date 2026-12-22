package mj.android.ui.tiles

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import mj.android.R
import mj.rules.api.Tile

/** 图集每行的牌数，牌按编号依次排列。由 tools/art/faces.py 生成。 */
private const val COLUMNS = 6
private const val CELL_W = 240
private const val CELL_H = 324

/**
 * 牌面图集与牌身底图。图集逐级减半缩小三档，按显示尺寸取最接近的一档，
 * 避免大图直接缩成二三十像素宽时出现锯齿和闪烁。
 */
internal class TileArt private constructor(context: Context) {
    private val levels: List<Bitmap>
    val front: Bitmap
    val back: Bitmap

    init {
        val options = BitmapFactory.Options().apply { inScaled = false }
        fun load(id: Int) = BitmapFactory.decodeResource(context.resources, id, options)
        levels = generateSequence(load(R.drawable.tile_faces)) {
            Bitmap.createScaledBitmap(it, it.width / 2, it.height / 2, true)
        }.take(3).toList()
        front = load(R.drawable.tile_front)
        back = load(R.drawable.tile_back)
    }

    /** 宽 width 像素时使用的图集，以及该牌在其中的区域（写入 src）。 */
    fun face(tile: Tile, width: Float, src: Rect): Bitmap {
        val level = when {
            width <= CELL_W / 4 * 1.1f -> 2
            width <= CELL_W / 2 * 1.1f -> 1
            else -> 0
        }
        val w = CELL_W shr level
        val h = CELL_H shr level
        val x = tile.id % COLUMNS * w
        val y = tile.id / COLUMNS * h
        src.set(x, y, x + w, y + h)
        return levels[level]
    }

    companion object {
        @Volatile private var shared: TileArt? = null

        fun get(context: Context): TileArt = shared ?: synchronized(this) {
            shared ?: TileArt(context.applicationContext).also { shared = it }
        }
    }
}

@Composable
internal fun rememberTileArt(): TileArt {
    val context = LocalContext.current
    return remember(context) { TileArt.get(context) }
}
