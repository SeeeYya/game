package mj.android.ui.tiles

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import mj.rules.api.Tile

/** 牌身底图的高宽比，含露出的顶面。 */
const val TILE_RATIO = 1.5f

/** 牌面在底图中的范围，以底图宽高为 1。由 tools/art/props.py 的机位算出。 */
private const val FACE_LEFT = .012f
private const val FACE_TOP = .133f
private const val FACE_BOTTOM = .98f

private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

/** 一张正对玩家的立牌，略俯视，能看到顶面。tile 为 null 时画牌背。 */
@Composable
fun TileFace(
    tile: Tile?,
    width: Dp,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    highlighted: Boolean = false,
) {
    val art = rememberTileArt()
    Canvas(modifier.size(width, width * TILE_RATIO).semantics { contentDescription = tile?.label ?: "牌背" }) {
        val body = RectF(0f, 0f, size.width, size.height)
        val face = RectF(size.width * FACE_LEFT, size.height * FACE_TOP, size.width * (1 - FACE_LEFT), size.height * FACE_BOTTOM)
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawBitmap(if (tile == null) art.back else art.front, null, body, smooth)
            if (tile != null) {
                val src = Rect()
                val image = art.face(tile, face.width(), src)
                canvas.nativeCanvas.drawBitmap(image, src, face, smooth)
            }
        }
        val corner = CornerRadius(size.width * .1f)
        if (dimmed) drawRoundRect(Color(0x8a0b1f1c), Offset(0f, size.height * .02f), Size(size.width, size.height * .96f), corner)
        if (highlighted) {
            val inset = size.width * .035f
            drawRoundRect(Color(0xffffb02e), Offset(face.left + inset, face.top + inset),
                Size(face.width() - 2 * inset, face.height() - 2 * inset), corner, Stroke(size.width * .06f))
        }
    }
}
