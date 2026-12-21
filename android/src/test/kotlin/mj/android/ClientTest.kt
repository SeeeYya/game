package mj.android

import kotlin.test.*
import mj.android.net.*
import mj.android.ui.Position
import mj.android.ui.WAITING_OTHERS
import mj.android.ui.faces
import mj.android.ui.handGroups
import mj.android.ui.hint
import mj.android.ui.position
import mj.android.ui.recommendedMissingSuit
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
        assertEquals(RoundEvent.Won(listOf(Fixtures.win)), received.events.single().event)
        assertNull(received.notice)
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

    @Test fun reportsTheResultOfAnExtendVote() {
        val voting = room.copy(version = room.version + 1, extend = ExtendVote(1, 8, listOf(null, true, null, null)))
        val asked = joined.reduce(ServerMsg.RoomUpdate(voting), 103)
        assertNull(asked.notice)
        fun result(next: RoomView) = asked.reduce(ServerMsg.RoomUpdate(next.copy(version = voting.version + 1)), 104).notice
        assertEquals("对局已延长至 16 局", result(room.copy(totalRounds = 16)))
        assertEquals("延长投票未通过", result(room))
        assertNull(result(voting))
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

    @Test fun pendingPlayIsDroppedWhenTheViewMovesToAnotherDecisionOrRound() {
        val play = ClientMsg.Play("123", 1, Fixtures.actions.decisionId, Action.Peng)
        val waiting = joined.copy(pending = PendingPlay(play))
        fun update(version: Long, round: RoundView?) =
            waiting.reduce(ServerMsg.RoomUpdate(room.copy(version = version, round = round)), 130)
        // 同一决策的其他变化（例如他人已表态）不影响待确认状态。
        assertEquals(PendingPlay(play), update(room.version + 1, Fixtures.actions.copy(wallRemaining = 37)).pending)
        assertNull(update(room.version + 1, Fixtures.actions.copy(decisionId = 25)).pending)
        assertNull(update(room.version + 1, Fixtures.actions.copy(roundNo = 2)).pending)
        assertNull(update(room.version + 1, null).pending)
        // 被丢弃的旧版本更新不能清除待确认状态。
        assertEquals(PendingPlay(play), update(room.version, Fixtures.actions.copy(decisionId = 25)).pending)
    }

    @Test fun pendingPlayExpiresOnlyForTheSameAction() {
        val play = ClientMsg.Play("123", 1, Fixtures.actions.decisionId, Action.Peng)
        val waiting = joined.copy(pending = PendingPlay(play))
        val expired = waiting.expirePending("123")
        assertNull(expired.pending)
        assertEquals(PENDING_TIMEOUT_NOTICE, expired.notice)
        assertSame(waiting, waiting.expirePending("456"))
        assertSame(joined, joined.expirePending("123"))
        assertEquals(10_000L, PENDING_TIMEOUT_MILLIS)
    }

    @Test fun firstRoomUpdateAfterWelcomeIsANewBaselineEvenIfOlder() {
        val rolledBack = room.copy(version = 3, round = Fixtures.actions.copy(decisionId = 5))
        val baseline = joined.reduce(welcome, 200).reduce(ServerMsg.RoomUpdate(rolledBack), 201)
        assertEquals(rolledBack, baseline.room)
        assertFalse(baseline.resync)
        // 基线建立后恢复正常的版本比较。
        assertSame(baseline, baseline.reduce(ServerMsg.RoomUpdate(rolledBack.copy(version = 2)), 202))
        assertSame(baseline, baseline.reduce(ServerMsg.RoomUpdate(rolledBack), 202))
        assertEquals(4, baseline.reduce(ServerMsg.RoomUpdate(rolledBack.copy(version = 4)), 203).room?.version)
        // Lobby、Pong 等不消耗基线机会。
        val reconnected = joined.reduce(welcome, 210).reduce(ServerMsg.Lobby(Fixtures.lobby), 211)
            .reduce(ServerMsg.Pong(200, 0), 212)
        assertEquals(rolledBack, reconnected.reduce(ServerMsg.RoomUpdate(rolledBack), 213).room)
    }

    @Test fun responseWindowHintNamesNobodyAndKeepsOwnButtons() {
        val table = Fixtures.playing(Fixtures.actions)
        // 有人可碰时，三个非出牌座位拿到的 waitingFor 相同，只有 legal 不同。
        for (seat in 0..2) {
            val view = Fixtures.responding.copy(mySeat = seat)
            assertEquals(WAITING_OTHERS, view.hint(table)?.text)
        }
        val discarder = Fixtures.responding.copy(mySeat = 3)
        assertEquals(WAITING_OTHERS, discarder.hint(table)?.text)
        // 本人需决定时只显示按钮，不出现等待提示。
        assertNull(Fixtures.actions.hint(table))
        assertNull(Fixtures.robbing.hint(table))
        assertEquals("过手胡", Fixtures.actions.copy(legal = listOf(Action.Pass, Action.Peng), passedHu = true).hint(table)?.text)
        assertEquals(WAITING_OTHERS, Fixtures.robbing.copy(legal = emptyList()).hint(table)?.text)
        for (view in listOf(Fixtures.responding, Fixtures.robbing.copy(legal = emptyList()))) {
            val text = view.hint(table)!!.text
            for (seat in 0 until SEATS) assertFalse(table.name(seat) in text)
        }
    }

    @Test fun publicTurnsAndDingQueStillNameThePlayers() {
        val table = Fixtures.playing(Fixtures.other)
        assertEquals("等待 竹林听雨", Fixtures.other.hint(table)?.text)
        assertEquals("请选择出牌", Fixtures.drawn.hint(table)?.text)
        assertEquals("等待 老周、南风", Fixtures.dingQue.hint(table)?.text)
    }

    @Test fun queuesEveryEventOnceWithIncreasingIds() {
        fun update(version: Long, vararg events: RoundEvent) =
            ServerMsg.RoomUpdate(room.copy(version = room.version + version), events.toList())
        val first = joined.reduce(update(1, RoundEvent.Discarded(1, Tiles.parse("9w").single()), RoundEvent.Drew(2)), 1)
        val second = first.reduce(update(2, RoundEvent.Drew(3)), 2)
        assertEquals(listOf(1L, 2L, 3L), second.events.map { it.id })
        assertTrue(second.events.all { it.mySeat == 0 && it.net == null })
        // 过期更新不产生动画。
        assertSame(second, second.reduce(update(2, RoundEvent.Drew(3)), 3))
        val many = (3L..40L).fold(second) { state, i -> state.reduce(update(i, RoundEvent.Drew(0)), i) }
        assertEquals(16, many.events.size)
        assertEquals(41L, many.events.last().id)
    }

    @Test fun winCarriesOnlyTheScoresAddedByThatUpdate() {
        val old = Payment(3, 2, 4, "点炮")
        val before = joined.reduce(ServerMsg.RoomUpdate(room.copy(version = room.version + 1,
            round = Fixtures.actions.copy(payments = listOf(old)))), 1)
        val after = room.copy(version = room.version + 2, round = Fixtures.actions.copy(payments = listOf(old, Payment(2, 1, 15, "点炮"))))
        val won = before.reduce(ServerMsg.RoomUpdate(after, listOf(RoundEvent.Won(listOf(Fixtures.win)), RoundEvent.Drew(3))), 2)
        assertEquals(listOf(listOf(0, 15, -15, 0), null), won.events.map { it.net })
    }

    @Test fun finalWinKeepsTheTableUntilTheNextRoundStarts() {
        val win = Fixtures.win.copy(seat = 1, tile = Tiles.parse("1w").single(), fromSeat = 3)
        val result = Fixtures.result.copy(wins = listOf(win), payments = listOf(Payment(3, 1, 15, "点炮")), net = listOf(0, 15, 0, -15))
        val settled = Fixtures.settlement.copy(version = room.version + 1, history = listOf(result))
        val state = joined.reduce(ServerMsg.RoomUpdate(settled, listOf(RoundEvent.Won(listOf(win)), RoundEvent.Ended(result))), 1)
        assertEquals(settled, state.room)
        val finale = assertNotNull(state.finale)
        assertEquals(state.events.last().id, finale.id)
        assertEquals(result.net, state.events.last().net)
        val last = assertNotNull(finale.room.round)
        assertEquals(win, last.seats[1].won)
        // 被胡走的一万离开南风的牌河。
        assertEquals(Fixtures.actions.seats[3].discards.dropLast(1), last.seats[3].discards)
        assertTrue(last.legal.isEmpty())
        assertEquals(result.net, last.payments.net())
        val ready = state.reduce(ServerMsg.RoomUpdate(settled.copy(version = settled.version + 1)), 2)
        assertEquals(finale, ready.finale)
        assertNull(ready.reduce(ServerMsg.RoomUpdate(room.copy(version = settled.version + 2)), 3).finale)
    }

    @Test fun closingPutsTheLastDiscardOnTheTable() {
        val view = Fixtures.drawn
        val tile = Tiles.parse("6p").single()
        val result = Fixtures.result
        val last = view.closing(listOf(RoundEvent.Discarded(0, tile), RoundEvent.Ended(result)))
        assertEquals(view.seats[0].discards + tile, last.seats[0].discards)
        assertEquals(view.myHand - tile, last.myHand)
        assertEquals(Phase.FINISHED, last.phase)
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
        assertEquals(listOf(Tiles.parse("45678w 123s 11z")), mine.handGroups())
        assertEquals(listOf(view.myHand), view.handGroups())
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
        val view = Fixtures.dingQue.copy(myHand = hand, myDrawn = hand.first())
        assertEquals(listOf(hand.drop(1), hand.take(1)), view.handGroups())
        assertEquals(listOf(hand), view.copy(myDrawn = null).handGroups())
    }

    @Test fun movesMissingSuitToTheRight() {
        // 本人缺筒。
        val view = Fixtures.drawn.copy(myHand = Tiles.parse("12w 468p 3s 1z"), myDrawn = null)
        fun groups(vararg codes: String) = codes.map(Tiles::parse)
        assertEquals(groups("12w 3s 1z", "468p"), view.handGroups())
        assertEquals(groups("12w 3s 1z", "48p", "6p"), view.copy(myDrawn = Tiles.parse("6p").single()).handGroups())
        assertEquals(groups("12w 1z", "3s", "468p"), view.copy(myDrawn = Tiles.parse("3s").single()).handGroups())
        assertEquals(groups("12w 1z"), view.copy(myHand = Tiles.parse("12w 1z")).handGroups())
    }

    @Test fun recommendsOneMissingSuit() {
        fun recommend(hand: String) = recommendedMissingSuit(Tiles.parse(hand))
        assertEquals(Suit.TONG, recommend("12345w 123s 19p 123z"))
        assertEquals(Suit.WAN, recommend("123456s 1234567p"))
        // 同为三张时留下搭子和对子多的一门。
        assertEquals(Suit.TONG, recommend("12347w 236s 159p 123z"))
        assertEquals(Suit.TIAO, recommend("12347w 159s 336p 123z"))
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
