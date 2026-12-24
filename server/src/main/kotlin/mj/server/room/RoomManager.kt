package mj.server.room

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mj.rules.api.RoundFactory
import mj.rules.api.SEATS
import mj.server.Config
import mj.server.auth.RequestError
import mj.server.db.RoomStore
import mj.server.ws.Client
import mj.server.ws.Connections
import mj.shared.ApiError
import mj.shared.ClientMsg
import mj.shared.ErrorCode
import mj.shared.PlayerInfo
import mj.shared.RoomSeat
import mj.shared.ServerMsg
import org.slf4j.LoggerFactory
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class RoomManager(
    private val config: Config,
    private val store: RoomStore,
    private val factory: RoundFactory,
    private val scope: CoroutineScope,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val connections = Connections()
    private val rooms = ConcurrentHashMap<String, Room>()
    private val seated = ConcurrentHashMap<String, Room>()
    private val playerLocks = ConcurrentHashMap<String, Mutex>()
    private val random = SecureRandom()

    init {
        for (saved in store.activeRooms()) {
            val room = newRoom(saved)
            // 旧版未记录开局时间，升级时仍在打的房间从首次恢复时起计时。
            val legacyMatch = saved.roundNo > 0 && saved.startedAt == null
            if (legacyMatch || saved.seats.any { it?.online == true && !it.player.isBot }) {
                room.commit {
                    Change(
                        saved.copy(
                            seats = saved.seats.map { it?.copy(online = it.player.isBot) },
                            startedAt = if (legacyMatch) System.currentTimeMillis() else saved.startedAt,
                        )
                    )
                }
            }
            if (!room.state.finished) {
                for ((index, seat) in room.state.seats.withIndex()) {
                    if (seat?.player?.isBot == false) startGrace(room, index)
                }
                register(room)
                scheduleBot(room)
            }
        }
        scope.launch {
            while (true) {
                delay(1000)
                background("同步管理员关房") {
                    for (id in store.adminClosed()) {
                        val room = rooms[id] ?: continue
                        room.mutex.withLock {
                            if (!room.state.finished) publish(room, room.state, room.adminClosed())
                        }
                    }
                }
            }
        }
    }

    private fun newRoom(state: RoomState) = Room(state, factory, store) { !scope.isActive }

    private fun register(room: Room) {
        rooms[room.state.id] = room
        for (seat in room.state.seats.filterNotNull()) {
            if (!seat.player.isBot) check(seated.putIfAbsent(seat.player.id, room) == null)
        }
        connections.update(room.state.summary())
    }

    private fun lock(client: Client) = playerLocks.computeIfAbsent(client.player.id) { Mutex() }

    // 锁顺序固定为玩家、房间。房间锁内不等待其他玩家锁或网络 IO。
    suspend fun connect(client: Client) = lock(client).withLock {
        val room = seated[client.player.id]
        if (room == null) {
            connections.attach(client, null)
        } else {
            room.mutex.withLock {
                val index = room.state.seatOf(client.player)
                if (!room.state.finished && !room.state.seats[index]!!.online) change(room) { presence(index, true) }
                room.grace[index] = null
                connections.attach(client, if (room.state.finished) null else room.view(index))
                // 全员离线时宽限期结束也不会通过，等有人回来再计票。放在 attach 之后，本人才能收到结果。
                recount(room)
            }
        }
    }

    suspend fun disconnect(client: Client) = lock(client).withLock {
        if (connections.detach(client)) {
            val room = seated[client.player.id]
            room?.mutex?.withLock {
                if (!room.state.finished) {
                    val index = room.state.seatOf(client.player)
                    change(room) { presence(index, false) }
                    startGrace(room, index)
                }
            }
        }
    }

    suspend fun receive(client: Client, msg: ClientMsg) = lock(client).withLock {
        if (connections.get(client.player) !== client) return@withLock
        try {
            when (msg) {
                is ClientMsg.Ping -> client.send(ServerMsg.Pong(msg.clientTime, System.currentTimeMillis()))
                is ClientMsg.CreateRoom -> create(client, msg.totalRounds)
                is ClientMsg.JoinRoom -> join(client, msg)
                else -> {
                    val room = seated[client.player.id]
                    if (room == null) return@withLock unseated(client, msg)
                    room.mutex.withLock {
                        if (room.state.finished) unseated(client, msg) else handle(room, client, msg)
                    }
                }
            }
        } catch (e: RequestError) {
            client.send(failure(msg, e.error))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("处理房间消息失败", e)
            client.send(failure(msg, ApiError(ErrorCode.INTERNAL, "服务端处理失败")))
        }
    }

    // 出牌必须以 ActionResult 应答，客户端据此清除待确认的出牌，否则会一直等待。
    private fun failure(msg: ClientMsg, error: ApiError): ServerMsg =
        if (msg is ClientMsg.Play) ServerMsg.ActionResult(msg.actionId, false, error) else ServerMsg.Error(error)

    private fun unseated(client: Client, msg: ClientMsg) {
        val error = ApiError(ErrorCode.NOT_IN_ROOM, "请先入座")
        if (msg is ClientMsg.Play) {
            val recorded = store.action(null, client.player.id, msg.actionId)
            client.send(recorded?.result ?: ServerMsg.ActionResult(msg.actionId, false, error))
        } else {
            client.send(ServerMsg.Error(error))
        }
    }

    private suspend fun create(client: Client, total: Int) {
        if (total !in listOf(4, 8, 16)) throw RequestError(ErrorCode.BAD_REQUEST, "局数只能为 4、8 或 16")
        if (seated.containsKey(client.player.id)) throw RequestError(ErrorCode.ALREADY_SEATED, "已在房间中")
        val first = RoomSeat(client.player, ready = false, online = true, total = 0)
        var state: RoomState
        do {
            val id = random.nextInt(100000, 1000000).toString()
            state = RoomState(id, total, version = 1).withSeat(0, first)
        } while (!store.insert(state))
        val room = newRoom(state)
        room.mutex.withLock {
            register(room)
            client.send(room.view(0))
        }
    }

    private suspend fun join(client: Client, msg: ClientMsg.JoinRoom) {
        val room = rooms[msg.roomId] ?: throw RequestError(ErrorCode.ROOM_NOT_FOUND, "房间不存在")
        room.mutex.withLock {
            if (room.state.finished) throw RequestError(ErrorCode.ROOM_NOT_FOUND, "房间已结束")
            val current = seated[client.player.id]
            if (current != null) {
                val seat = room.state.seatOf(client.player)
                if (current !== room || msg.seat != null && msg.seat != seat) {
                    throw RequestError(ErrorCode.ALREADY_SEATED, "已入座")
                }
                client.send(room.view(seat))
            } else {
                change(room) { join(client.player, msg.seat) }
            }
        }
    }

    private fun handle(room: Room, client: Client, msg: ClientMsg) {
        val index = room.state.seatOf(client.player)
        when (msg) {
            ClientMsg.LeaveRoom -> change(room) { leave(index) }
            is ClientMsg.SetReady -> change(room) { ready(index, msg.ready) }
            is ClientMsg.Watch -> change(room) { watch(index, msg.seat) }
            is ClientMsg.VoteDissolve -> change(room) { vote(index, msg.agree) }
            is ClientMsg.VoteExtend -> change(room) { voteExtend(index, msg.rounds, msg.agree) }
            is ClientMsg.AddBot -> {
                if (!config.bots) throw RequestError(ErrorCode.BOTS_DISABLED, "未开启机器人")
                val number = room.state.seats.count { it?.player?.isBot == true } + 1
                val bot = PlayerInfo(UUID.randomUUID().toString(), "机器人$number", random.nextInt(8), true)
                change(room) { join(bot, msg.seat) }
            }
            is ClientMsg.Play -> {
                val previous = store.action(room.state.id, client.player.id, msg.actionId)
                when {
                    previous == null -> change(room) { play(index, msg) }
                    previous.playerId == client.player.id -> acknowledge(room, index, previous.result)
                    else -> client.send(ServerMsg.ActionResult(
                        msg.actionId, false, ApiError(ErrorCode.BAD_REQUEST, "操作编号已被使用"),
                    ))
                }
            }
            else -> error("非房间消息")
        }
    }

    private fun change(room: Room, block: Room.() -> Change) {
        val before = room.state
        val change = room.commit(block)
        publish(room, before, change)
    }

    private fun acknowledge(room: Room, seat: Int, result: ServerMsg.ActionResult) {
        val client = connections.get(room.state.seats[seat]!!.player) ?: return
        client.send(result)
        if (result.error?.code == ErrorCode.STALE_DECISION) client.send(room.view(seat))
    }

    private fun publish(room: Room, before: RoomState, change: Change) {
        val next = change.state
        change.action?.let { action ->
            val seat = before.seats.indexOfFirst { it?.player?.id == action.playerId }
            acknowledge(room, seat, action.result)
        }
        if (before.version == next.version) return
        for (index in 0 until SEATS) {
            val previous = before.seats[index]?.player
            val player = next.seats[index]?.player
            if (player != null && !player.isBot) {
                if (previous == null) check(seated.putIfAbsent(player.id, room) == null)
                connections.get(player)?.send(room.view(index, change.events))
            }
            if (previous != null && !previous.isBot && (next.finished || player == null)) {
                if (change.reason != null) connections.get(previous)?.send(ServerMsg.LeftRoom(next.id, change.reason))
                seated.remove(previous.id, room)
            }
        }
        if (next.finished) rooms.remove(next.id, room)
        connections.update(next.summary())
        scheduleBot(room)
    }

    private fun recount(room: Room) {
        if (room.state.dissolve != null || room.state.extend != null) change(room) { recount() }
    }

    private fun startGrace(room: Room, index: Int) {
        val mark = Any()
        room.grace[index] = mark
        scope.launch {
            delay(config.voteGraceMs)
            background("掉线宽限期后计票") {
                room.mutex.withLock {
                    // 期间重连过则标记已清除或换新，旧计时不能结束新的宽限期。
                    if (room.grace[index] !== mark) return@withLock
                    room.grace[index] = null
                    recount(room)
                }
            }
        }
    }

    private fun scheduleBot(room: Room, wait: Long = config.botDelayMs) {
        if (room.botPending) return
        val pending = room.nextBot() ?: return
        room.botPending = true
        scope.launch {
            delay(wait)
            room.mutex.withLock {
                room.botPending = false
                try {
                    val view = room.nextBot() ?: return@withLock
                    if (view.roundNo != pending.roundNo || view.decisionId != pending.decisionId ||
                        view.mySeat != pending.mySeat
                    ) {
                        scheduleBot(room)
                        return@withLock
                    }
                    val request = ClientMsg.Play(
                        UUID.randomUUID().toString(), view.roundNo, view.decisionId, Bot.choose(view),
                    )
                    change(room) { play(view.mySeat, request) }
                    room.botFailures = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 失败时没有新事件推动机器人，必须自己重新安排，否则轮到机器人时整桌停住。
                    room.botFailures++
                    log.error("机器人操作失败（第 ${room.botFailures} 次），稍后重试", e)
                    scheduleBot(room, botRetryDelay(room.botFailures))
                }
            }
        }
    }

    private fun botRetryDelay(failures: Int): Long =
        minOf(BOT_RETRY_BASE_MS shl minOf(failures - 1, 4), BOT_RETRY_MAX_MS)

    private suspend fun background(operation: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("${operation}失败", e)
        }
    }

    companion object {
        const val BOT_RETRY_BASE_MS = 1_000L
        const val BOT_RETRY_MAX_MS = 10_000L
    }
}
