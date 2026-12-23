package mj.server

import io.ktor.client.call.body
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import mj.rules.api.Action
import mj.rules.api.Suit
import mj.rules.api.Tiles
import mj.server.db.Database
import mj.server.db.RoomStore
import mj.server.db.query
import mj.server.db.update
import mj.shared.ApiError
import mj.shared.AuthResponse
import mj.shared.ClientMsg
import mj.shared.CreateInvitesRequest
import mj.shared.ErrorCode
import mj.shared.RedeemRequest
import mj.shared.RoomStatus
import mj.shared.ServerMsg
import mj.shared.SessionRequest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerTest {
    @Test
    fun loginAndSingleUseInvites() = withDatabase { config ->
        serve(config) {
            assertEquals("ok", http.get("/api/health").bodyAsText())
            assertEquals(HttpStatusCode.Forbidden, post("admin/invites", CreateInvitesRequest(), "wrong").status)
            assertEquals(HttpStatusCode.BadRequest, post("admin/invites", CreateInvitesRequest(0), ADMIN).status)
            val code = invite()
            assertTrue(code.matches(Regex("[2-9A-HJ-NP-Z]{8}")))
            for ((name, avatar) in listOf(" " to 0, "邻".repeat(13) to 7, "水" to -1, "水" to 8)) {
                val error = post("redeem", RedeemRequest(code, name, avatar)).body<ApiError>()
                assertEquals(ErrorCode.BAD_REQUEST, error.code)
            }
            val request = RedeemRequest(code, "麻将".repeat(6), 0)
            val responses = coroutineScope { List(2) { async { post("redeem", request) } }.awaitAll() }
            val auth = responses.single { it.status == HttpStatusCode.OK }.body<AuthResponse>()
            val rejected = responses.single { it.status == HttpStatusCode.BadRequest }.body<ApiError>()
            assertEquals(ErrorCode.INVALID_INVITE, rejected.code)
            assertEquals(32, Base64.getUrlDecoder().decode(auth.token).size)
            assertEquals(auth, post("session", SessionRequest(auth.token)).body())
            assertEquals(ErrorCode.INVALID_TOKEN, post("session", SessionRequest("bad")).body<ApiError>().code)
            val invalid = http.webSocketSession("/ws?token=bad")
            // 先说明原因再关闭（T8）。
            assertEquals(ErrorCode.INVALID_TOKEN, assertIs<ServerMsg.Error>(invalid.next()).error.code)
            assertTrue(withTimeout(5000) { invalid.incoming.receiveCatching().isClosed })
        }
        Database(config.db).use { db ->
            assertEquals(listOf(32), db.read { query("SELECT length(token_hash) FROM sessions") { it.getInt(1) } })
            assertEquals(1, db.read { query("SELECT count(*) FROM players") { it.getInt(1) }.single() })
        }
    }

    @Test
    fun disabledFeaturesAndInvalidInput() = withDatabase { config ->
        val auth = Database(config.db).use { db ->
            val accounts = mj.server.auth.Accounts(db)
            accounts.redeem(RedeemRequest(accounts.invite(1).single(), "水", 7))
        }
        serve(config.copy(adminToken = null, bots = false)) {
            assertEquals(HttpStatusCode.Forbidden, post("admin/invites", CreateInvitesRequest(), ADMIN).status)
            val socket = open(auth)
            socket.send("invalid")
            assertEquals(ErrorCode.BAD_REQUEST, socket.expect<ServerMsg.Error>().error.code)
            socket.sendMsg(ClientMsg.CreateRoom(3))
            assertEquals(ErrorCode.BAD_REQUEST, socket.expect<ServerMsg.Error>().error.code)
            socket.create()
            socket.sendMsg(ClientMsg.AddBot())
            assertEquals(ErrorCode.BOTS_DISABLED, socket.expect<ServerMsg.Error>().error.code)
            socket.sendMsg(ClientMsg.Ping(123))
            assertEquals(123, socket.expect<ServerMsg.Pong>().clientTime)
        }
    }

    @Test
    fun concurrentSeatRequestsAndRoomIsolation() = withDatabase { config ->
        serve(config) {
            val first = player()
            val second = player()
            val ids = coroutineScope { listOf(first, second).map { async { it.create().roomId } }.awaitAll() }
            assertNotEquals(ids[0], ids[1])
            val seeker = player()
            coroutineScope { ids.map { async { seeker.sendMsg(ClientMsg.JoinRoom(it, 1)) } }.awaitAll() }
            val occupied = seeker.room()
            assertEquals(1, occupied.mySeat)
            assertEquals(ErrorCode.ALREADY_SEATED, seeker.expect<ServerMsg.Error>().error.code)
            val owner = listOf(first, second)[ids.indexOf(occupied.roomId)]
            assertEquals(occupied.seats, owner.room().seats)
            val other = if (owner == first) second else first
            other.sendMsg(ClientMsg.AddBot(1))
            val separate = other.room()
            assertTrue(separate.seats[1]!!.player.isBot)
            assertFalse(occupied.seats[1]!!.player.isBot)
            assertNotEquals(occupied.roomId, separate.roomId)
            seeker.sendMsg(ClientMsg.LeaveRoom)
            assertEquals(occupied.roomId, seeker.expect<ServerMsg.LeftRoom>().roomId)
            assertNull(owner.room().seats[1])
            seeker.sendMsg(ClientMsg.JoinRoom(separate.roomId, 1))
            assertEquals(ErrorCode.SEAT_TAKEN, seeker.expect<ServerMsg.Error>().error.code)
            seeker.sendMsg(ClientMsg.JoinRoom(separate.roomId))
            assertEquals(2, seeker.room().mySeat)
        }
    }

    @Test
    fun replacementDisconnectReconnectAndAdminClose() = withDatabase { config ->
        serve(config) {
            val auth = account()
            val first = open(auth)
            val id = first.create().roomId
            val other = player()
            other.sendMsg(ClientMsg.JoinRoom(id))
            other.room()
            first.room()
            val second = open(auth, id)
            assertEquals(0, second.room().mySeat)
            withTimeout(5000) { while (first.incoming.receiveCatching().isSuccess) Unit }
            second.close()
            assertFalse(other.room().seats[0]!!.online)
            val again = open(auth, id)
            assertTrue(again.room().seats[0]!!.online)
            assertTrue(other.room().seats[0]!!.online)
            Database(config.db).use { RoomStore(it).closeRoom(id) }
            assertEquals(id, again.expect<ServerMsg.LeftRoom>().roomId)
            assertEquals(id, other.expect<ServerMsg.LeftRoom>().roomId)
            assertNotEquals(id, again.create().roomId)
        }
    }

    @Test
    fun leavingLastHumanClosesBotRoom() = withDatabase { config ->
        serve(config) {
            val human = player()
            val id = human.create().roomId
            human.addBots(3)
            human.sendMsg(ClientMsg.LeaveRoom)
            assertEquals(id, human.expect<ServerMsg.LeftRoom>().roomId)
            assertTrue(human.expect<ServerMsg.Lobby>().lobby.rooms.isEmpty())
            human.sendMsg(ClientMsg.JoinRoom(id))
            assertEquals(ErrorCode.ROOM_NOT_FOUND, human.expect<ServerMsg.Error>().error.code)
        }
    }

    @Test
    fun failedActionWriteRollsBackRoundAndCanBeRetried() = withDatabase { config ->
        serve(config.copy(botDelayMs = 60_000)) {
            val socket = player()
            val id = socket.create().roomId
            socket.addBots(3)
            socket.sendMsg(ClientMsg.SetReady(true))
            val before = socket.room()
            val action = ClientMsg.Play("retry", 1, before.round!!.decisionId, Action.DingQue(Suit.TONG))
            Database(config.db).use { db ->
                db.read {
                    update("""CREATE TRIGGER fail_write BEFORE INSERT ON processed_actions
                              BEGIN SELECT RAISE(ABORT, 'simulated failure'); END""")
                }
                socket.sendMsg(action)
                // 出牌失败也以 ActionResult 应答（T8），失败结果未入库，同一 actionId 可重试。
                var failed: ServerMsg
                do failed = socket.next() while (failed !is ServerMsg.ActionResult)
                assertEquals("retry", failed.actionId)
                assertFalse(failed.ok)
                assertEquals(ErrorCode.INTERNAL, failed.error?.code)
                assertEquals(before.version, RoomStore(db).activeRooms().single().version)
                socket.sendMsg(ClientMsg.JoinRoom(id))
                assertEquals(before, socket.room())
                db.read { update("DROP TRIGGER fail_write") }
            }
            socket.sendMsg(action)
            assertTrue(socket.expect<ServerMsg.ActionResult>().ok)
            assertEquals(before.version + 1, socket.room().version)
        }
    }

    @Test
    fun sharedDecisionPrivateHandsVoteAndDuplicateActions() = withDatabase { config ->
        serve(config.copy(voteGraceMs = 50)) {
            val players = List(4) { player() }
            val id = players[0].create().roomId
            for (i in 1..3) players[i].sendMsg(ClientMsg.JoinRoom(id, i))
            players.forEach { it.sendMsg(ClientMsg.SetReady(true)) }
            val round = players.mapIndexed { index, socket ->
                var update = socket.expect<ServerMsg.RoomUpdate>()
                while (update.room.status != RoomStatus.PLAYING) update = socket.expect()
                val view = update.room.round!!
                assertEquals(index, view.mySeat)
                assertEquals(Tiles.parse(listOf("11w", "22s", "33p", "11z")[index]), view.myHand)
                assertFalse("wall\"" in mj.shared.MjJson.encodeToString(update))
                view
            }
            val owner = players.first()
            val move = ClientMsg.Play("first", 1, round[0].decisionId, Action.DingQue(Suit.WAN))
            owner.sendMsg(move.copy(actionId = "expired", decisionId = -1))
            val stale = owner.expect<ServerMsg.ActionResult>()
            assertEquals(ErrorCode.STALE_DECISION, stale.error?.code)
            assertEquals(round[0], owner.room().round)
            owner.sendMsg(move.copy(actionId = "expired"))
            assertEquals(stale, owner.expect())
            owner.sendMsg(move)
            val ok = owner.expect<ServerMsg.ActionResult>()
            assertTrue(ok.ok)
            val first = owner.room()
            owner.sendMsg(move)
            assertEquals(ok, owner.expect())
            val other = players[1]
            assertNull(other.room().round!!.seats[0].missingSuit)
            other.sendMsg(move.copy(actionId = "second"))
            assertTrue(other.expect<ServerMsg.ActionResult>().ok)
            assertEquals(first.version + 1, owner.room().version)
            owner.sendMsg(ClientMsg.LeaveRoom)
            assertEquals(ErrorCode.GAME_IN_PROGRESS, owner.expect<ServerMsg.Error>().error.code)
            owner.sendMsg(ClientMsg.VoteDissolve(true))
            assertEquals(0, owner.room().dissolve?.requestedBy)
            other.sendMsg(ClientMsg.VoteDissolve(false))
            assertNull(owner.room().dissolve)
            players[3].close()
            assertFalse(owner.room().seats[3]!!.online)
            for (socket in players.take(3)) socket.sendMsg(ClientMsg.VoteDissolve(true))
            assertEquals(id, owner.expect<ServerMsg.LeftRoom>().roomId)
            owner.create()
        }
    }
}
