package mj.android.ui.table

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** 一张牌从 from 移到当前位置的过程，时长单位为毫秒。 */
internal class Move(
    val from: Pose,
    val millis: Int,
    val wait: Int = 0,
    /** 途中抬起的最大高度。 */
    val arc: Float = 0f,
    /** 落桌后弹起的高度。 */
    val bounce: Float = 0f,
    /** 落定后继续保留在动画层的时间，供碰杠辉光播完。 */
    val glow: Int = 0,
) {
    /** 首帧时间，尚未开始时为负。 */
    var start = -1L

    private fun elapsed(now: Long) = if (start < 0) 0f else (now - start - wait).toFloat()

    fun done(now: Long) = start >= 0 && elapsed(now) >= millis + maxOf(glow, if (bounce > 0) BOUNCE_MILLIS else 0)

    /** 还没轮到出场的牌不画。 */
    fun waiting(now: Long) = wait > 0 && elapsed(now) < 0

    fun pose(to: Pose, now: Long): Pose {
        val p = (elapsed(now) / millis).coerceIn(0f, 1f)
        // 出手快、落点前减速。
        val eased = 1 - (1 - p) * (1 - p) * (1 - p)
        val pose = from.towards(to, eased, arc)
        val after = (elapsed(now) - millis) / BOUNCE_MILLIS
        return if (bounce > 0 && after in 0f..1f) pose.copy(z = pose.z + bounce * sin(after * PI).toFloat() * (1 - after)) else pose
    }

    /** 辉光强度，落定瞬间最亮。 */
    fun shine(now: Long): Float {
        if (glow == 0) return 0f
        val t = elapsed(now) - millis * .6f
        return if (t < 0) 0f else (1 - t / (glow + millis * .4f)).coerceIn(0f, 1f)
    }

    /** 落桌冲击的进度，0 到 1，不在冲击期间时为 1。 */
    fun impact(now: Long): Float {
        val t = (elapsed(now) - millis) / IMPACT_MILLIS
        return if (bounce > 0 && t in 0f..1f) t else 1f
    }

    private companion object {
        const val BOUNCE_MILLIS = 130
        const val IMPACT_MILLIS = 130f
    }
}

/**
 * 对比前后两份摆放，给新出现或换了位置的牌安排动画。
 * 静止的牌只在 settled 变化时重画，移动中的牌随 now 逐帧重画。
 */
internal class SceneMotion {
    private var shown: Map<Key, Piece>? = null
    private val moves = HashMap<Key, Move>()

    var now by mutableLongStateOf(0L)
        private set
    var settled by mutableIntStateOf(0)
        private set

    val running get() = moves.isNotEmpty()

    operator fun get(key: Key) = moves[key]

    /** enter 为新牌安排入场动画，返回 null 表示直接就位。first 为真表示刚进入牌桌。 */
    fun update(pieces: List<Piece>, enter: (piece: Piece, first: Boolean) -> Move?) {
        val before = shown
        val next = pieces.associateBy { it.key }
        moves.keys.retainAll(next.keys)
        for (piece in pieces) {
            val old = before?.get(piece.key)
            // 弃牌被碰走后，同一位置再打出的牌是另一张。
            val fresh = old == null || piece.key.zone == Zone.RIVER && old.tile != piece.tile
            if (fresh) {
                val move = enter(piece, before == null)
                if (move == null) moves.remove(piece.key) else moves[piece.key] = move
            } else if (!old!!.pose.near(piece.pose)) {
                val current = moves[piece.key]?.pose(old.pose, now) ?: old.pose
                moves[piece.key] = Move(current, SHIFT_MILLIS)
            }
        }
        shown = next
    }

    fun tick(millis: Long) {
        for (move in moves.values) if (move.start < 0) move.start = millis
        if (moves.values.removeAll { it.done(millis) }) settled++
        now = millis
    }

    private companion object {
        const val SHIFT_MILLIS = 220
    }
}

private fun Pose.near(other: Pose) = abs(x - other.x) < .1f && abs(y - other.y) < .1f && abs(z - other.z) < .1f &&
    abs(width - other.width) < .05f && tilt == other.tilt && yaw == other.yaw
