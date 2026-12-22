package mj.android.ui.table

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import mj.android.ui.tiles.TileArt
import mj.rules.api.Tile

/** 牌背占牌身厚度的比例，以牌宽为单位。 */
private const val BACK = .25f
private const val CORNER = .11f
private const val ARC_STEPS = 4
private const val OUTLINE = (ARC_STEPS + 1) * 4

private const val IVORY = 0xfff7f2e4.toInt()
private const val BAMBOO = 0xff15a055.toInt()

/** 牌面局部坐标的宽，牌面矩阵把它映射到屏幕上的四边形。 */
private const val UNIT = 100f

/**
 * 把一张牌当作圆角长方体投影到屏幕：先画两层牌身的轮廓，再画可见侧面，最后把牌面贴到透视四边形上。
 * 复用内部缓冲，不分配对象，只能在主线程使用。
 */
internal class TilePainter(private val art: TileArt) {
    private val outlineU = FloatArray(OUTLINE)
    private val outlineV = FloatArray(OUTLINE)
    /** 三个截面的投影点：背面、分界、正面。 */
    private val px = FloatArray(OUTLINE * 3)
    private val py = FloatArray(OUTLINE * 3)
    private val hull = Hull(OUTLINE * 2)
    private val path = Path()
    private val matrix = Matrix()
    private val from = floatArrayOf(0f, 0f, UNIT, 0f, UNIT, UNIT * TILE_H, 0f, UNIT * TILE_H)
    private val to = FloatArray(8)
    private val src = Rect()
    private val sheet = RectF(0f, 0f, UNIT, UNIT * TILE_H)
    private val inner = RectF(3f, 3f, UNIT - 3, UNIT * TILE_H - 3)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val faceEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xffe3dcc6.toInt() }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 0f, UNIT * TILE_H, 0xfffffef8.toInt(), 0xfff6f0df.toInt(), Shader.TileMode.CLAMP)
    }
    private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 0f, UNIT * TILE_H, 0xff2fbd73.toInt(), 0xff128449.toInt(), Shader.TileMode.CLAMP)
    }
    private val backEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff0f7540.toInt() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadow = shadowBitmap()
    private val shadowArea = RectF(0f, 0f, UNIT, UNIT)
    private val shadowFrom = floatArrayOf(0f, 0f, UNIT, 0f, UNIT, UNIT, 0f, UNIT)

    init {
        var k = 0
        for (q in 0 until 4) {
            val cu = if (q == 0 || q == 3) .5f - CORNER else CORNER - .5f
            val cv = if (q < 2) TILE_H / 2 - CORNER else CORNER - TILE_H / 2
            for (i in 0..ARC_STEPS) {
                val a = (q + i / ARC_STEPS.toFloat()) * Math.PI / 2
                outlineU[k] = cu + CORNER * cos(a).toFloat()
                outlineV[k++] = cv + CORNER * sin(a).toFloat()
            }
        }
    }

    /** 贴地的软影。牌离桌面越高，影子越散越淡。 */
    fun shadow(canvas: Canvas, camera: Camera, pose: Pose) {
        val tilt = sinDeg(pose.tilt)
        val w = pose.width
        val height = (pose.z - w * (TILE_D * (1 - tilt) + TILE_H * tilt) / 2).coerceAtLeast(0f)
        if (height > w * .3f && height < w * TILE_D * 1.2f && pose.tilt % 180 == 0f) return
        val spread = 1.62f + height * .012f
        val a = w / 2 * spread
        val b = w * (TILE_H * (1 - tilt) + TILE_D * tilt) / 2 * spread
        // 主光在桌心上方偏远处，影子朝外、朝近处偏。
        val x = pose.x * (1 + .012f) + pose.x * height * .0006f
        val y = pose.y - w * .13f - height * .25f
        val c = cosDeg(pose.yaw)
        val s = sinDeg(pose.yaw)
        corner(camera, x - a * c - b * s, y - a * s + b * c, .2f, 0)
        corner(camera, x + a * c - b * s, y + a * s + b * c, .2f, 1)
        corner(camera, x + a * c + b * s, y + a * s - b * c, .2f, 2)
        corner(camera, x - a * c + b * s, y - a * s - b * c, .2f, 3)
        matrix.setPolyToPoly(shadowFrom, 0, to, 0, 4)
        image.alpha = (190 / (1 + height * .022f)).toInt()
        canvas.save()
        canvas.concat(matrix)
        canvas.drawBitmap(shadow, null, shadowArea, image)
        canvas.restore()
        image.alpha = 255
    }

    private fun corner(camera: Camera, x: Float, y: Float, z: Float, at: Int) {
        to[at * 2] = camera.screenX(x, y, z)
        to[at * 2 + 1] = camera.screenY(y, z)
    }

    fun draw(canvas: Canvas, camera: Camera, pose: Pose, tile: Tile?, highlighted: Boolean = false, focused: Boolean = false) {
        val w = pose.width
        val cy = cosDeg(pose.yaw)
        val sy = sinDeg(pose.yaw)
        val ct = cosDeg(pose.tilt)
        val st = sinDeg(pose.tilt)
        // u 沿牌面向右，v 沿牌面向上，n 为牌面法向。
        val ux = cy; val uy = sy
        val vx = -sy * ct; val vy = cy * ct; val vz = st
        val nx = sy * st; val ny = -cy * st; val nz = ct

        fun x(u: Float, v: Float, n: Float) = pose.x + w * (u * ux + v * vx + n * nx)
        fun y(u: Float, v: Float, n: Float) = pose.y + w * (u * uy + v * vy + n * ny)
        fun z(v: Float, n: Float) = pose.z + w * (v * vz + n * nz)

        for (level in 0..2) {
            val n = when (level) { 0 -> -TILE_D / 2; 1 -> -TILE_D / 2 + BACK; else -> TILE_D / 2 }
            for (i in 0 until OUTLINE) {
                val wx = x(outlineU[i], outlineV[i], n)
                val wy = y(outlineU[i], outlineV[i], n)
                val wz = z(outlineV[i], n)
                px[level * OUTLINE + i] = camera.screenX(wx, wy, wz)
                py[level * OUTLINE + i] = camera.screenY(wy, wz)
            }
        }
        val front = camera.faces(x(0f, 0f, TILE_D / 2), y(0f, 0f, TILE_D / 2), z(0f, TILE_D / 2), nx, ny, nz)
        // 离镜头远的一层先画。
        for (pass in 0..1) {
            val ivory = (pass == 1) == front
            val base = if (ivory) IVORY else BAMBOO
            val near = if (ivory) 1 else 0
            hull.build(px, py, near * OUTLINE, OUTLINE * 2, path)
            fill.color = shade(base, 0f, -1f, 0f)
            canvas.drawPath(path, fill)
            // 四个侧面，只画朝向镜头的。
            for (side in 0..3) {
                val su = if (side == 0) 1 else if (side == 1) -1 else 0
                val sv = if (side == 2) 1 else if (side == 3) -1 else 0
                val fx = su * ux + sv * vx
                val fy = su * uy + sv * vy
                val fz = sv * vz
                if (!camera.faces(x(su * .5f, sv * TILE_H / 2, 0f), y(su * .5f, sv * TILE_H / 2, 0f), z(sv * TILE_H / 2, 0f), fx, fy, fz)) continue
                // 侧面的两端各取到圆角中点。
                val (i, j) = when (side) {
                    0 -> 3 * STEP + MID to MID
                    1 -> STEP + MID to 2 * STEP + MID
                    2 -> MID to STEP + MID
                    else -> 2 * STEP + MID to 3 * STEP + MID
                }
                val far = near + 1
                path.rewind()
                path.moveTo(px[near * OUTLINE + i], py[near * OUTLINE + i])
                path.lineTo(px[near * OUTLINE + j], py[near * OUTLINE + j])
                path.lineTo(px[far * OUTLINE + j], py[far * OUTLINE + j])
                path.lineTo(px[far * OUTLINE + i], py[far * OUTLINE + i])
                path.close()
                fill.color = shade(base, fx, fy, fz)
                canvas.drawPath(path, fill)
            }
        }

        // 正面或背面贴图。src 坐标 y 向下，对应 v 向下；背面左右翻转以保持朝外。
        val n = if (front) TILE_D / 2 else -TILE_D / 2
        val r = if (front) .5f else -.5f
        val h = TILE_H / 2
        corner(camera, x(-r, h, n), y(-r, h, n), z(h, n), 0)
        corner(camera, x(r, h, n), y(r, h, n), z(h, n), 1)
        corner(camera, x(r, -h, n), y(r, -h, n), z(-h, n), 2)
        corner(camera, x(-r, -h, n), y(-r, -h, n), z(-h, n), 3)
        if (!matrix.setPolyToPoly(from, 0, to, 0, 4)) return
        canvas.save()
        canvas.concat(matrix)
        val radius = CORNER * UNIT
        canvas.drawRoundRect(sheet, radius, radius, if (front) faceEdge else backEdge)
        canvas.drawRoundRect(inner, radius * .8f, radius * .8f, if (front) facePaint else backPaint)
        if (front && tile != null) {
            val bitmap = art.face(tile, w * camera.scale, src)
            canvas.drawBitmap(bitmap, src, sheet, image)
        }
        val light = if (front) brightness(nx, ny, nz) else brightness(-nx, -ny, -nz)
        if (light < .97f) {
            fill.color = ((1 - light) * 255).toInt().coerceIn(0, 255) shl 24
            canvas.drawRoundRect(sheet, radius, radius, fill)
        }
        if (focused) {
            fill.color = 0x66ffb300
            canvas.drawRoundRect(sheet, radius, radius, fill)
        }
        if (highlighted) {
            stroke.color = 0xffffa61f.toInt()
            stroke.strokeWidth = 9f
            canvas.drawRoundRect(inner, radius, radius, stroke)
        }
        canvas.restore()
    }

    private companion object {
        const val STEP = ARC_STEPS + 1
        const val MID = ARC_STEPS / 2
    }
}

