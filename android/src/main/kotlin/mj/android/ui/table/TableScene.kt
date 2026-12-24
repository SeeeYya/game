package mj.android.ui.table

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as NativeCanvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.lang.ref.WeakReference
import mj.android.R
import mj.android.ui.Launch
import mj.android.ui.Position
import mj.android.ui.cutoutEdges
import mj.android.ui.position
import mj.android.ui.tiles.rememberTileArt
import mj.android.ui.toScreenEdges
import mj.rules.api.*
import kotlin.math.abs

private const val GANG_GLOW = 0xff5cb8ff.toInt()
private const val PENG_GLOW = 0xffffc94d.toInt()
/** 胡张箭头的中心越出牌边的距离，以牌宽为单位。 */
internal const val WON_ARROW_OUT = .05f

@Composable
internal fun rememberCamera(width: Dp, height: Dp): Camera {
    val density = LocalDensity.current.density
    return remember(width, height, density) { Camera.of(width.value * density, height.value * density, density) }
}

/** 透视牌桌：底图、方位盘、三家立牌、四家牌河与牌组。本家手牌由界面层叠加在上方。 */
@Composable
internal fun TableScene(round: RoundView, camera: Camera, launch: Launch) {
    val art = rememberTileArt()
    val still = remember(art) { ScenePainter(TilePainter(art)) }
    val lively = remember(art) { ScenePainter(TilePainter(art)) }
    val motion = remember(round.roundNo, camera) { SceneMotion() }
    val pieces = remember(round, camera) {
        round.pieces(camera).sortedByDescending { it.pose.distance() }.also { pieces ->
            // 动画时钟只供绘制读取，不能让整桌跟着逐帧重组。
            Snapshot.withoutReadObservation {
                val thrown = launch.take()
                motion.update(pieces) { piece, first -> round.enter(piece, first, camera, thrown) }
            }
        }
    }
    LaunchedEffect(pieces) {
        while (motion.running) withFrameMillis { motion.tick(it) }
    }

    Backdrop(camera)
    CompassLights(round, camera)
    Canvas(Modifier.fillMaxSize().graphicsLayer().semantics { contentDescription = round.describe() }) {
        motion.settled
        drawIntoCanvas { canvas -> still.settled(canvas.nativeCanvas, camera, pieces, motion) }
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val now = motion.now
        drawIntoCanvas { canvas -> lively.moving(canvas.nativeCanvas, camera, pieces, motion, now) }
    }
    pieces.firstOrNull { it.highlighted && it.key.zone == Zone.RIVER }?.let { last ->
        key(last.key, last.tile) { Gem(camera, last.pose) }
    }
}

/** 到镜头的距离，用于由远及近绘制。 */
private fun Pose.distance(): Float {
    val dy = y + DISTANCE * cosDeg(PITCH_DEGREES)
    val dz = z - DISTANCE * sinDeg(PITCH_DEGREES)
    return x * x + dy * dy + dz * dz
}

private fun RoundView.enter(piece: Piece, first: Boolean, camera: Camera, thrown: Offset?): Move? {
    val side = position(mySeat, piece.key.seat)
    val seating = side.seating
    val to = piece.pose
    return when (piece.key.zone) {
        Zone.RIVER -> if (first) null else {
            val spot = handSpot(side)
            val point = thrown.takeIf { side == Position.BOTTOM }
            // 本家的牌从手指松开处飞出，其余从立牌中间抽出。
            val from = if (point == null) spot else {
                val at = camera.ground(point, HAND_HEIGHT)
                Pose(at.x, at.y, at.z, seating.yaw, 40f, to.width * 1.9f)
            }
            Move(from, 300, arc = 34f, bounce = 5f)
        }
        Zone.MELD -> if (first) null else {
            val spot = handSpot(side)
            Move(spot.copy(z = spot.z + 16, tilt = 30f, width = to.width * 1.25f), 280, piece.key.slot * 45, arc = 26f, bounce = 6f, glow = 900)
        }
        Zone.HAND -> when {
            // 开局发牌：四张一组依次落下。
            first -> if (phase != Phase.DING_QUE) null
                else Move(to.copy(z = to.z + 70, tilt = 130f), 240, 60 + piece.key.index / 4 * 130 + piece.key.index % 4 * 16, bounce = 2f)
            piece.key.slot == DRAWN_SLOT -> Move(to.copy(z = to.z + 34), 220, bounce = 1.5f)
            piece.key.slot == WON_SLOT -> Move(wonFrom(piece, to), 380, 120, arc = 30f, bounce = 5f)
            else -> null
        }
    }
}

