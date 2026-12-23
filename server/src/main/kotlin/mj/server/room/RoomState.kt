package mj.server.room

import kotlinx.serialization.Serializable
import mj.rules.api.RULE_VERSION
import mj.rules.api.RoundResult
import mj.rules.api.SEATS
import mj.shared.DissolveVote
import mj.shared.ExtendVote
import mj.shared.MatchSummary
import mj.shared.PlayerInfo
import mj.shared.RoomSeat
import mj.shared.RoomStatus
import mj.shared.RoomSummary

@Serializable
internal data class RoomState(
    val id: String,
    val totalRounds: Int,
    val version: Long = 0,
    val status: RoomStatus = RoomStatus.WAITING,
    val seats: List<RoomSeat?> = List(SEATS) { null },
    val seeds: List<Long> = emptyList(),
    val snapshot: String? = null,
    val history: List<RoundResult> = emptyList(),
    val dissolve: DissolveVote? = null,
    val ruleVersion: String = RULE_VERSION,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val extend: ExtendVote? = null,
) {
    val roundNo get() = seeds.size
    val finished get() = status == RoomStatus.FINISHED

    /** 已打满总局数，只等延长投票的结果。 */
    val playedOut get() = status == RoomStatus.BETWEEN_ROUNDS && roundNo == totalRounds

    fun summary() = RoomSummary(id, status, seats.map { it?.player }, roundNo, totalRounds)

    fun seatOf(player: PlayerInfo) = seats.indexOfFirst { it?.player?.id == player.id }

    fun withSeat(index: Int, seat: RoomSeat?) = copy(seats = seats.toMutableList().apply { set(index, seat) })

    fun finish(): RoomState {
        val now = System.currentTimeMillis().takeIf { roundNo > 0 }
        return copy(
            status = RoomStatus.FINISHED, snapshot = null, dissolve = null, extend = null,
            startedAt = startedAt ?: now, endedAt = now,
        )
    }

    fun matchSummary(): MatchSummary? {
        val start = startedAt ?: return null
        // 中途解散只计入已结算的局。开局后阵容固定，保留四家原座次。
        return MatchSummary(
            roomId = id, startedAt = start, endedAt = endedAt, status = status,
            dissolved = finished && history.size < totalRounds,
            totalRounds = totalRounds, roundsPlayed = history.size,
            players = seats.map { it!!.player }, totals = seats.map { it!!.total },
        )
    }

    /** [inGrace] 判断座位是否仍在掉线宽限期内，期间与在线真人一样须表态。 */
    fun checkVote(inGrace: (Int) -> Boolean): RoomState {
        val humans = seats.indices.filter { seats[it]?.player?.isBot == false }
        val anyOnline = humans.any { seats[it]!!.online }
        val awaited = humans.filter { seats[it]!!.online || inGrace(it) }
        fun passed(votes: List<Boolean?>) = anyOnline && awaited.all { votes[it] == true }
        return when {
            dissolve != null && passed(dissolve.votes) -> finish()
            extend != null && passed(extend.votes) -> extended(extend.rounds)
            else -> this
        }
    }

    private fun extended(rounds: Int) = copy(
        totalRounds = totalRounds + rounds, extend = null,
        // 最后一局打完后才通过时，机器人尚未准备下一局。
        seats = if (!playedOut) seats else seats.map { it!!.copy(ready = it.player.isBot) },
    )
}
