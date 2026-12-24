package mj.rules.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import mj.rules.api.Action
import mj.rules.api.ApplyResult
import mj.rules.api.Meld
import mj.rules.api.MeldKind
import mj.rules.api.Phase
import mj.rules.api.RejectCode
import mj.rules.api.Round
import mj.rules.api.RoundEvent
import mj.rules.api.RoundSetup
import mj.rules.api.Suit
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.rules.api.TingResult
import mj.rules.api.WinEvent
import mj.rules.api.visibleTo
import mj.rules.scoring.LinshuiScoring

class RoundTest {
    private val factory = LinshuiRounds(TestEvaluator())

    @Test
    fun dealDingQueAndRejections() {
        val bySeat = hands.drop(1) + hands.first()
        val wall = fixedWall(3, bySeat, "7p")
        assertFailsWith<IllegalArgumentException> { factory.start(RoundSetup(3, 3, wall.dropLast(1))) }
        val round = factory.start(RoundSetup(3, 3, wall))
        val id = round.decisionId
        for (seat in bySeat.indices) {
            val view = round.view(seat)
            assertEquals(Tiles.parse(bySeat[seat]).sorted(), view.myHand)
            assertEquals(if (seat == 3) Tile.ZHONG else null, view.myDrawn)
            assertEquals(Suit.NUMBERED.map(Action::DingQue), view.legal)
            assertEquals(67, view.wallRemaining)
        }
        round.reject(3, id, Action.DingQue(Suit.HONOR), RejectCode.ILLEGAL_ACTION)
        assertTrue(round.play(3, Action.DingQue(Suit.TONG)).isEmpty())
        assertEquals(listOf(0, 1, 2), round.view(0).waitingFor)
        round.reject(3, id, Action.DingQue(Suit.WAN), RejectCode.NOT_YOUR_TURN)
        assertTrue(round.view(1).seats[3].dingQueChosen)
        assertNull(round.view(1).seats[3].missingSuit)
        assertEquals(Suit.TONG, round.view(3).seats[3].missingSuit)
        val restored = factory.restore(round.snapshot())
        for (seat in 0..2) {
            assertEquals(id, restored.decisionId)
            val events = restored.play(seat, Action.DingQue(Suit.TIAO))
            assertEquals(round.play(seat, Action.DingQue(Suit.TIAO)), events)
            if (seat == 2) assertEquals(listOf(RoundEvent.DingQueDone(List(3) { Suit.TIAO } + Suit.TONG)), events)
        }
        assertEquals(id + 1, restored.decisionId)
        assertEquals(listOf(3), restored.view(0).waitingFor)
        restored.reject(3, id, Action.Discard(tile("5w")), RejectCode.STALE_DECISION)
        restored.reject(0, id + 1, Action.Hu, RejectCode.NOT_YOUR_TURN)
        restored.reject(3, id + 1, Action.Peng, RejectCode.ILLEGAL_ACTION)
        restored.discard(3, "5w")
        restored.passAll()
        assertEquals(tile("7p"), restored.view(0).myDrawn)
    }

    @Test
    fun r01MissingSuitRequiredAgainAfterDraw() {
        val round = playing(draws = "1349p", startingHands = listOf("5w 123456789s 126w 2p") + hands.drop(1))
        fun checkForced(code: String) {
            assertEquals(listOf<Action>(Action.Discard(tile(code))), round.view(0).legal)
            round.reject(0, round.decisionId, Action.Discard(tile("6w")), RejectCode.ILLEGAL_ACTION)
        }
        checkForced("2p")
        round.discard(0, "2p")
        round.passAll()
        for ((index, code) in listOf("1p", "3p", "4p").withIndex()) {
            round.discard(index + 1, code)
            round.passAll()
        }
        checkForced("9p")
    }

    @Test
    fun onlyPengHolderSeesTheChoiceAndPassIsPrivate() {
        val round = playing()
        round.discard(0, "5w")
        val views = List(4) { round.view(it) }
        assertTrue(views.all { it.waitingFor == listOf(1, 2, 3) })
        assertEquals(listOf(Action.Peng, Action.Pass), views[1].legal)
        // 除本人身份和暗手外，另外三家收到相同视图。
        val observers = listOf(0, 2, 3).map { views[it].copy(mySeat = 0, myHand = emptyList()) }
        assertEquals(1, observers.distinct().size)
        assertTrue(observers.first().legal.isEmpty())
        round.reject(2, round.decisionId, Action.Pass, RejectCode.NOT_YOUR_TURN)
        assertEquals(listOf<RoundEvent>(RoundEvent.Drew(1)), round.play(1, Action.Pass))
    }

