package mj.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import kotlin.math.sin
import kotlin.random.Random

/** 水面、远山和日影都按横屏比例绘制。 */
@Composable
fun Landscape() {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Dark, Color(0xff34776a), Color(0xff9eae84), Jade, Dark)))
        val sun = Offset(w * .135f, h * .47f)
        drawCircle(Brush.radialGradient(listOf(Gold.copy(alpha = .32f), Color.Transparent), sun, h * .29f),
            h * .29f, sun)
        drawCircle(Color(0xffffdf9e), h * .09f, sun)
        val random = Random(24)
        repeat(4) { layer ->
            val bottom = .67f + layer * .058f
            val path = Path().apply {
                moveTo(0f, bottom * h)
                var noise = 0f
                for (i in 0..500) {
                    noise = noise * .92f + (random.nextFloat() - .5f) * .017f
                    val x = i / 500f
                    val ridge = sin(x * 21 + layer * 2.4f) * .073f + sin(x * 47 + layer) * .028f
                    lineTo(x * w, h * (bottom - .14f + ridge + noise))
                }
                lineTo(w, bottom * h)
                close()
            }
            val shade = listOf(0xff639079, 0xff427b69, 0xff246554, 0xff11493f)[layer]
            drawPath(path, Brush.verticalGradient(listOf(Color(shade), Color(shade).copy(alpha = .36f)),
                h * (bottom - .14f), h * bottom))
        }
        repeat(130) {
            val x = w * random.nextFloat()
            val y = h * (.737f + random.nextFloat() * .26f)
            drawLine(Gold.copy(alpha = .12f), Offset(x, y), Offset(x + random.nextFloat() * w * .08f, y), h * .002f)
        }
        repeat(5) {
            val x = w * (.305f + random.nextFloat() * .09f)
            val y = h * (.33f + random.nextFloat() * .1f)
            val r = h * (.01f + .015f * random.nextFloat())
            val bird = Path().apply {
                moveTo(x - r, y - r * .33f)
                quadraticTo(x, y - r * .2f, x, y + r * .4f)
                quadraticTo(x + r * .33f, y - r * .43f, x + r, y - r * .56f)
                quadraticTo(x, y, x, y + r * .65f)
            }
            drawPath(bird, Dark)
        }
    }
}
