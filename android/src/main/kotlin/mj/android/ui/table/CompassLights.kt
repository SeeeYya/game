package mj.android.ui.table

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.Canvas as NativeCanvas
import mj.android.ui.Position
import mj.android.ui.position
import mj.rules.api.Phase
import mj.rules.api.RoundView
import mj.rules.api.SEATS

/** 盘面高度与半边长，和 tools/art/table.py 中的 plate 一致。 */
private const val PLATE_Z = 9.8f
private const val PLATE = 38f
private const val CUT = 10f
private const val WELL = 17f
private const val SPLIT = 1.1f

/** 方位盘上的灯：行动方亮起并呼吸，庄家为东，中间是余牌数。 */
@Composable
internal fun CompassLights(round: RoundView, camera: Camera) {
    val active = position(round.mySeat, round.currentSeat).takeIf { round.phase == Phase.PLAYING }
    val painter = remember { CompassPainter() }
    val winds = remember(round.mySeat, round.dealer) {
        Position.entries.map { "东南西北"[(round.mySeat + it.ordinal - round.dealer + SEATS) % SEATS].toString() }
    }
    val pulse = rememberInfiniteTransition().animateFloat(
        .72f, 1f, infiniteRepeatable(tween(680, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    )
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        drawIntoCanvas { painter.plate(it.nativeCanvas, camera) }
    }
    // 呼吸只改图层透明度，不重画。
    if (active != null) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = pulse.value }) {
            drawIntoCanvas { painter.lamp(it.nativeCanvas, camera, active) }
        }
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        drawIntoCanvas { painter.text(it.nativeCanvas, camera, winds, active, round.wallRemaining) }
    }
}

private class CompassPainter {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val path = Path()
    private val matrix = Matrix()

    /** 在盘面坐标系里绘制：原点为盘心，y 向下朝本家，单位同桌面。 */
    private inline fun onPlate(canvas: NativeCanvas, camera: Camera, draw: () -> Unit) {
        val from = floatArrayOf(-PLATE, -PLATE, PLATE, -PLATE, PLATE, PLATE, -PLATE, PLATE)
        val to = FloatArray(8)
        for (i in 0 until 4) {
            val at = camera.project(from[i * 2], -from[i * 2 + 1], PLATE_Z)
            to[i * 2] = at.x
            to[i * 2 + 1] = at.y
        }
        matrix.setPolyToPoly(from, 0, to, 0, 4)
        canvas.save()
        canvas.concat(matrix)
        draw()
        canvas.restore()
    }

    /** 本家一侧的扇区，其余三侧旋转得到。 */
    private fun wedge() = path.apply {
        rewind()
        moveTo(-(PLATE - CUT) - 4 + SPLIT, PLATE - 5)
        lineTo(-(PLATE - CUT) + 1, PLATE - 1)
        lineTo(PLATE - CUT - 1, PLATE - 1)
        lineTo(PLATE - CUT + 4 - SPLIT, PLATE - 5)
        lineTo(WELL * .78f, WELL * .84f)
        quadTo(0f, WELL * 1.42f, -WELL * .78f, WELL * .84f)
        close()
    }

    private fun NativeCanvas.turned(side: Position, draw: () -> Unit) {
        save()
        rotate(-90f * side.ordinal)
        draw()
        restore()
    }

    fun plate(canvas: NativeCanvas, camera: Camera) = onPlate(canvas, camera) {
        fill.shader = null
        for (side in Position.entries) canvas.turned(side) {
            fill.color = 0xff27343a.toInt()
            canvas.drawPath(wedge(), fill)
        }
        fill.color = 0xff05090b.toInt()
        canvas.drawCircle(0f, 0f, WELL, fill)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = .9f
        fill.color = 0xffb98f45.toInt()
        canvas.drawCircle(0f, 0f, WELL, fill)
        fill.style = Paint.Style.FILL
    }

    fun lamp(canvas: NativeCanvas, camera: Camera, side: Position) = onPlate(canvas, camera) {
        canvas.turned(side) {
            // 灯光溢到盘外的绒面上。
            fill.shader = RadialGradient(0f, PLATE, 42f, intArrayOf(0x88ff8a1e.toInt(), 0x30ff7a10, 0), null, Shader.TileMode.CLAMP)
            canvas.drawCircle(0f, PLATE, 42f, fill)
            fill.shader = RadialGradient(0f, PLATE * .78f, 34f, intArrayOf(0xffffe9a3.toInt(), 0xffff9d22.toInt(), 0xffe0520c.toInt()), null, Shader.TileMode.CLAMP)
            canvas.drawPath(wedge(), fill)
            fill.shader = null
        }
    }

    fun text(canvas: NativeCanvas, camera: Camera, winds: List<String>, active: Position?, wall: Int) = onPlate(canvas, camera) {
        for (side in Position.entries) canvas.turned(side) {
            type.textSize = 11.5f
            type.color = if (side == active) 0xff4a1500.toInt() else 0xff93a9a8.toInt()
            canvas.drawText(winds[side.ordinal], 0f, PLATE - 6.5f, type)
        }
        type.textSize = 20f
        type.color = if (wall <= 10) 0xffff7d55.toInt() else 0xffffdf95.toInt()
        canvas.drawText(wall.toString(), 0f, 7.2f, type)
    }
}
