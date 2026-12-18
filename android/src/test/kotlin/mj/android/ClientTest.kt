package mj.android

import kotlin.test.*
import mj.android.net.*
import mj.android.ui.Position
import mj.android.ui.faces
import mj.android.ui.handWithDrawnLast
import mj.android.ui.position
import mj.rules.api.*
import mj.shared.*

class ClientTest {
    private val room = Fixtures.playing(Fixtures.actions)
    private val welcome = ServerMsg.Welcome(Fixtures.players.first(), PROTOCOL_VERSION, 100, room.roomId)
    private val joined = Fixtures.state.reduce(welcome, 101).reduce(ServerMsg.RoomUpdate(room), 102)

    @Test fun decodesMessagesAndIgnoresFutureFields() {
        val pong = decodeFrame("""{"type":"pong","clientTime":42,"serverTime":50,"extra":true}""")
        assertEquals(15L, Fixtures.state.reduce(pong, 57).latency)
        val update = ServerMsg.RoomUpdate(room, listOf(RoundEvent.Won(listOf(Fixtures.win))))
        val decoded = decodeFrame(MjJson.encodeToString(ServerMsg.serializer(), update))
        assertEquals(update, decoded)
        val received = Fixtures.state.reduce(decoded, 102)
        assertContains(received.notice!!, "竹林听雨")
        assertContains(received.notice!!, "清七对 15 番")
        assertEquals("服务器未开启机器人",
            joined.reduce(ServerMsg.Error(ApiError(ErrorCode.BOTS_DISABLED, "disabled")), 0).notice)
    }

    @Test fun acceptsOnlyIncreasingVersionsInTheSameRoom() {
        for (version in listOf(room.version, room.version - 1)) {
            val stale = ServerMsg.RoomUpdate(room.copy(version = version), listOf(RoundEvent.Won(listOf(Fixtures.win))))
            assertSame(joined, joined.reduce(stale, 103))
        }
        val newer = room.copy(version = room.version + 1)
        assertEquals(newer, joined.reduce(ServerMsg.RoomUpdate(newer), 104).room)
        val other = room.copy(version = 1, roomId = "000123")
        val left = joined.reduce(ServerMsg.LeftRoom(room.roomId, ""), 105)
        assertNull(left.room)
        assertEquals(other, left.reduce(ServerMsg.RoomUpdate(other), 106).room)
        assertSame(joined, joined.reduce(ServerMsg.LeftRoom(other.roomId, ""), 107))
    }

    @Test fun resumeWaitsForRoomAndResendsOnlyOnceWithOriginalActionId() {
        val restoring = Fixtures.state.reduce(welcome, 100)
        assertEquals(room.roomId, restoring.roomId)
        assertNull(restoring.room)
        val play = ClientMsg.Play("123", 1, Fixtures.actions.decisionId, Action.Hu)
        val waiting = joined.copy(pending = PendingPlay(play))
        assertSame(waiting, waiting.reduce(ServerMsg.ActionResult("456", true), 105))
        val once = waiting.reduce(welcome, 110)
        assertEquals(PendingPlay(play, resent = true), once.pending)
        assertNull(once.reduce(welcome, 120).pending)
        assertNull(once.reduce(ServerMsg.ActionResult("123", true), 120).pending)
        val rejected = once.reduce(ServerMsg.ActionResult("123", false, ApiError(ErrorCode.ILLEGAL_ACTION, "不可胡")), 120)
        assertNull(rejected.pending)
        assertEquals("不可胡", rejected.notice)
        val lobby = waiting.reduce(welcome.copy(roomId = null), 120)
        assertNull(lobby.pending)
        assertNull(lobby.room)
        assertNull(waiting.reduce(welcome.copy(roomId = "300000"), 120).pending)
    }

    @Test fun keepsFinalResultsWhenTheServerReleasesSeats() {
        val finished = Fixtures.settlement.copy(
            status = RoomStatus.FINISHED, version = room.version + 1, mySeat = null, seats = List(4) { null },
        )
        val standings = joined.reduce(ServerMsg.RoomUpdate(finished), 104)
            .reduce(ServerMsg.LeftRoom(room.roomId, "finished"), 105)
            .reduce(welcome.copy(roomId = null), 106)
        assertEquals(Fixtures.players, standings.room?.seats?.map { it?.player })
        assertEquals(listOf(32, 30, -46, -16), standings.room?.seats?.map { it?.total })
    }

