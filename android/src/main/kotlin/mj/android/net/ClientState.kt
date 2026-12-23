package mj.android.net

import mj.android.data.Voice
import mj.rules.api.*
import mj.shared.*

enum class Connection(val label: String) {
    OFFLINE("未连接"), AUTHENTICATING("登录中"), CONNECTING("连接中"),
    ONLINE("已连接"), RECONNECTING("重连中")
}

data class PendingPlay(val message: ClientMsg.Play, val resent: Boolean = false)

data class MatchHistory(
    val matches: List<MatchSummary>? = null,
    val roomId: String? = null,
    val detail: MatchDetail? = null,
    val error: String? = null,
)

/**
 * 待播放的牌桌动画。状态流会合并连续更新，所以事件进队列，界面按递增的 id 取未播过的部分。
 * net 为本次更新新公开收付的四家净额（本人胡牌或局末时补上此前隐藏的部分），只挂在该次更新的最后一条胡牌或终局事件上。
 */
data class TableEvent(val id: Long, val mySeat: Int, val event: RoundEvent, val net: List<Int>? = null)

/** 一局的最后画面。服务端结算后立即清空 round，界面先用它播完胡牌动画再切到结算页。 */
data class Finale(val id: Long, val room: RoomView)

private const val MAX_TABLE_EVENTS = 16

data class ClientState(
    val server: String,
    val connection: Connection = Connection.OFFLINE,
    val player: PlayerInfo? = null,
    val latency: Long? = null,
    val lobby: LobbyView = LobbyView(0, emptyList()),
    val roomId: String? = null,
    val room: RoomView? = null,
    val pending: PendingPlay? = null,
    val notice: String? = null,
    val canRestore: Boolean = false,
    val history: MatchHistory? = null,
    /** 收到 Welcome 后为 true：下一条 RoomUpdate 无论版本号大小都作为新基线（服务端可能已回退）。 */
    val resync: Boolean = false,
    /** 状态流可能合并 Welcome 和恢复快照，保留连接序号供牌桌跳过旧提示。 */
    val connectionId: Long = 0,
    val diagnostics: NetworkDiagnostics = NetworkDiagnostics(),
    val events: List<TableEvent> = emptyList(),
    val finale: Finale? = null,
    val musicEnabled: Boolean = true,
    val soundEnabled: Boolean = true,
    val voiceEnabled: Boolean = true,
    val voice: Voice = Voice.FEMALE,
    val vibrationEnabled: Boolean = true,
)

/** 出牌发出后等待 ActionResult 的最长时间，超时后清除待确认状态，允许重新操作。 */
const val PENDING_TIMEOUT_MILLIS = 10_000L

/** 连续多少次 WebSocket 握手失败后，用 /api/session 检查一次凭据。 */
const val SESSION_CHECK_FAILURES = 3

/** 超过这个时间没有任何消息，双方都会判定连接已断开。 */
const val IDLE_TIMEOUT_MILLIS = 45_000L

/** 主动探测连接时等待 Pong 的最长时间，超时即重连。 */
const val PROBE_TIMEOUT_MILLIS = 5_000L

/** 连接维持不到这个时间就断开视为不稳定，接连发生时按退避间隔重连。 */
const val STABLE_MILLIS = 10_000L

const val PENDING_TIMEOUT_NOTICE = "操作未得到服务器确认，请重试"

/** 超时仍未确认则清除待确认出牌；只认发出时的 actionId，避免误清后来的操作。 */
fun ClientState.expirePending(actionId: String): ClientState =
    if (pending?.message?.actionId == actionId) copy(pending = null, notice = PENDING_TIMEOUT_NOTICE) else this

// 视图已进入别的局或别的决策时，待确认的出牌不可能再生效（或已生效），不再阻塞操作。
private fun PendingPlay.matches(room: RoomView): Boolean {
    val round = room.round ?: return false
    return message.roundNo == round.roundNo && message.decisionId == round.decisionId
}

fun backoffMillis(failures: Int): Long =
    if (failures <= 0) 0 else 1000L shl (failures - 1).coerceAtMost(3)

fun decodeFrame(text: String): ServerMsg = MjJson.decodeFromString<ServerMsg>(text)

fun ApiError.display(): String = when (code) {
    ErrorCode.BOTS_DISABLED -> "服务器未开启机器人"
    ErrorCode.INVALID_TOKEN -> "登录凭据已失效，请重新登录"
    else -> message.ifBlank { code.name }
}

fun RoomView.name(seat: Int) = match?.players?.get(seat)?.nickname ?: seats[seat]?.player?.nickname ?: "${seat + 1} 号位"

// 网络切换与 WebSocket 异常可能先后到达，只有离开 ONLINE 时才开始计时。
fun ClientState.reconnecting(now: Long) = copy(
    connection = Connection.RECONNECTING,
    latency = null,
    diagnostics = if (connection == Connection.ONLINE) diagnostics.disconnected(now) else diagnostics,
)