    @Test
    fun r05PassSurvivesPengUntilOwnDraw() {
        val evaluator = TestEvaluator { input ->
            if (input.concealed[Tile.BAI.id] == 2 || input.melds.any { it.tile == Tile.BAI }) 3 else null
        }
        val round = playing(evaluator, "3z 8w 123p")
        round.discard(0, "5w")
        assertTrue(round.play(2, Action.Pass).isEmpty())
        assertEquals(listOf(1, 2, 3), round.view(0).waitingFor)
        assertTrue(round.view(2).legal.isEmpty())
        round.play(1, Action.Pass)
        assertTrue(round.view(2).passedHu)
        round.discard(1, "3z")
        round.play(2, Action.Peng)
        assertTrue(round.view(2).legal.all { it is Action.Discard })
        assertTrue(round.view(2).passedHu)
        round.discard(2, "1w")
        round.passAll()
        round.discard(3, "8w")
        assertFalse(Action.Hu in round.view(2).legal)
        round.passAll()
        assertTrue(round.view(2).passedHu)
        round.discard(0, "1p")
        round.passAll()
        round.discard(1, "2p")
        round.passAll()
        assertFalse(round.view(2).passedHu)
        assertTrue(Action.Hu in round.view(2).legal)
    }

    @Test
    fun r06EarlierWinnerAndTwoSimultaneousWinners() {
        val evaluator = TestEvaluator { input ->
            when {
                WinEvent.SELF_DRAW in input.events -> 4
                input.winTile != tile("5w") -> null
                input.concealed[Tile.BAI.id] == 2 -> 7
                else -> 9
            }
        }
        val round = playing(evaluator, "5w")
        round.play(0, Action.Hu)
        assertEquals(3, round.view(0).payments.size)
        round.discard(1, "5w")
        val id = round.decisionId
        assertEquals(listOf(2, 3), round.view(1).waitingFor)
        assertTrue(round.play(3, Action.Hu).isEmpty())
        round.reject(3, id, Action.Pass, RejectCode.NOT_YOUR_TURN)
        assertEquals(id, round.decisionId)
        assertEquals(listOf(2, 3), round.view(0).waitingFor)
        assertTrue(round.view(3).legal.isEmpty())
        assertTrue(Action.Hu in round.view(2).legal)
        val restored = LinshuiRounds(evaluator).restore(round.snapshot())
        val events = round.play(2, Action.Hu)
        assertEquals(events, restored.play(2, Action.Hu))
        assertEquals(round.result, restored.result)
        val result = assertNotNull(round.result)
        assertEquals(listOf(0, 2, 3), result.wins.map { it.seat })
        assertEquals(listOf(1, 2, 2), result.wins.map { it.order })
        assertEquals(listOf(12, -20, 3, 5), result.net)
        assertEquals(listOf(1 to 2, 1 to 3), result.payments.drop(3).map { it.from to it.to })
        assertEquals(1, result.nextDealer)
        assertTrue(result.chaJiao.isEmpty())
        assertEquals(RoundEvent.Ended(result), events.last())
        assertEquals(round.view(0), factory.restore(round.snapshot()).view(0))
        round.reject(2, id - 1, Action.Hu, RejectCode.ROUND_FINISHED)
    }

    @Test
    fun singleDiscardWinResumesAfterWinner() {
        val round = playing(LinshuiScoring, "9w")
        round.discard(0, "5w")
        round.play(2, Action.Hu)
        val events = round.play(1, Action.Pass)

        val win = assertIs<RoundEvent.Won>(events.first()).wins.single()
        assertEquals(0, win.fromSeat)
        assertEquals(2, win.seat)
        assertEquals(RoundEvent.Drew(3), events.last())
        val view = round.view(3)
        assertEquals(3, view.currentSeat)
        assertEquals(listOf(3), view.waitingFor)
        assertEquals(tile("9w"), view.myDrawn)
        assertEquals(RoundEvent.Discarded(3, tile("9w")), round.discard(3, "9w").first())
    }