/** 胡张的来处：点炮的从对方牌河末尾飞来，自摸的在原地翻开。 */
private fun RoundView.wonFrom(piece: Piece, to: Pose): Pose {
    val from = seats.first { it.seat == piece.key.seat }.won?.fromSeat ?: return to.copy(z = to.z + 34, tilt = 90f)
    return river(seats.first { it.seat == from }.discards.size + 1, position(mySeat, from)).last()
}

private const val HAND_HEIGHT = 40f

/** 供读屏使用的牌面描述。 */
private fun RoundView.describe() = seats.joinToString("；") { seat ->
    val where = when (position(mySeat, seat.seat)) {
        Position.BOTTOM -> "本家"
        Position.RIGHT -> "下家"
        Position.TOP -> "对家"
        Position.LEFT -> "上家"
    }
    val melds = seat.melds.joinToString("") { "，${if (it.kind.isGang) "杠" else "碰"}${it.tile.label}" }
    val river = seat.discards.joinToString("、") { it.label }.ifEmpty { "无" }
    val won = seat.won?.let { "，已胡${it.tile.label}" }.orEmpty()
    "$where 手牌 ${seat.handCount} 张$melds，弃牌 $river$won"
}

private var backdrop = WeakReference<Bitmap>(null)

/** 换座时新旧两张牌桌同时在场，共用一份底图，免得重新解码卡住过渡。离开牌桌后可被回收。 */
private fun backdropBitmap(context: Context): Bitmap = backdrop.get()
    ?: BitmapFactory.decodeResource(context.resources, R.drawable.table, BitmapFactory.Options().apply { inScaled = false })
        .also { backdrop = WeakReference(it) }

@Composable
private fun Backdrop(camera: Camera) {
    val context = LocalContext.current
    val bitmap = remember(context) { backdropBitmap(context) }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val edges = cutoutEdges()
    Canvas(Modifier.toScreenEdges().fillMaxSize().graphicsLayer()) {
        // 相机坐标以内容区左上角为原点，画布则从屏幕左上角起。
        val at = camera.backdropAt + edges.topLeft
        val size = camera.backdropSize
        val area = RectF(at.x, at.y, at.x + size.width, at.y + size.height)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            // 屏幕比底图更宽或更高时，边缘的暗色地面拉伸补齐。
            if (area.left > 0 || area.top > 0 || area.right < this.size.width || area.bottom < this.size.height) {
                val edge = 8
                native.drawBitmap(bitmap, Rect(0, 0, edge, bitmap.height), RectF(0f, area.top, area.left + 1, area.bottom), paint)
                native.drawBitmap(bitmap, Rect(bitmap.width - edge, 0, bitmap.width, bitmap.height),
                    RectF(area.right - 1, area.top, this.size.width, area.bottom), paint)
                native.drawBitmap(bitmap, Rect(0, bitmap.height - edge, bitmap.width, bitmap.height),
                    RectF(area.left, area.bottom - 1, area.right, this.size.height), paint)
            }
            native.drawBitmap(bitmap, null, area, paint)
        }
    }
}

/** 按摆放次序绘制整桌的牌：先铺影子，再画牌身。静止层与动画层各用一个，缓冲互不干扰。 */
private class ScenePainter(private val tiles: TilePainter) {
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    fun settled(canvas: NativeCanvas, camera: Camera, pieces: List<Piece>, motion: SceneMotion) {
        for (piece in pieces) if (motion[piece.key] == null) tiles.shadow(canvas, camera, piece.pose)
        for (piece in pieces) if (motion[piece.key] == null) draw(canvas, camera, piece, piece.pose)
    }

