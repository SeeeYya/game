package mj.rules.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import mj.rules.api.Action
import mj.rules.api.HandInput
import mj.rules.api.Meld
import mj.rules.api.MeldKind
import mj.rules.api.Phase
import mj.rules.api.Round
import mj.rules.api.RoundEvent
import mj.rules.api.Suit
import mj.rules.api.Tiles
import mj.rules.api.WinEvent
import mj.rules.scoring.LinshuiScoring

class WinEventTest {
    private val five = tile("5w")
    private val eight = tile("8w")

    private fun prepareBuGang(startingHands: List<String>): Round {
        val round = playing(LinshuiScoring, "123p 58w", startingHands)
        round.discard(0, "5w")
        round.play(1, Action.Peng)
        round.passAll()
        round.discard(1, "2z")
        round.passAll()
        for ((seat, code) in listOf(2 to "1p", 3 to "2p", 0 to "3p")) {
            round.discard(seat, code)
            round.passAll()
        }
        assertEquals(five, round.view(1).myDrawn)
        return round
    }

    // 座位 2 听五、八万，第一轮放过五万，座位 1 碰。座位 2 摸过牌后又可抢杠。
    private fun offerBuGang(): Round {
        val round = prepareBuGang(hands)
        assertTrue(round.play(1, Action.Gang(five)).isEmpty())
        assertEquals(listOf(Action.Hu, Action.Pass), round.view(2).legal)
        for (seat in 0..3) {
            val view = round.view(seat)
            assertEquals(listOf(2, 3, 0), view.waitingFor)
            if (seat != 2) assertTrue(view.legal.isEmpty())
            assertEquals(five, view.robTile)
            assertEquals(1, view.robSeat)
            assertEquals(tile("3p"), view.lastDiscard)
            assertEquals(0, view.lastDiscardSeat)
        }
        return round
    }

    private fun assertRobWindowClosed(round: Round) {
        for (seat in 0..3) {
            val view = round.view(seat)
            assertNull(view.robTile)
            assertNull(view.robSeat)
        }
    }

    @Test
    fun r09RobBuGangKeepsPengAndAddsFive() {
        val round = offerBuGang()
        val restored = LinshuiRounds(LinshuiScoring).restore(round.snapshot())
        for (seat in 0..3) assertEquals(round.view(seat), restored.view(seat))
        val events = round.play(2, Action.Hu)
        assertRobWindowClosed(round)
        assertEquals(events, restored.play(2, Action.Hu))
        assertEquals(listOf(Meld(MeldKind.PENG, five, 0)), round.view(0).seats[1].melds)
        assertFalse(five in round.view(1).myHand)
        assertEquals(RoundEvent.Drew(3), events.last())
        assertEquals(eight, round.view(3).myDrawn)
        assertFiveAdded(round, WinEvent.QIANG_GANG)
    }

    @Test
    fun singleRobberResumesAfterWinner() {
        // 1 补杠，2 放过，0 抢杠。应由 0 的下家 1 摸牌，不回到 2。
        val starting = listOf("5w 123456789s 67w 11z") + hands.drop(1)
        val round = prepareBuGang(starting)
        round.play(1, Action.Gang(five))
        round.play(2, Action.Pass)
        val restored = LinshuiRounds(LinshuiScoring).restore(round.snapshot())
        for (game in listOf(round, restored)) {
            val events = game.play(0, Action.Hu)
            assertEquals(0, assertIs<RoundEvent.Won>(events.first()).wins.single().seat)
            assertEquals(RoundEvent.Drew(1), events.last())
            assertEquals(listOf(1), game.view(1).waitingFor)
            assertEquals(eight, game.view(1).myDrawn)
        }
    }

    @Test
    fun multipleRobbersResumeAfterLastWinner() {
        val starting = listOf("5w 123456789s 67w 11z") + hands.drop(1)
        val round = prepareBuGang(starting)
        round.play(1, Action.Gang(five))
        round.play(0, Action.Hu)
        val events = round.play(2, Action.Hu)
        val wins = assertIs<RoundEvent.Won>(events.first()).wins
        assertEquals(listOf(2, 0), wins.map { it.seat })
        assertEquals(RoundEvent.Drew(1), events.last())
        assertEquals(eight, round.view(1).myDrawn)
        assertEquals(listOf(Meld(MeldKind.PENG, five, 0)), round.view(1).seats[1].melds)
    }