    @Test
    fun scoresStayHiddenUntilOwnWinOrRoundEnd() {
        val evaluator = TestEvaluator { if (WinEvent.SELF_DRAW in it.events || it.winTile == tile("5w")) 5 else null }
        val round = playing(evaluator, "5w")
        val won = assertIs<RoundEvent.Won>(round.play(0, Action.Hu).first())
        val winner = round.view(0)
        assertFalse(winner.scoresHidden)
        assertEquals(won.wins.single(), winner.seats[0].won)
        assertEquals(3, winner.payments.size)
        assertEquals(won, won.visibleTo(winner))
        for (seat in 1..3) {
            val view = round.view(seat)
            assertTrue(view.scoresHidden)
            assertTrue(view.payments.isEmpty())
            val win = assertNotNull(view.seats[0].won)
            assertTrue(win.scoreHidden)
            assertEquals(0, win.score.total)
            assertEquals(won.wins.single().copy(score = win.score), win)
            assertEquals(RoundEvent.Won(listOf(win)), won.visibleTo(view))
        }
        // 后胡的人从本人胡牌起可以看到此前全部计番与收付，仍未胡的人看不到。
        round.discard(1, "5w")
        round.play(2, Action.Hu)
        round.passAll()
        assertEquals(won.wins.single(), round.view(2).seats[0].won)
        assertEquals(4, round.view(2).payments.size)
        assertTrue(round.view(1).seats[2].won!!.scoreHidden)
    }

    @Test
    fun handsAreShownOnlyToWinners() {
        val evaluator = TestEvaluator { if (WinEvent.SELF_DRAW in it.events) 5 else null }
        val round = playing(evaluator, "5w")
        for (seat in 0..3) assertTrue(round.view(seat).seats.all { it.hand == null && it.drawn == null })
        round.play(0, Action.Hu)
        val winner = round.view(0)
        assertNull(winner.seats[0].hand)
        for (seat in 1..3) {
            // 看到的与该玩家本人看到的一致，仍未胡的人看不到任何人的手牌。
            val own = round.view(seat)
            assertEquals(own.myHand, winner.seats[seat].hand)
            assertEquals(own.myDrawn, winner.seats[seat].drawn)
            assertTrue(own.seats.all { it.hand == null && it.drawn == null })
        }
        assertEquals(tile("5w"), winner.seats[1].drawn)
        assertTrue(winner.legal.isEmpty())
    }

    @Test
    fun laterPengSharesWinningDiscardAndDiscardsWithoutDrawing() {
        val starting = listOf(hands[0], hands[2], hands[1], hands[3])
        val round = playing(LinshuiScoring, "9w", starting)
        round.discard(0, "5w")
        assertTrue(round.play(2, Action.Peng).isEmpty())
        val restored = LinshuiRounds(LinshuiScoring).restore(round.snapshot())
        val events = round.play(1, Action.Hu)
        assertEquals(events, restored.play(1, Action.Hu))

        val win = assertIs<RoundEvent.Won>(events.first()).wins.single()
        assertEquals(1, win.seat)
        assertEquals(0, win.fromSeat)
        assertEquals(RoundEvent.Melded(2, Meld(MeldKind.PENG, win.tile, 0)), events.last())
        val view = round.view(2)
        assertEquals(listOf(2), view.waitingFor)
        assertNull(view.myDrawn)
        assertEquals(67, view.wallRemaining)
        assertTrue(view.seats[0].discards.isEmpty())
        assertEquals(0 to 1, round.view(1).payments.single().let { it.from to it.to })
        round.discard(2, "2z")
        round.passAll()
        assertEquals(tile("9w"), round.view(3).myDrawn)
    }

    @Test
    fun laterGangSharesWinningDiscardAndDrawsOnce() {
        val starting = listOf(hands[0], hands[2], "555w 123789w 456s 1z", hands[3])
        val round = playing(LinshuiScoring, "9w", starting)
        round.discard(0, "5w")
        round.play(1, Action.Hu)
        val events = round.play(2, Action.Gang(tile("5w")))

        val win = assertIs<RoundEvent.Won>(events.first()).wins.single()
        assertEquals(1, win.seat)
        assertEquals(RoundEvent.Melded(2, Meld(MeldKind.MING_GANG, win.tile, 0)), events[1])
        assertEquals(RoundEvent.Drew(2), events.last())
        val view = round.view(2)
        assertEquals(66, view.wallRemaining)
        assertEquals(tile("9w"), view.myDrawn)
        round.discard(2, "9w")
    }

    @Test
    fun earlierPengDiscardsThenSkipsToLaterWinnersNextSeatAcrossZero() {
        // 2 打五万，3 碰，0 无响应，1 胡。3 出完牌后应由 2 摸牌。
        val starting = listOf("23456789p 678p 22z", hands[2], hands[0], hands[1])
        val rounds = LinshuiRounds(LinshuiScoring)
        val round = rounds.start(RoundSetup(1, 2, fixedWall(2, starting, "9w")))
        repeat(4) { round.play(it, Action.DingQue(if (it == 0) Suit.WAN else Suit.TONG)) }
        round.discard(2, "5w")
        round.play(1, Action.Hu)
        val events = round.play(3, Action.Peng)
        assertEquals(1, assertIs<RoundEvent.Won>(events.first()).wins.single().seat)
        assertEquals(RoundEvent.Melded(3, Meld(MeldKind.PENG, tile("5w"), 2)), events.last())
        assertNull(round.view(3).myDrawn)

        val restored = rounds.restore(round.snapshot())
        for (game in listOf(round, restored)) {
            game.discard(3, "2z")
            assertTrue(Action.Peng in game.view(0).legal)
            assertEquals(RoundEvent.Drew(2), game.play(0, Action.Pass).single())
            assertEquals(listOf(2), game.view(2).waitingFor)
            assertEquals(tile("9w"), game.view(2).myDrawn)
        }
    }

