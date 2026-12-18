package mj.android.ui.tiles

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import mj.rules.api.Suit
import mj.rules.api.Tile

private val Vermilion = Color(0xffbc3026)
private val Bamboo = Color(0xff008255)
private val Blue = Color(0xff195ba2)

@Composable
fun TileFace(
    tile: Tile?,
    width: Dp,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    highlighted: Boolean = false,
) {
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    Canvas(modifier.size(width, width * 1.38f).semantics { contentDescription = tile?.label ?: "牌背" }) {
        val w = size.width
        val front = Size(w, size.height * .92f)
        val radius = CornerRadius(w * .13f)
        drawRoundRect(Color(0xffbbaa84), cornerRadius = radius)
        drawRoundRect(
            Brush.verticalGradient(listOf(Color(0xfffffef3), Color(0xffffefc9))),
            size = front, cornerRadius = radius,
        )
        if (tile == null) {
            drawRoundRect(Color(0xff318d77), Offset(w * .08f, w * .08f),
                Size(w * .84f, front.height - w * .16f), CornerRadius(w * .09f))
            drawCircle(Color(0x55ffffff), w * .21f, front.center, style = Stroke(w * .06f))
        } else if (tile == Tile.BAI) {
            drawRoundRect(Blue, Offset(w * .19f, w * .2f), Size(w * .62f, front.height - w * .4f),
                CornerRadius(w * .06f), Stroke(w * .084f))
        } else {
            paint.color = when (tile.suit) {
                Suit.WAN -> Vermilion
                Suit.TIAO -> Bamboo
                Suit.TONG -> Blue
                Suit.HONOR -> if (tile == Tile.ZHONG) Vermilion else Bamboo
            }.toArgb()
            paint.textSize = if (tile.isHonor) w * .88f else w * .59f
            fun glyph(text: String, y: Float) {
                drawContext.canvas.nativeCanvas.drawText(
                    text, w / 2, front.height * y - (paint.ascent() + paint.descent()) / 2, paint,
                )
            }
            if (tile.isHonor) glyph(if (tile == Tile.ZHONG) "中" else "发", .5f)
            else {
                glyph(tile.label.first().toString(), .275f)
                glyph(tile.suit.label, .728f)
            }
        }
        if (dimmed) drawRoundRect(Color(0x870f2623), cornerRadius = radius)
        if (highlighted) {
            drawRoundRect(Color(0xffffaa32), cornerRadius = radius, style = Stroke(w * .13f))
        }
    }
}
