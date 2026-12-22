package mj.android.ui.table

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 牌桌的透视相机。桌面为 z = 0 平面，x 向右，y 向远处，z 向上，原点是方位盘中心。
 * 桌面单位在原点处与 dp 等长。俯角、视距和底图画幅与 tools/art/table.py 共用同一组参数，改动时必须重新渲染底图。
 */
internal const val DISTANCE = 900f
internal const val PITCH_DEGREES = 58f
private const val PITCH = PITCH_DEGREES * PI / 180
private val Cos = cos(PITCH).toFloat()
private val Sin = sin(PITCH).toFloat()

/** 底图画幅，单位同桌面。原点位于 (BACKDROP_W / 2, BACKDROP_ORIGIN)。 */
private const val BACKDROP_W = 1120f
private const val BACKDROP_H = 630f
private const val BACKDROP_ORIGIN = 290f

internal const val DESIGN_HEIGHT = 390f
/** 设计高度下原点的纵向位置。屏幕更高时多出的部分按比例分到上下两侧。 */
private const val ORIGIN = 166f
private const val EXTRA_ABOVE = .42f

internal data class Vec(val x: Float, val y: Float, val z: Float)

/** scale 为每个桌面单位的像素数，viewHeight 为画布高度（像素）。 */
internal data class Camera(val scale: Float, val originX: Float, val originY: Float, val viewHeight: Float) {
    fun depth(y: Float, z: Float) = DISTANCE + y * Cos - z * Sin

    /** 原点处为 1 的近大远小系数。 */
    fun zoom(y: Float, z: Float) = DISTANCE / depth(y, z)

    fun screenX(x: Float, y: Float, z: Float) = originX + x * zoom(y, z) * scale

    fun screenY(y: Float, z: Float) = originY - (y * Sin + z * Cos) * zoom(y, z) * scale

    fun project(x: Float, y: Float, z: Float) = Offset(screenX(x, y, z), screenY(y, z))

    /** 屏幕上一点落在高度 z 的水平面上的位置。 */
    fun ground(point: Offset, z: Float = 0f): Vec {
        val up = (originY - point.y) / scale
        // up = (y sin + z cos) D / (D + y cos - z sin)，对 y 求解。
        val y = (up * (DISTANCE - z * Sin) - z * Cos * DISTANCE) / (Sin * DISTANCE - up * Cos)
        return Vec((point.x - originX) / scale / zoom(y, z), y, z)
    }

    /** 法向 (nx, ny, nz) 的面过 (x, y, z)，从镜头能否看到正面。 */
    fun faces(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float) =
        nx * -x + ny * (-DISTANCE * Cos - y) + nz * (DISTANCE * Sin - z) > 0

    val backdropAt get() = Offset(originX - BACKDROP_W / 2 * scale, originY - BACKDROP_ORIGIN * scale)
    val backdropSize get() = Size(BACKDROP_W * scale, BACKDROP_H * scale)

    companion object {
        /** 尺寸为像素，unit 为每个桌面单位的像素数。 */
        fun of(width: Float, height: Float, unit: Float) =
            Camera(unit, width / 2, (ORIGIN + (height / unit - DESIGN_HEIGHT).coerceAtLeast(0f) * EXTRA_ABOVE) * unit, height)
    }
}