    @Test
    fun earlierGangDrawsAndDiscardsBeforeWinnersNextSeatDraws() {
        val starting = hands.toMutableList()
        starting[1] = "555w 123789w 456s 1z"
        val round = playing(LinshuiScoring, "9w 1p", starting)
        round.discard(0, "5w")
        round.play(1, Action.Gang(tile("5w")))
        val events = round.play(2, Action.Hu)
        assertEquals(2, assertIs<RoundEvent.Won>(events.first()).wins.single().seat)
        assertEquals(RoundEvent.Melded(1, Meld(MeldKind.MING_GANG, tile("5w"), 0)), events[1])
        assertEquals(RoundEvent.Drew(1), events.last())
        assertEquals(tile("9w"), round.view(1).myDrawn)
        round.discard(1, "9w")
        round.passAll()
        assertEquals(tile("1p"), round.view(3).myDrawn)
    }

    @Test
    fun selfDrawAfterSharedGangResumesAfterSelfDrawer() {
        // 0 出牌，1 直杠，3 胡，1 杠上花。按 1 自摸的牌重新计算，轮到 2 而不是 0。
        val starting = hands.toMutableList()
        starting[1] = "555w 123789w 456s 1z"
        val round = playing(TestEvaluator { 5 }, "9w 1p", starting)
        round.discard(0, "5w")
        round.play(1, Action.Gang(tile("5w")))
        round.play(2, Action.Pass)
        assertEquals(RoundEvent.Drew(1), round.play(3, Action.Hu).last())
        assertEquals(RoundEvent.Drew(2), round.play(1, Action.Hu).last())
        assertEquals(tile("1p"), round.view(2).myDrawn)
    }

    @Test
    fun multipleWinnersShareOneDiscardWithPeng() {
        val round = playing(TestEvaluator { if (it.winTile == tile("5w")) 5 else null }, "9w")
        round.discard(0, "5w")
        round.play(3, Action.Hu)
        round.play(1, Action.Peng)
        val events = round.play(2, Action.Hu)
        val wins = assertIs<RoundEvent.Won>(events.first()).wins
        assertEquals(listOf(2, 3), wins.map { it.seat })
        assertEquals(listOf(1, 1), wins.map { it.order })
        assertEquals(RoundEvent.Melded(1, Meld(MeldKind.PENG, tile("5w"), 0)), events.last())
        assertEquals(listOf(0 to 2, 0 to 3), round.view(2).payments.map { it.from to it.to })
        round.discard(1, "2z")
        round.passAll()
        assertEquals(tile("9w"), round.view(0).myDrawn)
    }

    @Test
    fun multipleWinsWithoutMeldResumeAfterLastWinner() {
        val round = playing(TestEvaluator { 5 }, "9w")
        round.discard(0, "5w")
        round.play(3, Action.Hu)
        round.play(2, Action.Hu)
        val events = round.play(1, Action.Pass)
        val won = assertIs<RoundEvent.Won>(events.first())
        assertEquals(listOf(2, 3), won.wins.map { it.seat })
        assertEquals(RoundEvent.Drew(0), events.last())
        assertTrue(round.view(0).seats[1].melds.isEmpty())
        assertTrue(round.view(0).seats[0].discards.isEmpty())
        assertEquals(tile("9w"), round.view(0).myDrawn)
        round.play(0, Action.Hu)
        val result = assertNotNull(round.result)
        assertEquals(listOf(-5, -5, 5, 5), result.net)
        assertEquals(listOf(1, 1, 3), result.wins.map { it.order })
        assertEquals(0, result.nextDealer)
    }

