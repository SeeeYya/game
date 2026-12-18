package mj.server.ws

import kotlinx.coroutines.channels.Channel
import mj.shared.LobbyView
import mj.shared.MjJson
import mj.shared.PROTOCOL_VERSION
import mj.shared.PlayerInfo
import mj.shared.RoomStatus
import mj.shared.RoomSummary
import mj.shared.ServerMsg

internal class Client(val player: PlayerInfo, private val disconnect: () -> Unit) {
    val outbound = Channel<String>(128)

    fun send(message: ServerMsg) = enqueue(MjJson.encodeToString<ServerMsg>(message))

    // 网络写入由每个连接单独执行。队列满时断开慢连接，重连后按最新版本同步。
    fun enqueue(json: String) {
        if (outbound.trySend(json).isFailure) disconnect()
    }

    fun close() = disconnect()
}

internal class Connections {
    private val clients = mutableMapOf<String, Client>()
    private val rooms = mutableMapOf<String, RoomSummary>()

    @Synchronized
    fun attach(client: Client, room: ServerMsg.RoomUpdate?) {
        val old = clients.put(client.player.id, client)
        old?.close()
        client.send(ServerMsg.Welcome(client.player, PROTOCOL_VERSION, System.currentTimeMillis(), room?.room?.roomId))
        if (old == null) broadcastLobby() else client.send(lobby())
        if (room != null) client.send(room)
    }

    @Synchronized
    fun detach(client: Client): Boolean {
        if (!clients.remove(client.player.id, client)) return false
        broadcastLobby()
        return true
    }

    @Synchronized
    fun get(player: PlayerInfo) = clients[player.id]

    @Synchronized
    fun update(summary: RoomSummary) {
        val changed = if (summary.status == RoomStatus.FINISHED) {
            rooms.remove(summary.roomId) != null
        } else {
            rooms.put(summary.roomId, summary) != summary
        }
        if (changed) broadcastLobby()
    }

    private fun lobby() = ServerMsg.Lobby(LobbyView(clients.size, rooms.values.toList()))

    private fun broadcastLobby() {
        if (clients.isEmpty()) return
        val json = MjJson.encodeToString<ServerMsg>(lobby())
        clients.values.forEach { it.enqueue(json) }
    }
}
