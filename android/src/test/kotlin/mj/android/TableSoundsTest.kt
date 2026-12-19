package mj.android

import kotlin.test.*
import mj.android.TableSound.*
import mj.android.net.TableEvent
import mj.android.net.reconnecting
import mj.android.net.reduce
import mj.rules.api.*
import mj.shared.PROTOCOL_VERSION
import mj.shared.ServerMsg

class TableSoundsTest {
    private val room = Fixtures.playing(Fixtures.actions)
    private val state = Fixtures.state.copy(roomId = room.roomId, room = room, voiceEnabled = false)
    private val entered = assertNotNull(state.soundBatch(null))
    private val tile = Tiles.parse("9w").single()
    private val discard = RoundEvent.Discarded(0, tile)
    private val peng = RoundEvent.Melded(1, Meld(MeldKind.PENG, tile, 0))
    private val gang = RoundEvent.Melded(1, Meld(MeldKind.AN_GANG, tile))
    private val won = RoundEvent.Won(listOf(Fixtures.win))

    private fun queue(vararg events: RoundEvent) = state.copy(
        events = events.mapIndexed { i, event -> TableEvent(i + 1L, 0, event) },
    )

    private fun voiced(vararg events: RoundEvent) = queue(*events).copy(voiceEnabled = true)

    @Test fun reportsEachSeatAndCallsAllMelds() {
        for (seat in 0 until SEATS) {
            val events = voiced(discard.copy(seat = seat))
            assertEquals(listOf(DISCARD, WAN9), events.soundBatch(entered)?.sounds)
            assertEquals(listOf(WAN9), events.copy(soundEnabled = false).soundBatch(entered)?.sounds)
        }
        for (kind in MeldKind.entries) {
            val event = RoundEvent.Melded(1, Meld(kind, tile, if (kind == MeldKind.AN_GANG) null else 0))
            val call = if (kind == MeldKind.PENG) CALL_PENG else CALL_GANG
            assertEquals(listOf(call), voiced(event).soundBatch(entered)?.sounds)
        }
    }

    @Test fun callsOncePerWinAndOnlyCallsZimoForAllSelfDraws() {
        val self = Fixtures.win.copy(fromSeat = null)
        val zimo = RoundEvent.Won(listOf(self))
        val allSelf = RoundEvent.Won(listOf(self, self.copy(seat = 3)))
        val mixed = RoundEvent.Won(listOf(self, Fixtures.win.copy(seat = 3)))
        val multiple = RoundEvent.Won(listOf(Fixtures.win, Fixtures.win.copy(seat = 3)))
        val events = voiced(zimo, allSelf, mixed, multiple, won)
        assertEquals(listOf(CALL_ZIMO, CALL_ZIMO, CALL_HU, CALL_HU, CALL_HU), events.soundBatch(entered)?.sounds)
        assertEquals(emptyList(), queue(zimo).soundBatch(entered)?.sounds)
        assertEquals(emptyList(), events.copy(voiceEnabled = false).soundBatch(entered)?.sounds)
    }

    @Test fun onlyLastReportSurvivesAndCallsKeepTheirOrder() {
        val events = voiced(discard, peng, discard, gang, discard.copy(tile = Tile.FA), won)
        val batch = assertNotNull(events.soundBatch(entered))
        assertEquals(listOf(CALL_PENG, CALL_GANG, DISCARD, FA, CALL_HU), batch.sounds)
        assertEquals(listOf(CALL_PENG, CALL_GANG, FA, CALL_HU),
            events.copy(soundEnabled = false).soundBatch(entered)?.sounds)
        assertEquals(emptyList(), events.soundBatch(batch)?.sounds)
        assertEquals(emptyList(), events.soundBatch(null)?.sounds)
        assertNull(events.reconnecting(100).soundBatch(entered))
        assertNull(events.copy(resync = true).soundBatch(entered))
        assertEquals(emptyList(), events.copy(voiceEnabled = false).soundBatch(batch)?.sounds)
    }

    @Test fun reportsFollowLandingsAndCallsWaitForSpeech() {
        val timing = SoundTiming()
        assertEquals(320L, timing.schedule(DISCARD, 0))
        assertEquals(400L, timing.schedule(WAN9, 0))
        assertEquals(330L, timing.schedule(DISCARD, 10))
        assertEquals(410L, timing.schedule(FA, 10))
        val pengAt = timing.schedule(CALL_PENG, 10)
        assertTrue(pengAt >= 410 + 800)
        assertTrue(timing.schedule(CALL_GANG, 10) >= pengAt + 500)
    }