    @Test
    fun multipleWinsFollowSeatOrderAcrossZeroAfterRestore() {
        // 2 出牌，按座次 3、1 胡，0 过。1 先点胡，最后用牌者仍是 1。
        val starting = hands.drop(2) + hands.take(2)
        val rounds = LinshuiRounds(TestEvaluator { if (it.winTile == tile("5w")) 5 else null })
        val round = rounds.start(RoundSetup(1, 2, fixedWall(2, starting, "9w")))
        repeat(4) { round.play(it, Action.DingQue(Suit.TONG)) }
        round.discard(2, "5w")
        round.play(1, Action.Hu)
        round.play(0, Action.Pass)
        val restored = rounds.restore(round.snapshot())
        val events = restored.play(3, Action.Hu)
        assertEquals(listOf(3, 1), assertIs<RoundEvent.Won>(events.first()).wins.map { it.seat })
        assertEquals(RoundEvent.Drew(2), events.last())
        assertEquals(listOf(2), restored.view(2).waitingFor)
        assertEquals(tile("9w"), restored.view(2).myDrawn)
        restored.discard(2, "9w")
    }

    @Test
    fun r07NoWinnerDealerRepeats() {
        val fans = listOf(3, 7, 9, 14)
        val evaluator = TestEvaluator(fans.map { TingResult(Tile.ZHONG, score(it)) })
        val round = LinshuiRounds(evaluator).start(RoundSetup(4, 3, fixedWall(3, hands.drop(1) + hands.first(), "")))
        repeat(4) { round.play(it, Action.DingQue(Suit.WAN)) }
        round.discardUntilLastDraw()
        val last = round.view(3).currentSeat
        round.play(last, round.view(last).legal.first())
        val result = assertNotNull(round.result)
        assertEquals(fans, result.chaJiao.map { it.fan })
        assertEquals(6, result.payments.size)
        assertEquals(listOf(-21, -5, 3, 23), result.net)
        assertEquals(3, result.nextDealer)
    }

    @Test
    fun r08OnlyRemainingPlayersCompareBestTing() {
        val waits = listOf(TingResult(Tile.ZHONG, score(3)), TingResult(Tile.FA, score(8)))
        val evaluator = TestEvaluator(listOf(null, waits.maxBy { it.score.total }, TingResult(Tile.BAI, score(8)))) {
            if (WinEvent.SELF_DRAW in it.events) 2 else null
        }
        val round = playing(evaluator)
        round.play(0, Action.Hu)
        round.discardUntilLastDraw()
        val last = round.view(0).currentSeat
        round.play(last, round.view(last).legal.filterIsInstance<Action.Discard>().first())
        val result = assertNotNull(round.result)
        assertEquals(3, evaluator.tingCalls)
        assertEquals(listOf(1, 2, 3), result.chaJiao.map { it.seat })
        assertEquals(listOf(0, 8, 8), result.chaJiao.map { it.fan })
        assertEquals(listOf(null, Tile.FA, Tile.BAI), result.chaJiao.map { it.tile })
        assertEquals(listOf(1 to 2, 1 to 3), result.payments.drop(3).map { it.from to it.to })
        assertEquals(listOf(6, -18, 6, 6), result.net)
        assertEquals(0, result.nextDealer)
    }

    @Test
    fun directGangDrawsAndClearsDeclinedHu() {
        val starting = hands.toMutableList()
        starting[1] = starting[1].replace("55w", "555w").replace("12z", "1z")
        val round = playing(TestEvaluator { 4 }, "4p", starting)
        round.discard(0, "5w")
        assertTrue(round.view(0).passedHu)
        round.play(1, Action.Gang(tile("5w")))
        assertTrue(round.view(1).passedHu)
        round.passAll()
        assertFalse(round.view(1).passedHu)
        assertEquals(tile("4p"), round.view(1).myDrawn)
        assertEquals(listOf(Meld(MeldKind.MING_GANG, tile("5w"), 0)), round.view(0).seats[1].melds)
    }

    @Test
    fun restoreBeforeEveryActionMatchesUninterruptedGame() {
        val real = LinshuiRounds(LinshuiScoring)
        val round = real.start(RoundSetup(9, 2, real.shuffledWall(709)))
        var restored = real.restore(round.snapshot())
        while (round.phase != Phase.FINISHED) {
            val seat = (0..3).last { round.view(it).legal.isNotEmpty() }
            val legal = round.view(seat).legal
            val action = legal.firstOrNull { it == Action.Hu || it is Action.Gang } ?: legal.first()
            assertEquals(round.play(seat, action), restored.play(seat, action))
            restored = real.restore(restored.snapshot())
            for (index in 0..3) assertEquals(round.view(index), restored.view(index))
        }
        assertEquals(round.result, restored.result)
    }

    private fun Round.reject(seat: Int, id: Int, action: Action, code: RejectCode) {
        val before = snapshot()
        assertEquals(code, assertIs<ApplyResult.Rejected>(apply(seat, id, action)).code)
        assertEquals(before, snapshot())
    }
}