fun ClientState.reduce(msg: ServerMsg, now: Long): ClientState = when (msg) {
    is ServerMsg.Welcome -> {
        val sameRoom = msg.roomId != null && msg.roomId == roomId
        val keepResults = msg.roomId == null && room?.status == RoomStatus.FINISHED
        copy(
            connection = Connection.ONLINE,
            diagnostics = diagnostics.connected(now),
            player = msg.player,
            roomId = if (keepResults) roomId else msg.roomId,
            room = room.takeIf { sameRoom || keepResults },
            history = history.takeIf { msg.roomId == null },
            pending = pending?.takeIf { sameRoom && !it.resent }?.copy(resent = true),
            resync = true,
            connectionId = connectionId + 1,
        )
    }
    is ServerMsg.Lobby -> copy(lobby = msg.lobby)
    is ServerMsg.Pong -> {
        val elapsed = (now - msg.clientTime).coerceAtLeast(0)
        copy(latency = elapsed, diagnostics = diagnostics.copy(samples = diagnostics.samples + elapsed))
    }
    is ServerMsg.Error -> copy(notice = msg.error.display())
    is ServerMsg.ActionResult -> if (msg.actionId == pending?.message?.actionId) {
        copy(pending = null, notice = if (msg.ok) notice else msg.error?.display() ?: "操作未成功")
    } else this
    is ServerMsg.LeftRoom -> when {
        msg.roomId != roomId -> this
        // 整场结束时服务器释放座位，保留只读战绩直到本人返回大厅。
        room?.status == RoomStatus.FINISHED -> copy(pending = null)
        else -> copy(roomId = null, room = null, pending = null, notice = msg.reason.ifBlank { null })
    }
    is ServerMsg.RoomUpdate -> {
        val previous = room?.takeIf { it.roomId == msg.room.roomId }
        if (previous != null && !resync && msg.room.version <= previous.version) this
        else {
            val next = msg.room.withFinalStandings(previous)
            val fresh = tableEvents(previous, next, msg.events)
            copy(
                roomId = next.roomId,
                room = next,
                history = null,
                pending = pending?.takeIf { roomId == next.roomId && it.matches(next) },
                resync = false,
                notice = previous?.let { extendNotice(it, next) } ?: notice,
                events = (events + fresh).takeLast(MAX_TABLE_EVENTS),
                finale = when {
                    next.round != null -> null
                    fresh.lastOrNull()?.event is RoundEvent.Ended -> previous?.round?.let {
                        Finale(fresh.last().id, previous.copy(round = it.closing(msg.events)))
                    }
                    else -> finale
                },
            )
        }
    }
}

private fun extendNotice(previous: RoomView, next: RoomView): String? = when {
    next.totalRounds > previous.totalRounds -> "对局已延长至 ${next.totalRounds} 局"
    previous.extend != null && next.extend == null && next.match?.dissolved != true -> "延长投票未通过"
    else -> null
}

private fun ClientState.tableEvents(previous: RoomView?, next: RoomView, fresh: List<RoundEvent>): List<TableEvent> {
    val mySeat = next.round?.mySeat ?: previous?.round?.mySeat ?: return emptyList()
    val before = previous?.round
    val payments = next.round?.payments ?: next.history.lastOrNull()?.payments.orEmpty()
    val added = if (before == null) emptyList() else payments.drop(before.payments.size)
    val paid = fresh.indexOfLast { it is RoundEvent.Won || it is RoundEvent.Ended }
    val first = (events.lastOrNull()?.id ?: 0) + 1
    return fresh.mapIndexed { i, event ->
        TableEvent(first + i, mySeat, event, added.takeIf { i == paid && it.isNotEmpty() }?.net())
    }
}

/** 四家净额，和为 0。 */
fun List<Payment>.net(): List<Int> = List(SEATS) { seat ->
    sumOf { if (it.to == seat) it.amount else 0 } - sumOf { if (it.from == seat) it.amount else 0 }
}

/** 把收尾事件补到上一份快照上，得到本局最后的桌面。 */
internal fun RoundView.closing(events: List<RoundEvent>): RoundView = events.fold(this) { view, event ->
    fun seats(seat: Int, change: (SeatView) -> SeatView) =
        view.seats.map { if (it.seat == seat) change(it) else it }
    when (event) {
        is RoundEvent.Discarded -> view.copy(
            seats = seats(event.seat) { it.copy(handCount = it.handCount - 1, discards = it.discards + event.tile) },
            myHand = if (event.seat == mySeat) view.myHand - event.tile else view.myHand,
            lastDiscard = event.tile, lastDiscardSeat = event.seat,
        )
        is RoundEvent.Won -> event.wins.fold(view) { current, win ->
            // 被胡走的弃牌离开牌河，抢杠的牌本就不在牌河。
            val taken = win.fromSeat != null && win.fromSeat == current.lastDiscardSeat && current.robTile == null
            current.copy(
                seats = current.seats.map {
                    when {
                        it.seat == win.seat -> it.copy(won = win)
                        taken && it.seat == win.fromSeat -> it.copy(discards = it.discards.dropLast(1))
                        else -> it
                    }
                },
                lastDiscard = current.lastDiscard.takeUnless { taken },
                lastDiscardSeat = current.lastDiscardSeat.takeUnless { taken },
            )
        }
        is RoundEvent.Ended -> view.copy(
            phase = Phase.FINISHED, payments = event.result.payments, result = event.result,
            // 之前对未胡玩家隐藏的计番此时公开。
            seats = view.seats.map { seat -> seat.copy(won = event.result.wins.find { it.seat == seat.seat }) },
        )
        else -> view
    }
}.copy(legal = emptyList(), waitingFor = emptyList(), myDrawn = null, robTile = null, robSeat = null)

// 兼容未下发 match 的旧服务端，只有座位已释放时才回退到本地战绩。
private fun RoomView.withFinalStandings(previous: RoomView?): RoomView {
    if (match != null || status != RoomStatus.FINISHED || previous == null || null !in seats) return this
    return copy(seats = seats.mapIndexed { index, seat ->
        seat ?: previous.seats[index]?.copy(total = history.sumOf { it.net[index] })
    })
}
