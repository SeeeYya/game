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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import mj.android.R
import mj.rules.api.Suit
import mj.rules.api.Tile

private val Vermilion = Color(0xffc3241d)
private val Bamboo = Color(0xff0b7a3e)
private val Blue = Color(0xff1c4f9c)
private val Brush1 = Color(0xff1d2733)
private val Ivory = Color(0xfffffdf4)
private val Back = Color(0xff1f9a5f)

/** 牌面高宽比与牌身厚度，均以牌宽为 1。 */
private const val FACE = 1.24f
private const val DEPTH = .14f
const val TILE_RATIO = FACE + DEPTH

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
    val resources = LocalContext.current.resources
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = runCatching { resources.getFont(R.font.tile) }.getOrDefault(Typeface.DEFAULT_BOLD)
        }
    }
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
                    tile == Tile.BAI -> {
                        drawRoundRect(Blue, Offset(w * .17f, w * .17f), Size(w * .66f, face.height - w * .34f),
                            CornerRadius(w * .05f), Stroke(w * .075f))
                        drawRoundRect(Blue, Offset(w * .27f, w * .27f), Size(w * .46f, face.height - w * .54f),
                            CornerRadius(w * .03f), Stroke(w * .025f))
                    }
                    tile.isHonor -> glyph(paint, w, if (tile == Tile.ZHONG) "中" else "發",
                        if (tile == Tile.ZHONG) Vermilion else Bamboo, w * .86f, face.height * .5f)
                    tile.suit == Suit.WAN -> {
                        glyph(paint, w, tile.label.take(1), Brush1, w * .56f, face.height * .27f)
                        glyph(paint, w, "萬", Vermilion, w * .6f, face.height * .71f)
                    }
                    tile.suit == Suit.TONG -> dots(w, tile.rank)
                    else -> bamboo(w, tile.rank)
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

private fun DrawScope.glyph(paint: Paint, w: Float, text: String, color: Color, size: Float, y: Float) {
    paint.color = color.toArgb()
    paint.textSize = size
    drawContext.canvas.nativeCanvas.drawText(text, w / 2, y - (paint.ascent() + paint.descent()) / 2, paint)
}

private class Mark(val x: Float, val y: Float, val color: Color, val angle: Float = 0f)

private fun grid(xs: List<Float>, ys: List<Float>, color: Color) = ys.flatMap { y -> xs.map { Mark(it, y, color) } }

private val Two = listOf(.29f, .71f)
private val Three = listOf(.2f, .5f, .8f)

/** 筒子坐标以牌宽为 1，牌面高 1.24。 */
private val Dots: Map<Int, Pair<Float, List<Mark>>> = mapOf(
    2 to (.2f to listOf(Mark(.5f, .33f, Bamboo), Mark(.5f, .91f, Blue))),
    3 to (.16f to listOf(Mark(.24f, .26f, Blue), Mark(.5f, .62f, Vermilion), Mark(.76f, .98f, Bamboo))),
    4 to (.18f to listOf(Mark(.28f, .33f, Blue), Mark(.72f, .33f, Bamboo), Mark(.28f, .91f, Bamboo), Mark(.72f, .91f, Blue))),
    5 to (.155f to listOf(Mark(.25f, .27f, Blue), Mark(.75f, .27f, Bamboo), Mark(.5f, .62f, Vermilion),
        Mark(.25f, .97f, Bamboo), Mark(.75f, .97f, Blue))),
    6 to (.155f to grid(Two, listOf(.25f), Bamboo) + grid(Two, listOf(.65f, .99f), Vermilion)),
    7 to (.13f to listOf(Mark(.22f, .19f, Bamboo), Mark(.5f, .32f, Bamboo), Mark(.78f, .45f, Bamboo)) +
        grid(Two, listOf(.74f, 1.04f), Vermilion)),
    8 to (.13f to grid(Two, listOf(.19f, .48f, .77f, 1.06f), Blue)),
    9 to (.132f to grid(Three, listOf(.25f), Bamboo) + grid(Three, listOf(.62f), Vermilion) + grid(Three, listOf(.99f), Blue)),
)

private fun DrawScope.dots(w: Float, rank: Int) {
    if (rank == 1) {
        val c = Offset(w * .5f, w * .62f)
        drawCircle(Bamboo, w * .38f, c)
        drawCircle(Ivory, w * .325f, c)
        repeat(10) {
            rotate(it * 36f, c) { drawCircle(Bamboo, w * .062f, c - Offset(0f, w * .245f)) }
        }
        drawCircle(Vermilion, w * .155f, c)
        drawCircle(Ivory, w * .105f, c)
        drawCircle(Vermilion, w * .06f, c)
        return
    }
    val (r, marks) = Dots.getValue(rank)
    marks.forEach {
        val c = Offset(it.x * w, it.y * w)
        drawCircle(it.color, r * w, c)
        drawCircle(Ivory, r * w * .7f, c, style = Stroke(r * w * .16f))
        drawCircle(Ivory, r * w * .3f, c)
        drawCircle(it.color, r * w * .14f, c)
    }
}

