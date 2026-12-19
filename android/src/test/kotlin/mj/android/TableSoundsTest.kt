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
    private val state = Fixtures.state.copy(roomId = room.roomId, room = room)
    private val entered = assertNotNull(state.soundBatch(null))
    private val tile = Tiles.parse("9w").single()
    private val discard = RoundEvent.Discarded(0, tile)
    private val peng = RoundEvent.Melded(1, Meld(MeldKind.PENG, tile, 0))
    private val gang = RoundEvent.Melded(1, Meld(MeldKind.AN_GANG, tile))
    private val won = RoundEvent.Won(listOf(Fixtures.win))

    private fun queue(vararg events: RoundEvent) = state.copy(
        events = events.mapIndexed { i, event -> TableEvent(i + 1L, 0, event) },
    )

    @Test fun allSeatsAndMeldKinds() {
        for (seat in 0 until SEATS) {
            assertEquals(listOf(DISCARD), queue(discard.copy(seat = seat)).soundBatch(entered)?.sounds)
        }
        for (kind in MeldKind.entries) {
            val event = RoundEvent.Melded(1, Meld(kind, tile, if (kind == MeldKind.AN_GANG) null else 0))
            val sound = if (kind == MeldKind.PENG) PENG else GANG
            assertEquals(listOf(sound), queue(event).soundBatch(entered)?.sounds)
        }
        assertEquals(listOf(HU), queue(won).soundBatch(entered)?.sounds)
    }

    @Test fun silentEventsStillAdvanceTheCursor() {
        val batch = queue(RoundEvent.Dealt(0), RoundEvent.DingQueDone(List(4) { Suit.WAN }),
            RoundEvent.Drew(2), RoundEvent.Passed(3), RoundEvent.Ended(Fixtures.result)).soundBatch(entered)
        assertEquals(SoundBatch(room.roomId, 5, emptyList()), batch)
    }

    @Test fun oneSoundPerWinEvenWithSeveralWinners() {
        val multiple = RoundEvent.Won(listOf(Fixtures.win, Fixtures.win.copy(seat = 3)))
        val events = queue(multiple, RoundEvent.Ended(Fixtures.result))
        assertEquals(listOf(HU), events.soundBatch(entered)?.sounds)
    }

    @Test fun skipsOldIdsEvenWhenTheQueueRollsOver() {
        val first = queue(discard, peng)
        val batch = assertNotNull(first.soundBatch(entered))
        assertEquals(listOf(DISCARD, PENG), batch.sounds)
        assertEquals(emptyList(), first.soundBatch(batch)?.sounds)
        val next = state.copy(events = listOf(TableEvent(2, 0, peng), TableEvent(3, 0, peng)))
        assertEquals(listOf(PENG), next.soundBatch(batch)?.sounds)
    }

    @Test fun onlyTheLastDiscardSurvivesInItsOriginalPosition() {
        val events = queue(discard, peng, discard, gang, RoundEvent.Drew(1), discard, won)
        assertEquals(listOf(PENG, GANG, DISCARD, HU), events.soundBatch(entered)?.sounds)
    }

    @Test fun rapidDiscardsKeepTheLastLandingTimeAndShoutsFollowInOrder() {
        val timing = SoundTiming()
        assertEquals(320L, timing.schedule(DISCARD, 0))
        assertEquals(330L, timing.schedule(DISCARD, 10))
        assertEquals(340L, timing.schedule(DISCARD, 20))
        val pengAt = timing.schedule(PENG, 20)
        val gangAt = timing.schedule(GANG, 20)
        assertTrue(340L < pengAt && pengAt < gangAt)
        assertTrue(gangAt < timing.schedule(HU, 20))
        assertEquals(1260L, timing.schedule(HU, 1000))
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
        assertEquals(listOf(HU), queue(discard, peng, won).soundBatch(baseline)?.sounds)
    }

    @Test fun mutedEventsAreNotReplayedWhenEnabled() {
        val current = queue(discard, peng, gang, won)
        val muted = current.copy(soundEnabled = false).soundBatch(entered)
        assertNull(muted)
        assertEquals(SoundBatch(room.roomId, 4, emptyList()), current.soundBatch(muted))
    }
}