    @Test fun recordingsStartEarlyEnoughForLandingButNeverBeforeTheEvent() {
        val timing = SoundTiming()
        val now = 1000L
        assertEquals(now, DRAW.kind.startAt(now, timing.schedule(DRAW, now)))
        assertEquals(1091L, DISCARD.kind.startAt(now, timing.schedule(DISCARD, now)))
        assertEquals(1400L, WAN9.kind.startAt(now, timing.schedule(WAN9, now)))

        val pengAt = timing.schedule(CALL_PENG, now)
        val landing = timing.schedule(DISCARD, now)
        assertEquals(pengAt + 550, landing)
        assertEquals(landing - 229, DISCARD.kind.startAt(now, landing))
        assertEquals(landing + 80, timing.schedule(FA, now))
    }

    @Test fun drawsUseTheEventSeatAndOnlyTheSoundSwitch() {
        val draws = (0 until SEATS).map { RoundEvent.Drew(it) }
        val events = voiced(*draws.toTypedArray())
        assertEquals(listOf(DRAW), events.soundBatch(entered)?.sounds)
        assertEquals(emptyList(), events.copy(soundEnabled = false).soundBatch(entered)?.sounds)
        val afterGang = queue(gang, RoundEvent.Drew(1), RoundEvent.Drew(2))
        val mine = afterGang.copy(events = afterGang.events.map { it.copy(mySeat = 1) })
        assertEquals(listOf(DRAW), mine.soundBatch(entered)?.sounds)
        assertEquals(emptyList(), afterGang.soundBatch(entered)?.sounds)
        assertEquals(listOf(CALL_GANG, DRAW), mine.copy(voiceEnabled = true).soundBatch(entered)?.sounds)
    }

    @Test fun vibratesOnlyOnANewDecisionWithAnAction() {
        val before = state.copy(room = Fixtures.playing(Fixtures.other.copy(decisionId = 23)))
        for (action in listOf(Action.Peng, Action.Gang(tile), Action.Hu)) {
            val choice = state.copy(room = Fixtures.playing(Fixtures.actions.copy(legal = listOf(action))))
            assertTrue(choice.shouldVibrate(before))
            assertFalse(choice.shouldVibrate(choice))
            assertFalse(choice.shouldVibrate(state.copy(room = Fixtures.playing(Fixtures.responding))))
        }
        assertTrue(state.copy(soundEnabled = false).shouldVibrate(before))
        assertTrue(state.copy(room = Fixtures.playing(Fixtures.actions.copy(roundNo = 2))).shouldVibrate(state))
        assertFalse(state.copy(vibrationEnabled = false).shouldVibrate(before))
        assertFalse(state.shouldVibrate(state.copy(vibrationEnabled = false)))
        for (round in listOf(Fixtures.drawn, Fixtures.other, Fixtures.dingQue, Fixtures.responding)) {
            assertFalse(state.copy(room = Fixtures.playing(round)).shouldVibrate(before))
        }
    }

    @Test fun neverVibratesOnEntryRebuildOrReconnect() {
        val before = state.copy(room = Fixtures.playing(Fixtures.other.copy(decisionId = 23)))
        assertFalse(state.shouldVibrate(null))
        assertFalse(state.shouldVibrate(Fixtures.state))
        assertFalse(state.shouldVibrate(before.copy(room = room.copy(roomId = "000001"))))
        assertFalse(state.shouldVibrate(before.reconnecting(10)))
        assertFalse(state.shouldVibrate(before.copy(resync = true)))
        assertFalse(state.reconnecting(10).shouldVibrate(before))
        assertFalse(state.copy(resync = true).shouldVibrate(before))
        assertFalse(state.shouldVibrate(state))
    }

    @Test fun skipsRestoredChoiceEvenWhenWelcomeAndSnapshotAreConflated() {
        val before = state.copy(room = Fixtures.playing(Fixtures.other.copy(decisionId = 23)))
        val welcome = ServerMsg.Welcome(Fixtures.players.first(), PROTOCOL_VERSION, 0, room.roomId)
        val restored = before.reduce(welcome, 100).reduce(ServerMsg.RoomUpdate(room), 101)
        assertFalse(restored.shouldVibrate(before))
        val next = room.copy(version = room.version + 1, round = Fixtures.actions.copy(decisionId = 25))
        assertTrue(restored.reduce(ServerMsg.RoomUpdate(next), 102).shouldVibrate(restored))
    }

