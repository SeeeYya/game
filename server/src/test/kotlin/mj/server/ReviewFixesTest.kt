package mj.server

import io.ktor.client.plugins.websocket.webSocketSession
import mj.rules.api.Action
import mj.rules.api.ApplyResult
import mj.rules.api.Round
import mj.rules.api.RoundFactory
import mj.rules.api.RoundSetup
import mj.server.room.Bot
import mj.shared.ClientMsg
import mj.shared.ErrorCode
import mj.shared.RoomStatus
import mj.shared.RoomView
import mj.shared.ServerMsg
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** 代码审查（T8）发现的服务端问题的回归测试。 */
class ReviewFixesTest {
    /** 在指定座位的 apply 上注入若干次异常，模拟写库前的内部错误；其余行为与 FakeRounds 相同。 */
    private class FlakyRounds(val failures: AtomicInteger, val failSeat: (Int) -> Boolean) : RoundFactory {
        override fun start(setup: RoundSetup): Round = Flaky(FakeRounds.start(setup))
        override fun restore(snapshot: String): Round = Flaky(FakeRounds.restore(snapshot))
        override fun shuffledWall(seed: Long) = FakeRounds.shuffledWall(seed)

        inner class Flaky(private val inner: Round) : Round by inner {
            override fun apply(seat: Int, decisionId: Int, action: Action): ApplyResult {
                if (failSeat(seat) && failures.getAndDecrement() > 0) throw IllegalStateException("注入的内部错误")
                return inner.apply(seat, decisionId, action)
            }
        }
    }

    private suspend fun Socket.untilMyTurn(): RoomView {
        var view = room()
        while (view.round?.legal.isNullOrEmpty()) view = room()
        return view
    }

    @Test
    fun invalidTokenIsExplainedBeforeClose() = withDatabase { config ->
        serve(config) {
            val socket = http.webSocketSession("/ws?token=bogus")
            val error = assertIs<ServerMsg.Error>(socket.next())
            assertEquals(ErrorCode.INVALID_TOKEN, error.error.code)
        }
    }

    @Test
    fun internalErrorOnPlayIsAnsweredWithActionResult() = withDatabase { config ->
        val factory = FlakyRounds(AtomicInteger(1)) { it == 0 }
        serve(config, factory) {
            val socket = player()
            socket.create()
            socket.addBots(3)
            socket.sendMsg(ClientMsg.SetReady(true))
            val round = socket.untilMyTurn().round!!
            socket.sendMsg(ClientMsg.Play("boom", round.roundNo, round.decisionId, round.legal.first()))
            val failed = socket.expect<ServerMsg.ActionResult>()
            assertEquals("boom", failed.actionId)
            assertFalse(failed.ok)
            assertEquals(ErrorCode.INTERNAL, failed.error?.code)
            // 状态已回滚，用新的 actionId 重试同一决策可以成功。
            socket.sendMsg(ClientMsg.Play("retry", round.roundNo, round.decisionId, round.legal.first()))
            val retried = socket.expect<ServerMsg.ActionResult>()
            assertEquals("retry", retried.actionId)
            assertTrue(retried.ok)
        }
    }

    @Test
    fun botRetriesAfterFailureInsteadOfStallingTheTable() = withDatabase { config ->
        val failures = AtomicInteger(2)
        serve(config, FlakyRounds(failures) { it != 0 }) {
            val socket = player()
            socket.create()
            socket.addBots(3)
            socket.sendMsg(ClientMsg.SetReady(true))
            var view = socket.room()
            while (view.status == RoomStatus.PLAYING) {
                val round = view.round!!
                if (round.legal.isNotEmpty()) {
                    socket.sendMsg(ClientMsg.Play(UUID.randomUUID().toString(), round.roundNo, round.decisionId, Bot.choose(round)))
                    assertTrue(socket.expect<ServerMsg.ActionResult>().ok)
                }
                view = socket.room()
            }
            assertTrue(failures.get() < 0, "两次注入的机器人失败都应已发生")
            assertEquals(1, view.history.size)
        }
    }
}