private val Sticks: Map<Int, Pair<Float, List<Mark>>> = mapOf(
    2 to (.46f to listOf(Mark(.5f, .34f, Bamboo), Mark(.5f, .9f, Bamboo))),
    3 to (.44f to listOf(Mark(.5f, .34f, Bamboo), Mark(.27f, .9f, Bamboo), Mark(.73f, .9f, Bamboo))),
    4 to (.44f to grid(Two, listOf(.34f, .9f), Bamboo)),
    5 to (.44f to grid(listOf(.2f, .8f), listOf(.34f, .9f), Bamboo) + Mark(.5f, .62f, Vermilion)),
    6 to (.44f to grid(Three, listOf(.34f, .9f), Bamboo)),
    7 to (.31f to listOf(Mark(.5f, .23f, Vermilion)) + grid(Three, listOf(.62f, .99f), Bamboo)),
    8 to (.42f to listOf(
        Mark(.16f, .34f, Bamboo), Mark(.38f, .34f, Bamboo, 24f), Mark(.62f, .34f, Bamboo, -24f), Mark(.84f, .34f, Bamboo),
        Mark(.16f, .9f, Bamboo), Mark(.38f, .9f, Bamboo, -24f), Mark(.62f, .9f, Bamboo, 24f), Mark(.84f, .9f, Bamboo))),
    9 to (.31f to grid(listOf(.2f, .8f), listOf(.24f, .62f, 1f), Bamboo) + grid(listOf(.5f), listOf(.24f, .62f, 1f), Vermilion)),
)

private fun DrawScope.bamboo(w: Float, rank: Int) {
    if (rank == 1) return bird(w)
    val (length, marks) = Sticks.getValue(rank)
    marks.forEach {
        val c = Offset(it.x * w, it.y * w)
        val l = length * w
        val t = w * .115f
        rotate(it.angle, c) {
            drawRoundRect(it.color, Offset(c.x - t / 2, c.y - l / 2), Size(t, l), CornerRadius(t / 2))
            // 竹节两端与中间略宽，中缝留白。
            for (y in listOf(-.43f, 0f, .43f)) {
                drawRoundRect(it.color, Offset(c.x - t * .72f, c.y + l * y - t * .28f), Size(t * 1.44f, t * .56f), CornerRadius(t * .28f))
            }
            for (y in listOf(-.22f, .22f)) {
                drawRoundRect(Ivory.copy(.75f), Offset(c.x - t * .1f, c.y + l * y - l * .11f), Size(t * .2f, l * .22f), CornerRadius(t * .1f))
            }
        }
    }
}

/** 一条：立在竹枝上的雀鸟。 */
private fun DrawScope.bird(w: Float) {
    fun p(x: Float, y: Float) = Offset(x * w, y * w)
    fun curve(color: Color, build: Path.() -> Unit) = drawPath(Path().apply(build), color)
    // 尾羽
    for ((x, color) in listOf(.16f to Bamboo, .28f to Vermilion, .41f to Bamboo)) {
        curve(color) {
            moveTo(.44f * w, .66f * w)
            quadraticTo((x - .05f) * w, .84f * w, x * w, 1.12f * w)
            quadraticTo((x + .12f) * w, .96f * w, .56f * w, .74f * w)
            close()
        }
    }
    // 身体与翅膀
    curve(Bamboo) {
        moveTo(.66f * w, .3f * w)
        cubicTo(.3f * w, .4f * w, .26f * w, .66f * w, .44f * w, .82f * w)
        cubicTo(.68f * w, .88f * w, .84f * w, .62f * w, .76f * w, .34f * w)
        close()
    }
    for (i in 0..2) {
        drawArc(Ivory, 110f, 130f, false, p(.42f + i * .07f, .48f + i * .02f), Size(w * .2f, w * .24f), style = Stroke(w * .025f))
    }
    // 头、喙、冠、眼
    drawCircle(Bamboo, w * .125f, p(.67f, .27f))
    curve(Vermilion) {
        moveTo(.77f * w, .21f * w); lineTo(.93f * w, .28f * w); lineTo(.77f * w, .33f * w); close()
    }
    for (angle in listOf(-32f, -4f, 24f)) rotate(angle, p(.65f, .2f)) {
        drawRoundRect(Vermilion, p(.63f, .06f), Size(w * .04f, w * .12f), CornerRadius(w * .02f))
    }
    drawCircle(Ivory, w * .045f, p(.7f, .25f))
    drawCircle(Brush1, w * .024f, p(.705f, .25f))
    // 双脚
    for (x in listOf(.56f, .67f)) drawLine(Vermilion, p(x, .82f), p(x + .03f, 1.04f), w * .04f, StrokeCap.Round)
    drawLine(Bamboo, p(.48f, 1.07f), p(.88f, 1.07f), w * .055f, StrokeCap.Round)
}