    @Test fun discardsPlayButMeldsAndWinsAreSilentWithVoiceOff() {
        for (seat in 0 until SEATS) {
            assertEquals(listOf(DISCARD), queue(discard.copy(seat = seat)).soundBatch(entered)?.sounds)
        }
        for (kind in MeldKind.entries) {
            val event = RoundEvent.Melded(1, Meld(kind, tile, if (kind == MeldKind.AN_GANG) null else 0))
            assertEquals(emptyList(), queue(event).soundBatch(entered)?.sounds)
        }
        assertEquals(emptyList(), queue(won).soundBatch(entered)?.sounds)
    }

    @Test fun silentEventsStillAdvanceTheCursor() {
        val batch = queue(RoundEvent.Dealt(0), RoundEvent.DingQueDone(List(4) { Suit.WAN }),
            RoundEvent.Drew(2), RoundEvent.Passed(3), RoundEvent.Ended(Fixtures.result)).soundBatch(entered)
        assertEquals(SoundBatch(room.roomId, 5, emptyList()), batch)
    }

    @Test fun oneSoundPerWinEvenWithSeveralWinners() {
        val multiple = RoundEvent.Won(listOf(Fixtures.win, Fixtures.win.copy(seat = 3)))
        val events = queue(multiple, RoundEvent.Ended(Fixtures.result))
        assertEquals(emptyList(), events.soundBatch(entered)?.sounds)
        assertEquals(listOf(CALL_HU), events.copy(voiceEnabled = true).soundBatch(entered)?.sounds)
    }

    @Test fun skipsOldIdsEvenWhenTheQueueRollsOver() {
        val first = queue(discard, peng)
        val batch = assertNotNull(first.soundBatch(entered))
        assertEquals(listOf(DISCARD), batch.sounds)
        assertEquals(2L, batch.seen)
        assertEquals(emptyList(), first.soundBatch(batch)?.sounds)
        val next = state.copy(voiceEnabled = true, events = listOf(TableEvent(2, 0, peng), TableEvent(3, 0, peng)))
        assertEquals(listOf(CALL_PENG), next.soundBatch(batch)?.sounds)
    }

    @Test fun onlyTheLastDiscardSurvivesInItsOriginalPosition() {
        val events = queue(discard, peng, discard, gang, RoundEvent.Drew(1), discard, won)
        assertEquals(listOf(DISCARD), events.soundBatch(entered)?.sounds)
        assertEquals(listOf(CALL_PENG, CALL_GANG, DISCARD, WAN9, CALL_HU),
            events.copy(voiceEnabled = true).soundBatch(entered)?.sounds)
    }

    @Test fun rapidDiscardsKeepTheLastLandingTimeAndShoutsFollowInOrder() {
        val timing = SoundTiming()
        assertEquals(320L, timing.schedule(DISCARD, 0))
        assertEquals(330L, timing.schedule(DISCARD, 10))
        assertEquals(340L, timing.schedule(DISCARD, 20))
        val pengAt = timing.schedule(CALL_PENG, 20)
        val gangAt = timing.schedule(CALL_GANG, 20)
        assertTrue(340L < pengAt && pengAt < gangAt)
        assertTrue(gangAt < timing.schedule(CALL_HU, 20))
        assertEquals(2070L, timing.schedule(CALL_HU, 1000))
        assertEquals(1260L, SoundTiming().schedule(CALL_HU, 1000))
    }

    @Test fun enteringOrReconnectingSkipsTheSnapshot() {
        val current = queue(discard, peng)
        val baseline = SoundBatch(room.roomId, 2, emptyList())
        assertEquals(baseline, current.soundBatch(null))
        assertEquals(baseline, current.soundBatch(entered.copy(roomId = "000001")))
        val offline = current.reconnecting(100)
        assertNull(offline.soundBatch(entered))
        val restore = offline.reduce(ServerMsg.Welcome(Fixtures.players.first(), PROTOCOL_VERSION, 0, room.roomId), 101)
        assertNull(restore.soundBatch(entered))
        val restored = restore.reduce(ServerMsg.RoomUpdate(room), 102)
        assertEquals(baseline, restored.soundBatch(null))
        assertEquals(listOf(CALL_HU), voiced(discard, peng, won).soundBatch(baseline)?.sounds)
    }

    @Test fun mutedEventsAreNotReplayedWhenEnabled() {
        val current = queue(discard, peng, gang, won)
        val muted = current.copy(soundEnabled = false).soundBatch(entered)
        assertNull(muted)
        assertEquals(SoundBatch(room.roomId, 4, emptyList()), current.soundBatch(muted))
    }
}
