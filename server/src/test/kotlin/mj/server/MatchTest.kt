package mj.server

import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.websocket.close
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import mj.server.db.Database
import mj.server.db.RoomStore
import mj.server.db.query
import mj.server.db.update
import mj.server.room.Bot
import mj.shared.ApiError
import mj.shared.AuthResponse
import mj.shared.ClientMsg
import mj.shared.ErrorCode
import mj.shared.ExtendVote
import mj.shared.MatchDetail
import mj.shared.MatchSummary
import mj.shared.MjJson
import mj.shared.RoomStatus
import mj.shared.RoomView
import mj.shared.ServerMsg
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MatchTest {
    private suspend fun TestServer.matches(auth: AuthResponse): List<MatchSummary> =
        http.get("/api/matches") { bearerAuth(auth.token) }.body()

    private suspend fun TestServer.detail(auth: AuthResponse, id: String): MatchDetail =
        http.get("/api/matches/$id") { bearerAuth(auth.token) }.body()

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
    fun historyTracksFullAndDissolvedMatchesAcrossRestarts() = withDatabase { config ->
        lateinit var auth: AuthResponse
        lateinit var full: RoomView
        lateinit var dissolved: RoomView
        serve(config) {
            auth = account()
            val socket = open(auth)
            val first = socket.create()
            socket.addBots(3)
            assertTrue(matches(auth).isEmpty())
            repeat(4) { index ->
                full = socket.playRound()
                val match = matches(auth).single()
                assertEquals(first.roomId, match.roomId)
                assertEquals(index + 1, match.roundsPlayed)
                assertEquals(4, match.totalRounds)
                assertEquals(full.status, match.status)
                assertEquals(full.seats.map { it!!.player }, match.players)
                assertEquals((0..3).map { seat -> full.history.sumOf { it.net[seat] } }, match.totals)
                assertFalse(match.dissolved)
                assertEquals(MatchDetail(match, full.history), detail(auth, first.roomId))
                if (index < 3) {
                    assertNull(match.endedAt)
                    assertNull(full.match)
                } else {
                    assertEquals(match, full.match)
                    assertTrue(assertNotNull(match.endedAt) >= match.startedAt)
                }
            }
            val second = socket.create(8)
            socket.addBots(3)
            val settled = socket.playRound()
            val between = matches(auth).first()
            socket.sendMsg(ClientMsg.SetReady(true))
            assertEquals(RoomStatus.PLAYING, socket.room().status)
            val playing = detail(auth, second.roomId)
            assertEquals(between.copy(status = RoomStatus.PLAYING), playing.summary)
            assertEquals(settled.history, playing.rounds)
            socket.sendMsg(ClientMsg.VoteDissolve(true))
            do {
                dissolved = socket.room()
            } while (dissolved.status != RoomStatus.FINISHED)
            val match = assertNotNull(dissolved.match)
            assertTrue(match.dissolved)
            assertEquals(1, match.roundsPlayed)
            assertEquals(8, match.totalRounds)
            assertEquals(between.startedAt, match.startedAt)
            assertTrue(assertNotNull(match.endedAt) >= match.startedAt)
            assertEquals(settled.history.single().net, match.totals)
            assertEquals(second.roomId, socket.expect<ServerMsg.LeftRoom>().roomId)
        }
        serve(config) {
            assertEquals(listOf(dissolved.match, full.match), matches(auth))
            for (view in listOf(full, dissolved)) {
                assertEquals(MatchDetail(view.match!!, view.history), detail(auth, view.roomId))
            }
        }
    }

    @Test
    fun bothEndpointsRequireBearerAndOnlyShowParticipantsIncludingAdminClosure() = withDatabase { config ->
        serve(config.copy(botDelayMs = 60_000)) {
            val host = account()
            val guest = account()
            val outsider = account()
            val owner = open(host)
            val visitor = open(guest)
            val id = owner.create().roomId
            val path = "/api/matches/$id"
            assertEquals(HttpStatusCode.NotFound, http.get(path) { bearerAuth(host.token) }.status)
            visitor.sendMsg(ClientMsg.JoinRoom(id, 3))
            visitor.room()
            owner.room()
            owner.addBots(2)
            owner.sendMsg(ClientMsg.SetReady(true))
            owner.room()
            visitor.sendMsg(ClientMsg.SetReady(true))
            assertEquals(RoomStatus.PLAYING, owner.room().status)
            val started = matches(host).single()
            assertEquals(guest.player, started.players[3])
            assertEquals(started, matches(guest).single())
            assertEquals(MatchDetail(started, emptyList()), detail(guest, id))
            assertTrue(matches(outsider).isEmpty())
            val hidden = http.get(path) { bearerAuth(outsider.token) }
            assertEquals(HttpStatusCode.NotFound, hidden.status)
            assertEquals(ErrorCode.ROOM_NOT_FOUND, hidden.body<ApiError>().code)
            for (url in listOf("/api/matches", path)) {
                for (value in listOf(null, "Bearer invalid", "Basic ${host.token}", host.token)) {
                    val response = http.get(url) { if (value != null) header(HttpHeaders.Authorization, value) }
                    assertEquals(HttpStatusCode.Unauthorized, response.status)
                    assertEquals(ErrorCode.INVALID_TOKEN, response.body<ApiError>().code)
                }
            }
            Database(config.db).use { RoomStore(it).closeRoom(id) }
            val closed = assertNotNull(owner.room().match)
            assertTrue(closed.dissolved)
            assertEquals(RoomStatus.FINISHED, closed.status)
            assertEquals(started.startedAt, closed.startedAt)
            assertNotNull(closed.endedAt)
            assertEquals(closed, detail(guest, id).summary)
            assertEquals(closed, matches(host).single())
        }
    }

    @Test
    fun existingDatabaseResumesMatchWithoutLosingSettledRounds() = withDatabase { config ->
        lateinit var auth: AuthResponse
        lateinit var before: RoomView
        serve(config) {
            auth = account()
            val socket = open(auth)
            socket.create()
            socket.addBots(3)
            before = socket.playRound()
        }
        // 还原为 T3 的数据库结构和快照格式，保留原有账号、座位及逐局结算。
        Database(config.db).use { db ->
            db.transaction {
                update("DROP TABLE match_players")
                update("DROP TABLE matches")
                update("UPDATE rooms SET json = json_remove(json, '$.startedAt', '$.endedAt')")
            }
        }
        serve(config) {
            val restored = detail(auth, before.roomId)
            assertEquals(before.history, restored.rounds)
            assertEquals(RoomStatus.BETWEEN_ROUNDS, restored.summary.status)
            assertEquals(before.history.single().net, restored.summary.totals)
            val socket = open(auth, before.roomId)
            assertEquals(before.history, socket.room().history)
            val next = socket.playRound()
            val match = matches(auth).single()
            assertEquals(restored.summary.startedAt, match.startedAt)
            assertEquals(2, match.roundsPlayed)
            assertEquals(MatchDetail(match, next.history), detail(auth, before.roomId))
        }
    }

    @Test
    fun onlyLatestFiftyListedButOlderDetailStillAvailable() = withDatabase { config ->
        serve(config.copy(botDelayMs = 60_000)) {
            val auth = account()
            val socket = open(auth)
            val ids = List(51) {
                val id = socket.create().roomId
                socket.addBots(3)
                socket.sendMsg(ClientMsg.SetReady(true))
                assertEquals(RoomStatus.PLAYING, socket.room().status)
                socket.sendMsg(ClientMsg.VoteDissolve(true))
                assertEquals(id, socket.expect<ServerMsg.LeftRoom>().roomId)
                id
            }
            assertEquals(ids.reversed().take(50), matches(auth).map { it.roomId })
            val oldest = detail(auth, ids.first())
            assertTrue(oldest.rounds.isEmpty())
            assertEquals(0, oldest.summary.roundsPlayed)
            assertTrue(oldest.summary.dissolved)
        }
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
            } while (before.round!!.legal.isEmpty())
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

    @Test
    fun extendVoteNeedsEveryOnlinePlayerAndUpdatesHistory() = withDatabase { config ->
        serve(config.copy(botDelayMs = 60_000, voteGraceMs = 50)) {
            val host = account()
            val owner = open(host)
            val visitor = player()
            val id = owner.create().roomId
            visitor.sendMsg(ClientMsg.JoinRoom(id))
            visitor.room()
            owner.room()
            owner.addBots(2)
            repeat(2) { visitor.room() }
            owner.sendMsg(ClientMsg.VoteExtend(8, true))
            assertEquals(ErrorCode.BAD_REQUEST, owner.expectError())
            for (socket in listOf(owner, visitor)) {
                socket.sendMsg(ClientMsg.SetReady(true))
                owner.room()
                visitor.room()
            }
            for (msg in listOf(ClientMsg.VoteExtend(4, true), ClientMsg.VoteExtend(8, false))) {
                owner.sendMsg(msg)
                assertEquals(ErrorCode.BAD_REQUEST, owner.expectError())
            }
            owner.sendMsg(ClientMsg.VoteExtend(8, true))
            val asked = visitor.room()
            assertEquals(ExtendVote(0, 8, listOf(true, null, null, null)), asked.extend)
            assertEquals(4, asked.totalRounds)
            // 同时发起的另一种局数不能算作同意。
            visitor.sendMsg(ClientMsg.VoteExtend(16, true))
            assertEquals(ErrorCode.BAD_REQUEST, visitor.expectError())
            visitor.sendMsg(ClientMsg.VoteExtend(8, false))
            val refused = visitor.room()
            assertNull(refused.extend)
            assertEquals(4, refused.totalRounds)
            owner.sendMsg(ClientMsg.VoteExtend(16, true))
            visitor.room()
            visitor.sendMsg(ClientMsg.VoteExtend(16, true))
            val extended = visitor.room()
            assertNull(extended.extend)
            assertEquals(20, extended.totalRounds)
            assertEquals(RoomStatus.PLAYING, extended.status)
            assertEquals(20, matches(host).single().totalRounds)
            // 未表态的人离线超过宽限期后，其余在线者已全部同意即通过。
            owner.sendMsg(ClientMsg.VoteExtend(8, true))
            visitor.room()
            visitor.close()
            var last = owner.room()
            while (last.totalRounds < 28) last = owner.room()
            assertFalse(last.seats[1]!!.online)
            assertNull(last.extend)
        }
    }

    @Test
    fun pendingExtendVoteHoldsTheMatchAfterTheLastRound() = withDatabase { config ->
        for (agree in listOf(true, false)) {
            lateinit var auths: List<AuthResponse>
            lateinit var id: String
            serve(config) {
                auths = List(2) { account() }
                val (owner, visitor) = auths.map { open(it) }
                id = owner.create().roomId
                visitor.sendMsg(ClientMsg.JoinRoom(id))
                owner.sendMsg(ClientMsg.AddBot())
                owner.sendMsg(ClientMsg.AddBot())
                playUntil(owner, visitor) { it.roundNo == 4 && it.status == RoomStatus.PLAYING }
                owner.sendMsg(ClientMsg.VoteExtend(8, true))
                val held = playUntil(owner, visitor) { it.history.size == 4 }
                assertEquals(RoomStatus.BETWEEN_ROUNDS, held.status)
                assertEquals(8, held.extend?.rounds)
                assertNull(held.match)
                owner.sendMsg(ClientMsg.SetReady(true))
                assertEquals(ErrorCode.BAD_REQUEST, owner.expectError())
            }
            // 等待表决期间重启服务端，投票仍在。
            serve(config) {
                val (owner, visitor) = auths.map { open(it, id) }
                assertEquals(8, visitor.room().extend?.rounds)
                visitor.sendMsg(ClientMsg.VoteExtend(8, agree))
                var view = owner.room()
                while (view.extend != null) view = owner.room()
                val match = matches(auths[0]).single()
                if (agree) {
                    assertEquals(RoomStatus.BETWEEN_ROUNDS, view.status)
                    assertEquals(12, match.totalRounds)
                    val next = playUntil(owner, visitor) { it.history.size == 5 }
                    assertEquals(RoomStatus.BETWEEN_ROUNDS, next.status)
                    assertEquals(12, next.totalRounds)
                } else {
                    assertEquals(RoomStatus.FINISHED, view.status)
                    assertEquals(match, view.match)
                    assertFalse(match.dissolved)
                    assertNotNull(match.endedAt)
                    assertEquals(4, match.totalRounds)
                    owner.create()
                }
            }
        }
    }

    private suspend fun Socket.expectError(): ErrorCode {
        while (true) (next() as? ServerMsg.Error)?.let { return it.error.code }
    }

    /** 两名真人各自按机器人策略行动并在局间准备，直到 first 看到满足条件的房间状态。 */
    private suspend fun playUntil(first: Socket, second: Socket, done: (RoomView) -> Boolean): RoomView = coroutineScope {
        suspend fun Socket.drive(stop: (RoomView) -> Boolean): RoomView {
            var ready = -1
            var decided: Pair<Int, Int>? = null
            sendMsg(ClientMsg.SetReady(true))
            while (true) {
                val view = (next() as? ServerMsg.RoomUpdate)?.room ?: continue
                if (stop(view)) return view
                val round = view.round
                if (round == null) {
                    if (view.seats.all { it != null } && !view.seats[view.mySeat!!]!!.ready && ready != view.roundNo) {
                        ready = view.roundNo
                        sendMsg(ClientMsg.SetReady(true))
                    }
                } else if (round.legal.isNotEmpty() && decided != round.roundNo to round.decisionId) {
                    decided = round.roundNo to round.decisionId
                    sendMsg(ClientMsg.Play(UUID.randomUUID().toString(), round.roundNo, round.decisionId, Bot.choose(round)))
                }
            }
        }
        val other = async { second.drive(done) }
        first.drive(done).also { other.await() }
    }
}