/** 主光在正上方略偏远处，顶面最亮，朝向玩家的侧面最暗。 */
private fun brightness(nx: Float, ny: Float, nz: Float) = (.80f + .20f * (nx * -.08f + ny * .30f + nz * .95f)).coerceIn(0f, 1f)

private fun shade(color: Int, nx: Float, ny: Float, nz: Float): Int {
    // 侧面再压暗一档，和顶面拉开层次。
    val k = brightness(nx, ny, nz) - .06f * max(0f, 1 - nz)
    fun channel(shift: Int) = ((color shr shift and 0xff) * k).toInt().coerceIn(0, 255) shl shift
    return (0xff shl 24) or channel(16) or channel(8) or channel(0)
}

/** 平面点集的凸包，Andrew 单调链。 */
private class Hull(capacity: Int) {
    private val order = IntArray(capacity)
    private val chain = IntArray(capacity * 2)

    fun build(x: FloatArray, y: FloatArray, start: Int, count: Int, into: Path) {
        for (i in 0 until count) order[i] = start + i
        // 点数很少且基本有序，插入排序即可。
        for (i in 1 until count) {
            val p = order[i]
            var j = i - 1
            while (j >= 0 && (x[order[j]] > x[p] || x[order[j]] == x[p] && y[order[j]] > y[p])) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = p
        }
        var n = 0
        fun push(p: Int, floor: Int) {
            while (n >= floor + 2) {
                val a = chain[n - 2]
                val b = chain[n - 1]
                if ((x[b] - x[a]) * (y[p] - y[a]) - (y[b] - y[a]) * (x[p] - x[a]) > 0) break
                n--
            }
            chain[n++] = p
        }
        for (i in 0 until count) push(order[i], 0)
        val floor = n - 1
        for (i in count - 2 downTo 0) push(order[i], floor)
        into.rewind()
        into.moveTo(x[chain[0]], y[chain[0]])
        for (i in 1 until n - 1) into.lineTo(x[chain[i]], y[chain[i]])
        into.close()
    }
}

/** 中央实、四周渐隐的圆角方影，实心区约占 62%。 */
private fun shadowBitmap(): Bitmap {
    val size = 64
    val pixels = IntArray(size * size) { i ->
        val x = max(0f, kotlin.math.abs(i % size + .5f - size / 2) - size * .22f)
        val y = max(0f, kotlin.math.abs(i / size + .5f - size / 2) - size * .22f)
        val t = (1 - sqrt(x * x + y * y) / (size * .28f)).coerceIn(0f, 1f)
        (t * t * (3 - 2 * t) * 200).toInt() shl 24 or 0x02140f
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
