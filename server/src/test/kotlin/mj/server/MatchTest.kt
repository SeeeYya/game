package mj.server

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import mj.server.db.Database
import mj.server.db.RoomStore
import mj.server.db.query
import mj.server.room.Bot
import mj.shared.AuthResponse
import mj.shared.ClientMsg
import mj.shared.MjJson
import mj.shared.RoomStatus
import mj.shared.RoomView
import mj.shared.ServerMsg
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MatchTest {
    private suspend fun Socket.playRound(): RoomView {
        sendMsg(ClientMsg.SetReady(true))
        var previous = room()
        while (previous.status == RoomStatus.PLAYING) {
            val round = previous.round!!
            if (previous.history.isNotEmpty()) assertEquals(previous.history.last().nextDealer, round.dealer)
            if (round.legal.isNotEmpty()) {
                val play = ClientMsg.Play(UUID.randomUUID().toString(), round.roundNo, round.decisionId, Bot.choose(round))
                sendMsg(play)
                assertTrue(expect<ServerMsg.ActionResult>().ok)
            }
            val next = room()
            assertTrue(next.version > previous.version)
            previous = next
        }
        return previous
    }

    @Test
    fun fourRoundsWithThreeBots() = withDatabase { config ->
        serve(config) {
            val socket = player()
            val id = socket.create().roomId
            socket.addBots(3)
            assertEquals(1, socket.expect<ServerMsg.Lobby>().lobby.onlineCount)
            for (n in 1..4) {
                val view = socket.playRound()
                assertEquals(n, view.history.size)
                assertEquals(if (n < 4) RoomStatus.BETWEEN_ROUNDS else RoomStatus.FINISHED, view.status)
                assertTrue(view.history.all { it.net.sum() == 0 })
                for (seat in 0..3) assertEquals(view.history.sumOf { it.net[seat] }, view.seats[seat]!!.total)
            }
            assertNotEquals(id, socket.create().roomId)
        }
        Database(config.db).use { db ->
            val results = db.read {
                query("SELECT json FROM round_results ORDER BY round_no") {
                    MjJson.decodeFromString<mj.rules.api.RoundResult>(it.getString(1))
                }
            }
            assertEquals(listOf(1, 2, 3, 4), results.map { it.roundNo })
            assertTrue(results.all { it.net.sum() == 0 })
        }
    }

    @Test
    fun twoTablesPlayInParallelWhileThirdChangesSeats() = withDatabase { config ->
        serve(config) {
            val tables = List(2) { player() }
            val ids = tables.map { socket -> socket.create(8).roomId.also { socket.addBots(3) } }
            val third = player()
            val visitor = player()
            val waiting = third.create().roomId
            coroutineScope {
                val games = tables.mapIndexed { index, socket ->
                    async {
                        repeat(8) { round ->
                            val view = socket.playRound()
                            assertEquals(ids[index], view.roomId)
                            assertEquals(round + 1, view.history.size)
                            assertEquals(0, view.seats.sumOf { it!!.total })
                            assertEquals(view.history.sumOf { it.net[0] }, view.seats[0]!!.total)
                        }
                    }
                }
                repeat(5) {
                    visitor.sendMsg(ClientMsg.JoinRoom(waiting, 1))
                    assertEquals(waiting, visitor.room().roomId)
                    visitor.sendMsg(ClientMsg.LeaveRoom)
                    assertEquals(waiting, visitor.expect<ServerMsg.LeftRoom>().roomId)
                }
                games.awaitAll()
            }
        }
    }

    @Test
    fun resumeAfterCommitWithHistoryAndDeduplication() = withDatabase { config ->
        lateinit var auth: AuthResponse
        lateinit var before: RoomView
        lateinit var action: ClientMsg.Play
        lateinit var ack: ServerMsg.ActionResult
        serve(config) {
            auth = account()
            val socket = open(auth)
            socket.create()
            socket.addBots(3)
            assertEquals(1, socket.playRound().history.size)
            socket.sendMsg(ClientMsg.SetReady(true))
            val started = socket.room().round!!
            action = ClientMsg.Play("restore", 2, started.decisionId, Bot.choose(started))
            socket.sendMsg(action)
            ack = socket.expect()
            assertTrue(ack.ok)
            do {
                before = socket.room()
            } while (before.round!!.waitingFor != listOf(0))
        }
        serve(config) {
            val socket = open(auth, before.roomId)
            val restored = socket.room()
            assertTrue(restored.version > before.version)
            assertEquals(before.copy(version = restored.version), restored)
            socket.sendMsg(action)
            assertEquals(ack, socket.expect())
            val round = restored.round!!
            socket.sendMsg(ClientMsg.Play("continued", 2, round.decisionId, Bot.choose(round)))
            assertTrue(socket.expect<ServerMsg.ActionResult>().ok)
            var next = socket.room()
            while (next.status == RoomStatus.PLAYING) next = socket.room()
            assertEquals(2, next.history.size)
            socket.sendMsg(ClientMsg.VoteDissolve(true))
            assertEquals(before.roomId, socket.expect<ServerMsg.LeftRoom>().roomId)
        }
        Database(config.db).use { db ->
            assertTrue(RoomStore(db).activeRooms().isEmpty())
            assertEquals(2, db.read { query("SELECT count(*) FROM round_results") { it.getInt(1) }.single() })
        }
    }
}
