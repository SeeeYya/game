package mj.server.room

import kotlinx.serialization.Serializable
import mj.rules.api.RULE_VERSION
import mj.rules.api.RoundResult
import mj.rules.api.SEATS
import mj.shared.DissolveVote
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
) {
    val roundNo get() = seeds.size
    val finished get() = status == RoomStatus.FINISHED

    fun summary() = RoomSummary(id, status, seats.map { it?.player }, roundNo, totalRounds)

    fun seatOf(player: PlayerInfo) = seats.indexOfFirst { it?.player?.id == player.id }

    fun withSeat(index: Int, seat: RoomSeat?) = copy(seats = seats.toMutableList().apply { set(index, seat) })

    fun finish(): RoomState {
        val now = System.currentTimeMillis().takeIf { roundNo > 0 }
        return copy(
            status = RoomStatus.FINISHED, snapshot = null, dissolve = null,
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

    fun checkVote(): RoomState {
        val vote = dissolve ?: return this
        val online = seats.indices.filter { seats[it]?.online == true && seats[it]?.player?.isBot == false }
        return if (online.isNotEmpty() && online.all { vote.votes[it] == true }) finish() else this
    }
}
