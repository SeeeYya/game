package mj.server

import mj.rules.api.Action
import mj.rules.api.HandScore
import mj.rules.api.Phase
import mj.rules.api.Round
import mj.rules.api.RoundFactory
import mj.rules.api.RoundSetup
import mj.rules.api.Suit
import mj.rules.api.Tiles
import mj.rules.api.WinRecord
import mj.shared.ClientMsg
import mj.shared.ErrorCode
import mj.shared.RoomStatus
import mj.shared.RoomView
import mj.shared.ServerMsg
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/** 胡牌后观看他人：校验资格，并把观看人数同步给全桌。 */
class WatchTest {
    /** 座位 0、1 视为已胡，其余行为与 FakeRounds 相同。 */
    private object WonRounds : RoundFactory by FakeRounds {
        override fun start(setup: RoundSetup): Round = Won(FakeRounds.start(setup))
        override fun restore(snapshot: String): Round = Won(FakeRounds.restore(snapshot))

        class Won(private val inner: Round) : Round by inner {
            override fun view(seat: Int) = inner.view(seat).let { view ->
                view.copy(seats = view.seats.map {
                    if (it.seat > 1) it else it.copy(won = WinRecord(it.seat, Tiles.parse("1w").single(), null, HandScore("平胡", emptyList(), 2), 1))
                })
            }
        }
    }

    private fun RoomView.watching() = seats.map { it?.watching }

    private suspend fun Socket.refused(seat: Int?) {
        sendMsg(ClientMsg.Watch(seat))
        while (true) {
            val msg = next()
            if (msg is ServerMsg.Error) return assertEquals(ErrorCode.BAD_REQUEST, msg.error.code)
        }
    }

    @Test
    fun watchersAreSharedAndClearedAfterRound() = withDatabase { config ->
        serve(config, WonRounds) {
            val auths = List(4) { account("玩家$it") }
            val sockets = auths.map { open(it) }.toMutableList()
            val room = sockets[0].create()
            for (n in 1..3) {
                sockets[n].sendMsg(ClientMsg.JoinRoom(room.roomId))
                for (k in 0..n) sockets[k].room()
            }
            for (n in 0..3) {
                sockets[n].sendMsg(ClientMsg.SetReady(true))
                sockets.forEach { it.room() }
            }

            suspend fun watch(from: Int, seat: Int?, expected: List<Int?>) {
                sockets[from].sendMsg(ClientMsg.Watch(seat))
                for (socket in sockets) assertEquals(expected, socket.room().watching())
            }
            watch(0, 2, listOf(2, null, null, null))
            watch(1, 2, listOf(2, 2, null, null))
            watch(0, 3, listOf(3, 2, null, null))
            watch(1, null, listOf(3, null, null, null))

            sockets[2].refused(3)
            sockets[0].refused(0)
            sockets[0].refused(4)
            // 对方已胡时不报错也不改变，下一条更新仍是原来的选择。
            sockets[0].sendMsg(ClientMsg.Watch(1))

            // 重连后仍记得正在看谁。
            sockets[0] = open(auths[0], room.roomId)
            var view = sockets[0].room()
            assertEquals(listOf(3, null, null, null), view.watching())

            while (view.status == RoomStatus.PLAYING) {
                val round = view.round!!
                val seat = round.waitingFor.first()
                val action = actionFor(round.phase, seat)
                sockets[seat].sendMsg(ClientMsg.Play(UUID.randomUUID().toString(), round.roundNo, round.decisionId, action))
                view = sockets[0].room()
            }
            assertEquals(RoomStatus.BETWEEN_ROUNDS, view.status)
            assertEquals(List(4) { null }, view.watching())
        }
    }

    private fun actionFor(phase: Phase, seat: Int) = when (phase) {
        Phase.DING_QUE -> Action.DingQue(Suit.WAN)
        else -> Action.Discard(Tiles.parse(listOf("1w", "2s", "3p", "1z")[seat]).single())
    }
}
