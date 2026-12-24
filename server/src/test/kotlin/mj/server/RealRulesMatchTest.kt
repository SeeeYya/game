package mj.server

import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import mj.rules.api.Phase
import mj.rules.api.RoundEvent
import mj.rules.game.LinshuiRounds
import mj.rules.scoring.LinshuiScoring
import mj.server.room.Bot
import mj.shared.ClientMsg
import mj.shared.MatchDetail
import mj.shared.RoomStatus
import mj.shared.RoomView
import mj.shared.ServerMsg
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 用真实规则引擎（T1 + T2）跑完整场，验证服务端与规则的集成。 */
class RealRulesMatchTest {
    private val rules = LinshuiRounds(LinshuiScoring)

    private suspend fun Socket.playRound(): RoomView {
        sendMsg(ClientMsg.SetReady(true))
        // 本人胡牌或局末之前，快照和事件都不能带出计番与收付。
        suspend fun update(): RoomView {
            val update = expect<ServerMsg.RoomUpdate>()
            val round = update.room.round ?: return update.room
            val wins = round.seats.mapNotNull { it.won } + update.events.filterIsInstance<RoundEvent.Won>().flatMap { it.wins }
            assertEquals(round.seats[0].won == null, round.scoresHidden)
            assertTrue(wins.all { it.scoreHidden == round.scoresHidden })
            if (round.scoresHidden) assertTrue(round.payments.isEmpty())
            for (seat in 1..3) assertEquals(round.scoresHidden, round.seats[seat].hand == null)
            return update.room
        }
        var previous = update()
        while (previous.status == RoomStatus.PLAYING) {
            val round = previous.round!!
            assertEquals(0, round.mySeat)
            if (round.phase == Phase.PLAYING) {
                assertTrue(round.myHand.size + round.seats[0].melds.size * 3 in 13..14 || round.seats[0].won != null)
            }
            if (round.legal.isNotEmpty()) {
                sendMsg(ClientMsg.Play(UUID.randomUUID().toString(), round.roundNo, round.decisionId, Bot.choose(round)))
                assertTrue(expect<ServerMsg.ActionResult>().ok)
            }
            previous = update()
        }
        return previous
    }

    @Test
    fun eightRoundsAgainstThreeBots() = withDatabase { config ->
        serve(config, rules) {
            val auth = account()
            val socket = open(auth)
            socket.create(8)
            socket.addBots(3)
            var last: RoomView? = null
            for (n in 1..8) {
                val view = socket.playRound()
                assertEquals(n, view.history.size)
                val result = view.history.last()
                assertEquals(0, result.net.sum())
                assertEquals(4, result.hands.size)
                // 每笔收付都能对上本局净分。
                val fromPayments = IntArray(4)
                result.payments.forEach { fromPayments[it.from] -= it.amount; fromPayments[it.to] += it.amount }
                assertEquals(result.net, fromPayments.toList())
                last = view
            }
            assertEquals(RoomStatus.FINISHED, last!!.status)
            val detail = http.get("/api/matches/${last.roomId}") { bearerAuth(auth.token) }.body<MatchDetail>()
            assertEquals(last.match, detail.summary)
            assertEquals(last.history, detail.rounds)
            val wins = last.history.flatMap { it.wins }
            println("real rules: ${wins.size} wins, patterns=${wins.map { it.score.pattern + " " + it.score.total }}, chaJiao rounds=${last.history.count { it.chaJiao.isNotEmpty() }}")
            assertTrue(wins.isNotEmpty())
            assertTrue(wins.all { w -> w.score.items.sumOf { it.fan } == w.score.total })
            for (seat in 0..3) assertEquals(last.history.sumOf { it.net[seat] }, last.seats[seat]!!.total)
            assertEquals(0, last.seats.sumOf { it!!.total })
        }
    }

    /** 与安装包相同的客户端走真实网络：连续压缩的牌桌逐条解得开，中途重连后重新开始压缩。 */
    @Test
    fun compressedMatchSurvivesReconnect() = withDatabase { config ->
        serveNetty(config, rules) {
            fun Socket.assertCompressed() = assertEquals(
                "permessage-deflate; client_no_context_takeover",
                call.response.headers["Sec-WebSocket-Extensions"]?.trim(),
            )
            val auth = account()
            val first = open(auth)
            first.assertCompressed()
            val room = first.create(4)
            first.addBots(3)
            repeat(2) { assertEquals(it + 1, first.playRound().history.size) }

            val second = open(auth, room.roomId)
            second.assertCompressed()
            assertEquals(2, second.room().history.size)
            repeat(2) { assertEquals(it + 3, second.playRound().history.size) }
        }
    }
}
