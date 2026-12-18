package mj.server

import mj.rules.api.Action
import mj.rules.api.RoundSetup
import mj.rules.api.Suit
import mj.rules.api.Tiles
import mj.server.room.Bot
import kotlin.test.Test
import kotlin.test.assertEquals

class BotTest {
    private val view = FakeRounds.start(RoundSetup(1, 0, FakeRounds.shuffledWall(17))).view(0)

    @Test
    fun choosesLeastFrequentSuitAndPrioritizesWinsAndGangs() {
        val hand = Tiles.parse("12345w 123s 12p 123z")
        val gang = Action.Gang(hand.first())
        assertEquals(Action.DingQue(Suit.TONG), Bot.choose(view.copy(myHand = hand)))
        val choices = listOf(Action.Pass, Action.Peng, gang)
        assertEquals(gang, Bot.choose(view.copy(legal = choices)))
        assertEquals(Action.Hu, Bot.choose(view.copy(legal = choices + Action.Hu)))
    }

    @Test
    fun discardsMissingSuitThenSingleHonorThenIsolatedTerminal() {
        val seats = view.seats.toMutableList()
        seats[0] = seats[0].copy(missingSuit = Suit.TONG)
        fun checkDiscard(hand: String, expected: String) {
            val tiles = Tiles.parse(hand)
            val state = view.copy(seats = seats, myHand = tiles, legal = tiles.distinct().map(Action::Discard))
            assertEquals(Action.Discard(Tiles.parse(expected).single()), Bot.choose(state))
        }
        checkDiscard("1456w 123s 5p 122z", "5p")
        checkDiscard("1456w 123s 122z", "1z")
        checkDiscard("1456w 123s 22z", "1w")
    }
}
