package mj.rules.game

import java.util.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import mj.rules.api.Action
import mj.rules.api.HandEvaluator
import mj.rules.api.HandScore
import mj.rules.api.Meld
import mj.rules.api.Payment
import mj.rules.api.Phase
import mj.rules.api.Round
import mj.rules.api.RoundFactory
import mj.rules.api.RoundResult
import mj.rules.api.RoundSetup
import mj.rules.api.SEATS
import mj.rules.api.Suit
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.rules.api.WinRecord

private const val HAND_SIZE = 13
private const val DEALER_EXTRA = SEATS * HAND_SIZE

class LinshuiRounds(private val evaluator: HandEvaluator) : RoundFactory {
    override fun start(setup: RoundSetup): Round {
        require(setup.dealer in 0 until SEATS)
        require(Tiles.counts(setup.wall).all { it == Tile.COPIES }) { "牌墙须每种牌各四张" }
        val players = List(SEATS) { seat ->
            val start = (seat - setup.dealer + SEATS) % SEATS * HAND_SIZE
            Player(setup.wall.subList(start, start + HAND_SIZE).toMutableList())
        }
        players[setup.dealer].hand += setup.wall[DEALER_EXTRA]
        return LinshuiRound(State(setup.copy(wall = setup.wall.toList()), players), evaluator)
    }

    override fun restore(snapshot: String): Round = LinshuiRound(Json.decodeFromString<State>(snapshot), evaluator)

    override fun shuffledWall(seed: Long): List<Tile> {
        val random = Random(seed)
        val wall = Tile.ALL.flatMap { tile -> List(Tile.COPIES) { tile } }.toMutableList()
        for (i in wall.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tile = wall[i]
            wall[i] = wall[j]
            wall[j] = tile
        }
        return wall
    }
}

@Serializable
internal class Player(val hand: MutableList<Tile>) {
    val melds = mutableListOf<Meld>()
    val discards = mutableListOf<Tile>()
    var missing: Suit? = null
    var passedHu = false
}

/** 同一窗口的选项、胡牌分值在开窗时确定，按座次结算，不依赖网络响应顺序。 */
@Serializable
internal class Decision(val legal: List<Action>, val score: HandScore? = null) {
    var answer: Action? = null
}

@Serializable
internal class State(val setup: RoundSetup, val players: List<Player>) {
    var phase = Phase.DING_QUE
    var decisionId = 1
    var decisions = players.indices.associateWith { Decision(Suit.NUMBERED.map(Action::DingQue)) }
    var current = setup.dealer
    var cursor = DEALER_EXTRA + 1
    var drawn: Tile? = setup.wall[DEALER_EXTRA]
    var afterGang = false
    /** 同一弃牌既胡又碰杠时，碰杠者出牌无人接手后，从最后用牌的座位继续。 */
    var resumeAfterMeld: Int? = null
    var lastDiscardSeat: Int? = null
    var robTile: Tile? = null
    val wins = mutableListOf<WinRecord>()
    val payments = mutableListOf<Payment>()
    var result: RoundResult? = null

    val exhausted get() = cursor == setup.wall.size
    val active get() = players.indices.filter { seat -> wins.none { it.seat == seat } }

    fun snapshot(): String = Json.encodeToString(this)
}
