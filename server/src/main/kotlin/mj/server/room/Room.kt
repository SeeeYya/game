package mj.server.room

import kotlinx.coroutines.sync.Mutex
import mj.rules.api.ApplyResult
import mj.rules.api.RoundEvent
import mj.rules.api.RoundFactory
import mj.rules.api.RoundSetup
import mj.rules.api.RoundView
import mj.rules.api.SEATS
import mj.rules.api.visibleTo
import mj.server.auth.RequestError
import mj.server.db.RecordedAction
import mj.server.db.RoomStore
import mj.shared.ApiError
import mj.shared.ClientMsg
import mj.shared.DissolveVote
import mj.shared.EXTEND_OPTIONS
import mj.shared.ErrorCode
import mj.shared.ExtendVote
import mj.shared.PlayerInfo
import mj.shared.RoomSeat
import mj.shared.RoomStatus
import mj.shared.RoomView
import mj.shared.ServerMsg
import java.security.SecureRandom

internal data class Change(
    val state: RoomState,
    val events: List<RoundEvent> = emptyList(),
    val action: RecordedAction? = null,
    val reason: String? = null,
)

/** 所有方法均在该房间的 mutex 内调用，直到提交、生成各家视图并入队完毕。 */
internal class Room(
    initial: RoomState,
    private val factory: RoundFactory,
    private val store: RoomStore,
    private val stopping: () -> Boolean,
) {
    val mutex = Mutex()
    var botPending = false
    var botFailures = 0

    /** 各座位当前的掉线宽限标记，不在宽限期内为 null。每次掉线换新标记，只放内存。 */
    val grace = arrayOfNulls<Any>(SEATS)
    var state = initial
        private set
    private var round = initial.snapshot?.let(factory::restore)
    private val random = SecureRandom()

    fun view(seat: Int, events: List<RoundEvent> = emptyList()): ServerMsg.RoomUpdate {
        val table = round?.view(seat)
        val view = RoomView(
            state.id, state.version, state.status, state.totalRounds, state.roundNo,
            state.seats, seat, table, state.history, state.dissolve,
            match = if (state.finished) state.matchSummary() else null,
            extend = state.extend,
        )
        return ServerMsg.RoomUpdate(view, if (table == null) events else events.map { it.visibleTo(table) })
    }

    fun commit(block: Room.() -> Change): Change {
        val change = try {
            val proposal = block()
            val next = if (proposal.state == state) state else proposal.state.copy(version = state.version + 1)
            if (!store.save(state, next, proposal.action)) return adminClosed()
            proposal.copy(state = next)
        } catch (failure: Throwable) {
            // apply 会原地改变 Round。写库失败时回到上次已提交的牌墙和决策状态。
            if (failure !is RequestError) round = state.snapshot?.let(factory::restore)
            throw failure
        }
        state = change.state
        if (state.finished || state.snapshot == null) round = null
        return change
    }

    fun adminClosed(): Change {
        // 关房时间由 CLI 事务确定，最终广播与战绩查询使用同一份快照。
        state = store.load(state.id)
        round = null
        return Change(state, reason = "管理员关闭房间")
    }

    fun presence(index: Int, online: Boolean): Change {
        val seat = state.seats[index]!!
        return Change(state.withSeat(index, seat.copy(online = online)))
    }

    fun join(player: PlayerInfo, requested: Int?): Change {
        if (state.status != RoomStatus.WAITING) throw RequestError(ErrorCode.GAME_IN_PROGRESS, "本场已开局")
        if (requested != null && requested !in 0 until SEATS) throw RequestError(ErrorCode.BAD_REQUEST, "座位无效")
        val index = requested ?: state.seats.indexOfFirst { it == null }
        if (index < 0) throw RequestError(ErrorCode.ROOM_FULL, "房间已满")
        if (state.seats[index] != null) throw RequestError(ErrorCode.SEAT_TAKEN, "座位已有人")
        return maybeStart(state.withSeat(index, RoomSeat(player, ready = player.isBot, online = true, total = 0)))
    }

    fun leave(index: Int): Change {
        // 累计分属于同一场的四位玩家，局间也保留原阵容。
        if (state.status != RoomStatus.WAITING) throw RequestError(ErrorCode.GAME_IN_PROGRESS, "本场已开局，请投票解散")
        val next = state.withSeat(index, null)
        val empty = next.seats.none { it != null && !it.player.isBot }
        return Change(if (empty) next.finish() else next, reason = "已离座")
    }

    fun ready(index: Int, ready: Boolean): Change {
        if (round != null) throw RequestError(ErrorCode.GAME_IN_PROGRESS, "本局进行中")
        if (state.playedOut) throw RequestError(ErrorCode.BAD_REQUEST, "延长投票尚未结束")
        return maybeStart(state.withSeat(index, state.seats[index]!!.copy(ready = ready)))
    }

    private fun maybeStart(next: RoomState): Change {
        if (!next.seats.all { it?.ready == true }) return Change(next)
        val seed = random.nextLong()
        val dealer = next.history.lastOrNull()?.nextDealer ?: random.nextInt(SEATS)
        val setup = RoundSetup(next.roundNo + 1, dealer, factory.shuffledWall(seed), next.ruleVersion)
        val started = factory.start(setup)
        round = started
        return Change(
            next.copy(
                status = RoomStatus.PLAYING, seeds = next.seeds + seed, snapshot = started.snapshot(),
                startedAt = next.startedAt ?: System.currentTimeMillis(),
                seats = next.seats.map { it!!.copy(ready = false) },
            ),
            listOf(RoundEvent.Dealt(dealer)),
        )
    }

    fun vote(index: Int, agree: Boolean): Change {
        if (state.status == RoomStatus.WAITING || (!agree && state.dissolve == null)) {
            throw RequestError(ErrorCode.BAD_REQUEST, "当前不能投票")
        }
        if (!agree) return Change(state.copy(dissolve = null))
        val vote = state.dissolve ?: DissolveVote(index, List(SEATS) { null })
        val votes = vote.votes.toMutableList().apply { set(index, true) }
        return voteResult(state.copy(dissolve = vote.copy(votes = votes)))
    }

    fun voteExtend(index: Int, rounds: Int, agree: Boolean): Change {
        val current = state.extend
        if (state.status == RoomStatus.WAITING || (!agree && current == null)) {
            throw RequestError(ErrorCode.BAD_REQUEST, "当前不能投票")
        }
        if (rounds !in EXTEND_OPTIONS) throw RequestError(ErrorCode.BAD_REQUEST, "延长局数只能为 8 或 16")
        if (current != null && current.rounds != rounds) {
            throw RequestError(ErrorCode.BAD_REQUEST, "已有延长 ${current.rounds} 局的投票")
        }
        if (!agree) return Change(if (state.playedOut) state.finish() else state.copy(extend = null))
        val vote = current ?: ExtendVote(index, rounds, List(SEATS) { null })
        val votes = vote.votes.toMutableList().apply { set(index, true) }
        return voteResult(state.copy(extend = vote.copy(votes = votes)))
    }

    /** 宽限期结束或有人重连后，按现有表态重新计票。 */
    fun recount() = voteResult(state)

    private fun voteResult(next: RoomState): Change {
        // 停服期间只记录表态，重启后有人重连时再计票。
        val checked = if (stopping()) next else next.checkVote { grace[it] != null }
        return Change(checked, reason = if (checked.finished) "投票解散" else null)
    }

    fun play(index: Int, request: ClientMsg.Play): Change {
        val player = state.seats[index]!!.player
        fun record(error: ApiError?) =
            RecordedAction(player.id, ServerMsg.ActionResult(request.actionId, error == null, error))
        fun reject(code: ErrorCode, message: String) = Change(state, action = record(ApiError(code, message)))
        if (request.roundNo != state.roundNo) return reject(ErrorCode.STALE_DECISION, "局数已过期")
        val current = round ?: return reject(ErrorCode.ROUND_FINISHED, "当前没有进行中的牌局")
        return when (val result = current.apply(index, request.decisionId, request.action)) {
            is ApplyResult.Rejected -> reject(ErrorCode.valueOf(result.code.name), result.message)
            is ApplyResult.Ok -> {
                val ended = current.result
                val next = if (ended == null) {
                    state.copy(snapshot = current.snapshot())
                } else {
                    val final = state.roundNo == state.totalRounds
                    val settled = state.copy(
                        status = RoomStatus.BETWEEN_ROUNDS,
                        history = state.history + ended,
                        snapshot = null,
                        dissolve = null,
                        seats = state.seats.mapIndexed { seat, member ->
                            member!!.copy(
                                total = member.total + ended.net[seat], ready = !final && member.player.isBot, watching = null,
                            )
                        },
                    )
                    // 延长投票未表决完时先不结束，由投票结果决定续局或结束。
                    if (final && settled.extend == null) settled.finish() else settled
                }
                Change(next, result.events, record(null))
            }
        }
    }

    fun watch(index: Int, seat: Int?): Change {
        if (seat != null && (seat !in 0 until SEATS || seat == index)) throw RequestError(ErrorCode.BAD_REQUEST, "座位无效")
        val seats = round?.view(index)?.seats ?: return Change(state)
        if (seats[index].won == null) throw RequestError(ErrorCode.BAD_REQUEST, "胡牌后才能观看")
        // 选择送达时对方可能刚好胡牌，客户端随后会自动换人，不必报错。
        if (seat != null && seats[seat].won != null) return Change(state)
        return Change(state.withSeat(index, state.seats[index]!!.copy(watching = seat)))
    }

    fun nextBot(): RoundView? {
        val current = round ?: return null
        for ((index, seat) in state.seats.withIndex()) {
            if (seat?.player?.isBot != true) continue
            val view = current.view(index)
            if (view.legal.isNotEmpty()) return view
        }
        return null
    }
}
