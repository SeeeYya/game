package mj.android.net

import mj.rules.api.RoundEvent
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
    val diagnostics: NetworkDiagnostics = NetworkDiagnostics(),
)

/** 出牌发出后等待 ActionResult 的最长时间，超时后清除待确认状态，允许重新操作。 */
const val PENDING_TIMEOUT_MILLIS = 10_000L

/** 连续多少次 WebSocket 握手失败后，用 /api/session 检查一次凭据。 */
const val SESSION_CHECK_FAILURES = 3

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
            val wins = msg.events.filterIsInstance<RoundEvent.Won>().flatMap { it.wins }
            val tip = wins.joinToString("   ") {
                "${next.name(it.seat)} 胡了 · ${it.score.pattern} ${it.score.total} 番"
            }
            copy(
                roomId = next.roomId,
                room = next,
                history = null,
                pending = pending?.takeIf { roomId == next.roomId && it.matches(next) },
                notice = tip.ifBlank { notice },
                resync = false,
            )
        }
    }
}

// 兼容未下发 match 的旧服务端，只有座位已释放时才回退到本地战绩。
private fun RoomView.withFinalStandings(previous: RoomView?): RoomView {
    if (match != null || status != RoomStatus.FINISHED || previous == null || null !in seats) return this
    return copy(seats = seats.mapIndexed { index, seat ->
        seat ?: previous.seats[index]?.copy(total = history.sumOf { it.net[index] })
    })
}
