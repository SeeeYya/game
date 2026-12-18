package mj.rules.game

import kotlin.test.assertIs
import mj.rules.api.Action
import mj.rules.api.ApplyResult
import mj.rules.api.HandEvaluator
import mj.rules.api.HandInput
import mj.rules.api.HandScore
import mj.rules.api.Meld
import mj.rules.api.Phase
import mj.rules.api.Round
import mj.rules.api.RoundEvent
import mj.rules.api.RoundSetup
import mj.rules.api.SEATS
import mj.rules.api.ScoreItem
import mj.rules.api.Suit
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.rules.api.TingResult

internal fun tile(code: String) = Tiles.parse(code).single()

internal fun fixedWall(dealer: Int, hands: List<String>, draws: String): List<Tile> {
    require(dealer in 0 until SEATS && hands.size == SEATS)
    val bySeat = hands.mapIndexed { seat, text ->
        Tiles.parse(text).also { require(it.size == if (seat == dealer) 14 else 13) { "座位 $seat 牌数错误" } }
    }
    val wall = mutableListOf<Tile>()
    repeat(SEATS) { wall += bySeat[(dealer + it) % SEATS].take(13) }
    wall += bySeat[dealer].last()
    wall += Tiles.parse(draws)
    val counts = Tiles.counts(wall)
    for (tile in Tile.ALL) {
        require(counts[tile.id] <= Tile.COPIES) { "$tile 超过四张" }
        repeat(Tile.COPIES - counts[tile.id]) { wall += tile }
    }
    return wall
}

internal val hands = listOf(
    "5w 123456789s 123w 1z",
    "55w 123789w 456s 12z",
    "123w 789s 234s 67w 33z",
    "123456789p 678p 2z",
)

internal fun score(fan: Int) = HandScore("测试牌型", listOf(ScoreItem("测试牌型", fan)), fan)

internal class TestEvaluator(
    private val ting: List<TingResult?> = emptyList(),
    private val fan: (HandInput) -> Int? = { null },
) : HandEvaluator {
    var tingCalls = 0
        private set

    override fun evaluate(input: HandInput): HandScore? = fan(input)?.let(::score)

    override fun bestTing(concealed: IntArray, melds: List<Meld>, missingSuit: Suit): TingResult? =
        ting.getOrNull(tingCalls++)
}

internal fun Round.play(seat: Int, action: Action): List<RoundEvent> {
    val result = apply(seat, decisionId, action)
    return assertIs<ApplyResult.Ok>(result, "座位 $seat 操作 $action，可选 ${view(seat).legal}").events
}

internal fun Round.discard(seat: Int, code: String) = play(seat, Action.Discard(tile(code)))

internal fun Round.passAll() {
    for (seat in view(0).waitingFor) {
        if (Action.Pass in view(seat).legal) play(seat, Action.Pass)
    }
}

internal fun playing(
    evaluator: HandEvaluator = TestEvaluator(),
    draws: String = "",
    startingHands: List<String> = hands,
): Round {
    val round = LinshuiRounds(evaluator).start(RoundSetup(1, 0, fixedWall(0, startingHands, draws)))
    for (seat in 0 until SEATS) round.play(seat, Action.DingQue(if (seat == 3) Suit.WAN else Suit.TONG))
    return round
}

internal fun Round.discardUntilLastDraw() {
    while (phase == Phase.PLAYING && view(0).wallRemaining > 0) {
        val seat = view(0).currentSeat
        val legal = view(seat).legal
        if (legal.isEmpty()) passAll() else play(seat, legal.filterIsInstance<Action.Discard>().first())
    }
}