    @Test
    fun passingOnRobberyAllowsUpgradeAndBlocksHuUntilNextDraw() {
        val round = offerBuGang()
        val events = round.play(2, Action.Pass)
        assertRobWindowClosed(round)
        val upgraded = Meld(MeldKind.BU_GANG, five, 0)
        assertEquals(listOf(RoundEvent.Melded(1, upgraded), RoundEvent.Drew(1)), events)
        assertEquals(listOf(upgraded), round.view(1).seats[1].melds)
        assertEquals(eight, round.view(1).myDrawn)
        assertTrue(round.view(2).passedHu)
        round.discard(1, "8w")
        assertFalse(Action.Hu in round.view(2).legal)
        assertEquals(2, round.view(2).currentSeat)
        assertFalse(round.view(2).passedHu)
    }

    @Test
    fun r09BuGangThenDiscardAddsFive() {
        val onlyEight = hands.toMutableList()
        onlyEight[2] = onlyEight[2].replace("67w", "79w")
        val normal = prepareBuGang(onlyEight)
        normal.play(1, Action.Gang(five))
        assertRobWindowClosed(normal)
        assertEquals(eight, normal.view(1).myDrawn)
        normal.discard(1, "8w")
        normal.play(2, Action.Hu)
        assertFiveAdded(normal, WinEvent.GANG_SHANG_PAO)
    }

    private fun assertFiveAdded(round: Round, event: WinEvent) {
        val view = round.view(2)
        val win = assertNotNull(view.seats[2].won)
        val plain = assertNotNull(
            LinshuiScoring.evaluate(HandInput(Tiles.counts(view.myHand + win.tile), emptyList(), Suit.TONG, win.tile)),
        )
        assertEquals(plain.total + 5, win.score.total)
        assertEquals(5, win.score.items.single { it.name == event.label }.fan)
        assertEquals(1, win.fromSeat)
        assertEquals(win.score.total, view.payments.single().amount)
    }

    @Test
    fun chainedConcealedGangsKeepSelfDrawAndGangFlags() {
        val flags = mutableListOf<Set<WinEvent>>()
        val evaluator = TestEvaluator {
            flags += it.events
            3
        }
        val starting = listOf("11112222w 345678s", "3456789w 123s 123z", "3456789w 789s 123z", hands[3])
        val round = playing(evaluator, "23z", starting)
        assertEquals(listOf(setOf(WinEvent.SELF_DRAW)), flags)
        for (code in listOf("1w", "2w")) {
            val events = round.play(0, Action.Gang(tile(code)))
            assertEquals(RoundEvent.Melded(0, Meld(MeldKind.AN_GANG, tile(code))), events.first())
            assertEquals(RoundEvent.Drew(0), events.last())
            assertFalse(round.view(0).passedHu)
        }
        assertEquals(3, flags.size)
        assertTrue(flags.drop(1).all { it == setOf(WinEvent.SELF_DRAW, WinEvent.GANG_SHANG_HUA) })
        val won = assertIs<RoundEvent.Won>(round.play(0, Action.Hu).first())
        assertEquals(tile("3z"), won.wins.single().tile)
        assertNull(won.wins.single().fromSeat)
    }

    @Test
    fun lastDrawHasBothFlagsAndCanEndBySelfDraw() {
        val round = playing(TestEvaluator {
            if (it.events == setOf(WinEvent.HAI_DI_LAO, WinEvent.SELF_DRAW)) 6 else null
        })
        round.discardUntilLastDraw()
        val seat = round.view(0).currentSeat
        assertFalse(round.view(seat).legal.any { it is Action.Gang })
        round.play(seat, Action.Hu)
        val result = assertNotNull(round.result)
        assertEquals(3, result.chaJiao.size)
        assertEquals(18, result.net[seat])
        assertEquals(seat, result.nextDealer)
    }

    @Test
    fun lastDiscardWaitsForEveryoneAndOnlyAllowsHuOrPass() {
        val round = playing(TestEvaluator { if (it.events == setOf(WinEvent.HAI_DI_PAO)) 7 else null })
        round.discardUntilLastDraw()
        val seat = round.view(0).currentSeat
        round.play(seat, round.view(seat).legal.filterIsInstance<Action.Discard>().first())
        val waiting = round.view(seat).waitingFor
        assertEquals(3, waiting.size)
        for (other in waiting) assertEquals(listOf(Action.Hu, Action.Pass), round.view(other).legal)
        round.play(waiting.first(), Action.Hu)
        assertEquals(Phase.PLAYING, round.phase)
        round.passAll()
        assertEquals(Phase.FINISHED, round.phase)
        val result = assertNotNull(round.result)
        assertEquals(-7, result.net[seat])
        assertEquals(3, result.chaJiao.size)
    }
}