    fun moving(canvas: NativeCanvas, camera: Camera, pieces: List<Piece>, motion: SceneMotion, now: Long) {
        if (!motion.running) return
        for (piece in pieces) {
            val move = motion[piece.key] ?: continue
            if (move.waiting(now)) continue
            tiles.shadow(canvas, camera, move.pose(piece.pose, now))
            if (piece.key.zone == Zone.MELD && piece.key.slot == 1) halo(canvas, camera, piece, move.shine(now), pieces)
            if (piece.key.zone == Zone.RIVER) dust(canvas, camera, piece.pose, move.impact(now))
        }
        for (piece in pieces) {
            val move = motion[piece.key] ?: continue
            if (!move.waiting(now)) draw(canvas, camera, piece, move.pose(piece.pose, now))
        }
    }

    private fun draw(canvas: NativeCanvas, camera: Camera, piece: Piece, pose: Pose) {
        tiles.draw(canvas, camera, pose, piece.tile, piece.highlighted)
        piece.arrow?.let { arrow(canvas, camera, pose, it, piece.key.zone == Zone.HAND) }
    }

    /** 新碰杠的牌组下方扩散的辉光。 */
    private fun halo(canvas: NativeCanvas, camera: Camera, piece: Piece, strength: Float, pieces: List<Piece>) {
        if (strength <= 0) return
        val gang = pieces.any { it.key == piece.key.copy(slot = 3) }
        val at = camera.project(piece.pose.x, piece.pose.y, 1f)
        val r = piece.pose.width * camera.zoom(piece.pose.y, 0f) * camera.scale * (2.9f - .5f * strength)
        val color = if (gang) GANG_GLOW else PENG_GLOW
        glow.shader = RadialGradient(at.x, at.y, r, intArrayOf(color, color and 0xffffff or 0x70000000, color and 0xffffff),
            floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
        glow.alpha = (strength * 255).toInt()
        canvas.drawCircle(at.x, at.y, r, glow)
    }

    /** 弃牌砸桌时向外荡开的一圈亮纹。 */
    private fun dust(canvas: NativeCanvas, camera: Camera, pose: Pose, t: Float) {
        if (t >= 1f) return
        val at = camera.project(pose.x, pose.y, .5f)
        val r = pose.width * camera.scale * (.8f + .9f * t)
        fill.color = 0xfff2dc
        fill.alpha = ((1 - t) * 90).toInt()
        canvas.save()
        canvas.scale(1f, .85f, at.x, at.y)
        canvas.drawCircle(at.x, at.y, r, fill)
        canvas.restore()
    }

    /** 牌面上指向供牌人的金色箭头。胡张只此一张，箭头跨在朝向对方的牌边上，不挡牌面中央。 */
    private fun arrow(canvas: NativeCanvas, camera: Camera, pose: Pose, to: Position, edge: Boolean) {
        val dx = when (to) { Position.RIGHT -> 1f; Position.LEFT -> -1f; else -> 0f }
        val dy = when (to) { Position.TOP -> 1f; Position.BOTTOM -> -1f; else -> 0f }
        val z = pose.z + pose.width * TILE_D / 2
        // 牌面高的方向与箭头同向时，牌边离中心更远。
        val along = abs(dy * cosDeg(pose.yaw) - dx * sinDeg(pose.yaw)) > .5f
        val shift = if (edge) pose.width * ((if (along) TILE_H else 1f) / 2 + WON_ARROW_OUT) else 0f
        val x = pose.x + dx * shift
        val y = pose.y + dy * shift
        fun outline(scale: Float) {
            val r = pose.width * scale
            fun point(along: Float, across: Float) =
                camera.project(x + r * (dx * along - dy * across), y + r * (dy * along + dx * across), z)
            val tip = point(1f, 0f)
            val left = point(-.72f, .82f)
            val notch = point(-.36f, 0f)
            val right = point(-.72f, -.82f)
            path.rewind()
            path.moveTo(tip.x, tip.y)
            path.lineTo(left.x, left.y)
            path.lineTo(notch.x, notch.y)
            path.lineTo(right.x, right.y)
            path.close()
        }
        outline(.34f)
        fill.color = 0xff7a3300.toInt()
        canvas.drawPath(path, fill)
        outline(.26f)
        fill.color = 0xffffb52e.toInt()
        canvas.drawPath(path, fill)
    }
}

/** 投影后落在一张牌上方的屏幕位置，供浮动标记和文字定位。 */
internal fun Camera.above(pose: Pose, height: Float): Offset = project(pose.x, pose.y, pose.z + height)
