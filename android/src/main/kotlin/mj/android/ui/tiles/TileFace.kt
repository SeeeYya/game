package mj.android.ui.tiles

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import mj.android.R
import mj.rules.api.Tile

private val Blue = Color(0xff1c4f9c)
private val Ivory = Color(0xfffffdf4)
private val Back = Color(0xff1f9a5f)

/** 牌面高宽比与牌身厚度，均以牌宽为 1。 */
private const val FACE = 1.24f
private const val DEPTH = .14f
const val TILE_RATIO = FACE + DEPTH

/** 牌面图画布为 19×26，四周自带留白，按此高度居中后图案刚好落在牌面内。 */
private const val ART = 1.34f
private const val ART_RATIO = 19f / 26

/** 以牌编号为下标。素材中的白板是空白牌，故不在此列，由代码画蓝框。 */
private val Faces = intArrayOf(
    R.drawable.tile_1w, R.drawable.tile_2w, R.drawable.tile_3w, R.drawable.tile_4w, R.drawable.tile_5w,
    R.drawable.tile_6w, R.drawable.tile_7w, R.drawable.tile_8w, R.drawable.tile_9w,
    R.drawable.tile_1s, R.drawable.tile_2s, R.drawable.tile_3s, R.drawable.tile_4s, R.drawable.tile_5s,
    R.drawable.tile_6s, R.drawable.tile_7s, R.drawable.tile_8s, R.drawable.tile_9s,
    R.drawable.tile_1p, R.drawable.tile_2p, R.drawable.tile_3p, R.drawable.tile_4p, R.drawable.tile_5p,
    R.drawable.tile_6p, R.drawable.tile_7p, R.drawable.tile_8p, R.drawable.tile_9p,
    R.drawable.tile_1z, R.drawable.tile_2z,
)

/** 一张平放的牌。turn 为牌面朝向（0、90、-90），牌身厚度始终朝屏幕下方。 */
@Composable
fun TileFace(
    tile: Tile?,
    width: Dp,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    highlighted: Boolean = false,
    turn: Int = 0,
) {
    val art = tile?.let { Faces.getOrNull(it.id) }?.let { painterResource(it) }
    val shape = if (turn == 0) Modifier.size(width, width * TILE_RATIO) else Modifier.size(width * FACE, width * (1 + DEPTH))
    Canvas(modifier.then(shape).semantics { contentDescription = tile?.label ?: "牌背" }) {
        val w = width.toPx()
        val front = Size(size.width, size.height - w * DEPTH)
        val radius = CornerRadius(w * .12f)
        drawRoundRect(Color(0xff0c5c38), cornerRadius = radius)
        drawRoundRect(Back, size = Size(size.width, size.height - w * .025f), cornerRadius = radius)
        drawRoundRect(Color(0xffd5cfba), size = Size(size.width, front.height + w * .06f), cornerRadius = radius)
        drawRoundRect(
            if (tile == null) Brush.verticalGradient(listOf(Color(0xff38b878), Color(0xff15814c)))
            else Brush.verticalGradient(listOf(Ivory, Color(0xfff3edda))),
            size = front, cornerRadius = radius,
        )
        val face = Size(w, w * FACE)
        translate((front.width - face.width) / 2, (front.height - face.height) / 2) {
            rotate(turn.toFloat(), Offset(face.width / 2, face.height / 2)) {
                when {
                    tile == null -> drawRoundRect(Color.White.copy(.22f), Offset(w * .1f, w * .1f),
                        Size(w * .8f, face.height - w * .2f), CornerRadius(w * .08f), Stroke(w * .035f))
                    art != null -> {
                        val image = Size(w * ART * ART_RATIO, w * ART)
                        translate((face.width - image.width) / 2, (face.height - image.height) / 2) {
                            with(art) { draw(image) }
                        }
                    }
                    else -> {
                        drawRoundRect(Blue, Offset(w * .17f, w * .17f), Size(w * .66f, face.height - w * .34f),
                            CornerRadius(w * .05f), Stroke(w * .075f))
                        drawRoundRect(Blue, Offset(w * .27f, w * .27f), Size(w * .46f, face.height - w * .54f),
                            CornerRadius(w * .03f), Stroke(w * .025f))
                    }
                }
            }
        }
        if (dimmed) drawRoundRect(Color(0x7d0f2623), cornerRadius = radius)
        if (highlighted) {
            drawRoundRect(Color(0xffffaa32), Offset(w * .04f, w * .04f),
                Size(size.width - w * .08f, size.height - w * .08f), radius, Stroke(w * .1f))
        }
    }
}
