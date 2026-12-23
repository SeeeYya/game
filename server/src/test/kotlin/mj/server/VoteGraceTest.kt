package mj.server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mj.server.db.Database
import mj.server.db.RoomStore
import mj.server.room.RoomManager
import mj.server.room.RoomState
import mj.server.ws.Client
import mj.shared.ClientMsg
import mj.shared.ExtendVote
import mj.shared.MjJson
import mj.shared.PlayerInfo
import mj.shared.RoomSeat
import mj.shared.RoomStatus
import mj.shared.ServerMsg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 掉线宽限期与投票计票。直接驱动 RoomManager 并使用虚拟时钟，掉线顺序和时间都由测试控制。 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoteGraceTest {
    private val dissolve = ClientMsg.VoteDissolve(true)
    private val extend = ClientMsg.VoteExtend(8, true)

    private inner class Table(val test: TestScope, val config: Config, val store: RoomStore) {
        val clients = List(4) { Client(PlayerInfo("p$it", "玩家$it", it)) {} }
        lateinit var scope: CoroutineScope
        lateinit var manager: RoomManager
        val state: RoomState get() = store.load(ID)

        /** 从库中恢复，等同于服务端启动。 */
        fun start() {
            scope = test.backgroundScope + Job()
            manager = RoomManager(config, store, FakeRounds, scope)
        }

        suspend fun connect(seat: Int) = manager.connect(clients[seat])
        suspend fun drop(seat: Int) = manager.disconnect(clients[seat])
        suspend fun send(seat: Int, msg: ClientMsg) = manager.receive(clients[seat], msg)

        fun advance(millis: Long) {
            test.advanceTimeBy(millis)
            test.runCurrent()
        }

        fun assertPending(vararg agreed: Int) {
            val now = state
            assertEquals(RoomStatus.PLAYING, now.status)
            assertEquals(4, now.totalRounds)
            assertEquals(List(4) { if (it in agreed) true else null }, now.dissolve?.votes ?: now.extend?.votes)
        }

        fun assertPassed(vote: ClientMsg) {
            val now = state
            if (vote == dissolve) assertEquals(RoomStatus.FINISHED, now.status) else assertEquals(12, now.totalRounds)
            assertNull(now.dissolve)
            assertNull(now.extend)
        }
    }

    /** 真人占前几个座位，其余为不行动的机器人。已开局且真人均在线。 */
    private fun table(humans: Int, block: suspend Table.(ClientMsg) -> Unit) {
        for (vote in listOf(dissolve, extend)) withDatabase { base ->
            Database(base.db).use { db ->
                runTest {
                    val table = Table(this, base.copy(botDelayMs = Long.MAX_VALUE, voteGraceMs = GRACE), RoomStore(db))
                    val seats = List(4) {
                        val player = if (it < humans) table.clients[it].player else PlayerInfo("b$it", "机器人", 0, true)
                        RoomSeat(player, ready = player.isBot, online = true, total = 0)
                    }
                    table.store.insert(RoomState(ID, 4, version = 1, seats = seats))
                    table.start()
                    repeat(humans) { table.connect(it) }
                    repeat(humans) { table.send(it, ClientMsg.SetReady(true)) }
                    assertEquals(RoomStatus.PLAYING, table.state.status)
                    table.block(vote)
                    table.scope.cancel()
                }
            }
        }
    }

    @Test
    fun undecidedPlayerIsAwaitedUntilGraceEnds() = table(3) { vote ->
        send(0, vote)
        drop(1)
        assertPending(0)
        // 宽限期内其他人再同意也不能绕过掉线者。
        send(2, vote)
        assertPending(0, 2)
        advance(GRACE - 1)
        assertPending(0, 2)
        advance(1)
        assertPassed(vote)
    }

    @Test
    fun returningPlayerIsStillAsked() = table(2) { vote ->
        send(0, vote)
        drop(1)
        advance(GRACE / 2)
        connect(1)
        advance(GRACE * 2)
        assertPending(0)
        send(1, vote)
        assertPassed(vote)
    }

    @Test
    fun droppingAgainRestartsGrace() = table(2) { vote ->
        send(0, vote)
        drop(1)
        advance(GRACE - 1)
        connect(1)
        drop(1)
        // 第一次掉线的计时在此到期。
        advance(1)
        assertPending(0)
        advance(GRACE - 2)
        assertPending(0)
        advance(1)
        assertPassed(vote)
    }

    @Test
    fun nobodyOnlineNeverPassesAndReturningVoterSettlesIt() = table(2) { vote ->
        send(0, vote)
        drop(1)
        drop(0)
        advance(GRACE * 2)
        assertPending(0)
        while (clients[0].outbound.tryReceive().isSuccess) Unit
        connect(0)
        assertPassed(vote)
        val received = generateSequence { clients[0].outbound.tryReceive().getOrNull() }
            .map { MjJson.decodeFromString<ServerMsg>(it) }.toList()
        assertEquals(ID, (received.first() as ServerMsg.Welcome).roomId)
        val last = received.filterIsInstance<ServerMsg.RoomUpdate>().last().room
        if (vote == dissolve) {
            assertEquals(RoomStatus.FINISHED, last.status)
            assertTrue(received.any { it is ServerMsg.LeftRoom })
        } else {
            assertEquals(12, last.totalRounds)
        }
    }

    @Test
    fun graceExpiryCountsTheCurrentVoteOnly() = table(3) { vote ->
        send(0, vote)
        drop(1)
        send(2, if (vote == dissolve) ClientMsg.VoteDissolve(false) else ClientMsg.VoteExtend(8, false))
        assertNull(state.dissolve)
        assertNull(state.extend)
        val other = if (vote == dissolve) extend else dissolve
        send(2, other)
        // 到期后不再等 1 号，但 0 号在线且未对新投票表态。
        advance(GRACE)
        assertPending(2)
        send(0, other)
        assertPassed(other)
    }

    @Test
    fun graceExpiryIgnoresClosedRoom() = table(2) { vote ->
        send(0, vote)
        drop(1)
        store.closeRoom(ID)
        val closed = state
        advance(GRACE * 2)
        assertEquals(closed, state)
    }

    @Test
    fun stoppingNeverPassesAndRestartRenewsGrace() = table(2) { vote ->
        send(0, vote)
        drop(1)
        advance(GRACE - 1)
        scope.cancel()
        advance(GRACE)
        drop(0)
        assertPending(0)

        start()
        connect(0)
        advance(GRACE - 1)
        assertPending(0)
        advance(1)
        assertPassed(vote)
    }

    @Test
    fun voteReceivedWhileStoppingIsCountedAfterRestart() = table(2) { vote ->
        send(0, vote)
        scope.cancel()
        send(1, vote)
        assertPending(0, 1)
        start()
        assertPending(0, 1)
        connect(0)
        assertPassed(vote)
    }

    @Test
    fun playedOutMatchIsNotHeldForeverByAbsentPlayer() = withDatabase { config ->
        Database(config.db).use { db ->
            runTest {
                val table = Table(this, config.copy(voteGraceMs = GRACE), RoomStore(db))
                val seats = List(4) {
                    RoomSeat(PlayerInfo("p$it", "玩家$it", 0, isBot = it > 1), ready = false, online = true, total = 0)
                }
                val votes = ExtendVote(0, 8, listOf(true, null, null, null))
                table.store.insert(
                    RoomState(ID, 4, 1, RoomStatus.BETWEEN_ROUNDS, seats, seeds = List(4) { 0L }, extend = votes),
                )
                table.start()
                table.connect(0)
                table.advance(GRACE - 1)
                assertTrue(table.state.playedOut)
                assertNotNull(table.state.extend)
                table.advance(1)
                assertEquals(12, table.state.totalRounds)
                assertNull(table.state.extend)
                table.scope.cancel()
            }
        }
    }

    private companion object {
        const val ID = "123456"
        const val GRACE = 60_000L
    }
}