    @Test fun serverSummaryWinsOverCachedSeatsWhenMatchFinishes() {
        val summary = Fixtures.completed.copy(players = Fixtures.players.reversed())
        val finished = Fixtures.settlement.copy(
            status = RoomStatus.FINISHED, version = room.version + 1, mySeat = null,
            seats = List(4) { null }, match = summary,
        )
        val frame = MjJson.encodeToString(ServerMsg.serializer(), ServerMsg.RoomUpdate(finished))
        val current = assertNotNull(joined.reduce(decodeFrame(frame), 120).room)
        assertEquals(summary, current.match)
        assertEquals("南风", current.name(0))
        assertTrue(current.seats.all { it == null })
    }

    @Test fun roomRecoveryExitsLobbyHistory() {
        val browsing = Fixtures.state.copy(history = MatchHistory(Fixtures.matches))
        assertNull(browsing.reduce(welcome, 100).history)
        assertNull(browsing.reduce(ServerMsg.RoomUpdate(room), 100).history)
        assertEquals(browsing.history, browsing.reduce(welcome.copy(roomId = null), 100).history)
    }

    @Test fun exposedAndConcealedGroupsShowAllTheirTiles() {
        val melds = Fixtures.melds.seats.first().melds
        assertEquals(Tiles.parse("333z"), melds[0].faces(null))
        assertEquals(Tiles.parse("6666w"), melds[1].faces(null))
        assertEquals(Tiles.parse("3333s"), melds[2].faces(null))
        assertEquals(listOf(null) + Tiles.parse("44s") + null, melds[3].faces(null))
    }

    @Test fun pendingKongShowsFourthTileOnlyOnceAndKeepsActualDiscard() {
        val view = Fixtures.robbing
        val update = ServerMsg.RoomUpdate(Fixtures.playing(view))
        val frame = MjJson.encodeToString(ServerMsg.serializer(), update)
        assertEquals(update, decodeFrame(frame))
        assertNotEquals(view.robTile, view.lastDiscard)
        val meld = view.seats[3].melds.single()
        assertEquals(Tiles.parse("3333w"), meld.faces(view.robTile))
        val mine = view.copy(mySeat = 3, myHand = Tiles.parse("345678w 123s 11z"), myDrawn = view.robTile)
        assertEquals(Tiles.parse("45678w 123s 11z"), mine.handWithDrawnLast())
        assertEquals(view.myHand, view.handWithDrawnLast())
    }

    @Test fun immediateRetryThenExponentialBackoffWithCap() {
        assertEquals(listOf(0L, 1000L, 2000L, 4000L, 8000L, 8000L, 8000L), (0..6).map(::backoffMillis))
        assertEquals(8000L, backoffMillis(Int.MAX_VALUE))
    }

    @Test fun mapsAllSeatsRelativeToSelf() {
        for (me in 0 until SEATS) {
            assertEquals(Position.BOTTOM, position(me, me))
            assertEquals(Position.RIGHT, position(me, (me + 1) % SEATS))
            assertEquals(Position.TOP, position(me, (me + 2) % SEATS))
            assertEquals(Position.LEFT, position(me, (me + 3) % SEATS))
        }
    }

    @Test fun separatesExactlyOneCopyOfDrawnTile() {
        val hand = Tiles.parse("111w 234s 345p 1123z")
        val view = Fixtures.drawn.copy(myHand = hand, myDrawn = hand.first())
        assertEquals(hand.drop(1) + hand.first(), view.handWithDrawnLast())
        assertEquals(hand, view.copy(myDrawn = null).handWithDrawnLast())
    }

    @Test fun convertsAndValidatesAddresses() {
        val local = serverAddress(" http://192.168.1.5:18300/ ")!!
        assertEquals("ws://192.168.1.5:18300/ws?token=abc-_", socketAddress(local, "abc-_"))
        assertEquals("wss://mj.example.com/api/ws?token=t", socketAddress("https://mj.example.com/api", "t"))
        assertNull(serverAddress("ftp://host"))
        assertNull(serverAddress("https://"))
        assertNull(serverAddress("http://host/?token=a"))
    }
}
