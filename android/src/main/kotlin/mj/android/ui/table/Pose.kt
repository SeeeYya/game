package mj.android.ui.table

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 牌身比例，均以牌宽为 1。与 tools/art/props.py 一致。 */
internal const val TILE_H = 1.35f
internal const val TILE_D = .62f

/**
 * 一张牌在桌面空间的姿态，(x, y, z) 为牌身中心。
 * yaw 为牌面字头的朝向（度）：0 朝远处，即本家正看；90 朝左，对应右家。
 * tilt 为立起的角度：0 牌面朝上平放，90 立起且牌面朝向持牌人，180 扣放。
 */
internal data class Pose(val x: Float, val y: Float, val z: Float, val yaw: Float, val tilt: Float, val width: Float) {
    fun towards(to: Pose, p: Float, arc: Float = 0f): Pose {
        var turn = (to.yaw - yaw) % 360
        if (turn > 180) turn -= 360
        if (turn < -180) turn += 360
        fun mix(a: Float, b: Float) = a + (b - a) * p
        return Pose(mix(x, to.x), mix(y, to.y), mix(z, to.z) + arc * 4 * p * (1 - p),
            yaw + turn * p, mix(tilt, to.tilt), mix(width, to.width))
    }

    companion object {
        fun lying(x: Float, y: Float, yaw: Float, width: Float, level: Int = 0, faceUp: Boolean = true) =
            Pose(x, y, width * TILE_D * (level + .5f), yaw, if (faceUp) 0f else 180f, width)

        fun standing(x: Float, y: Float, yaw: Float, width: Float) = Pose(x, y, width * TILE_H / 2, yaw, 90f, width)
    }
}

internal fun sinDeg(a: Float) = sin(a * PI / 180).toFloat()
internal fun cosDeg(a: Float) = cos(a * PI / 180).toFloat()
