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
)

fun backoffMillis(failures: Int): Long =
    if (failures <= 0) 0 else 1000L shl (failures - 1).coerceAtMost(3)

fun decodeFrame(text: String): ServerMsg = MjJson.decodeFromString<ServerMsg>(text)

fun ApiError.display(): String = when (code) {
    ErrorCode.BOTS_DISABLED -> "服务器未开启机器人"
    ErrorCode.INVALID_TOKEN -> "登录凭据已失效，请重新登录"
    else -> message.ifBlank { code.name }
}

fun RoomView.name(seat: Int) = match?.players?.get(seat)?.nickname ?: seats[seat]?.player?.nickname ?: "${seat + 1} 号位"

fun ClientState.reduce(msg: ServerMsg, now: Long): ClientState = when (msg) {
    is ServerMsg.Welcome -> {
        val sameRoom = msg.roomId != null && msg.roomId == roomId
        val keepResults = msg.roomId == null && room?.status == RoomStatus.FINISHED
        copy(
            connection = Connection.ONLINE,
            player = msg.player,
            roomId = if (keepResults) roomId else msg.roomId,
            room = room.takeIf { sameRoom || keepResults },
            history = history.takeIf { msg.roomId == null },
            pending = pending?.takeIf { sameRoom && !it.resent }?.copy(resent = true),
        )
    }
    is ServerMsg.Lobby -> copy(lobby = msg.lobby)
    is ServerMsg.Pong -> copy(latency = (now - msg.clientTime).coerceAtLeast(0))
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
        if (previous != null && msg.room.version <= previous.version) this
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
                pending = pending.takeIf { roomId == next.roomId },
                notice = tip.ifBlank { notice },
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
