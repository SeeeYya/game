package mj.server

import kotlinx.serialization.Serializable
import mj.rules.api.Action
import mj.rules.api.ApplyResult
import mj.rules.api.Payment
import mj.rules.api.Phase
import mj.rules.api.RejectCode
import mj.rules.api.Round
import mj.rules.api.RoundEvent
import mj.rules.api.RoundFactory
import mj.rules.api.RoundResult
import mj.rules.api.RoundSetup
import mj.rules.api.RoundView
import mj.rules.api.SEATS
import mj.rules.api.SeatView
import mj.rules.api.Suit
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.shared.MjJson
import kotlin.random.Random

/** 四人共用一次定缺决策，随后每人出一张，固定收付。快照包含未公开的牌墙。 */
internal object FakeRounds : RoundFactory {
    override fun start(setup: RoundSetup) = FakeRound(setup)
    override fun restore(snapshot: String): Round = MjJson.decodeFromString<FakeRound>(snapshot)
    override fun shuffledWall(seed: Long) = List(Tile.COPIES) { Tile.ALL }.flatten().shuffled(Random(seed))
}

@Serializable
internal class FakeRound(
    private val setup: RoundSetup,
    private val choices: MutableList<Suit?> = MutableList(SEATS) { null },
    private val discards: MutableList<Tile> = mutableListOf(),
) : Round {
    override val roundNo get() = setup.roundNo
    override val decisionId get() = if (phase == Phase.DING_QUE) 1 else discards.size + 2
    override val phase get() = when {
        choices.contains(null) -> Phase.DING_QUE
        discards.size < SEATS -> Phase.PLAYING
        else -> Phase.FINISHED
    }
    override val result get() = if (phase != Phase.FINISHED) null else RoundResult(
        roundNo, emptyList(), emptyList(), listOf(Payment(1, 0, roundNo, "测试收付")),
        listOf(roundNo, -roundNo, 0, 0), (setup.dealer + 1) % SEATS,
    )

    private fun hand(seat: Int) = Tiles.parse(listOf("11w", "22s", "33p", "11z")[seat]).drop(
        if (seat < discards.size) 1 else 0
    )

    override fun view(seat: Int): RoundView {
        val waiting = when (phase) {
            Phase.DING_QUE -> choices.indices.filter { choices[it] == null }
            Phase.PLAYING -> listOf(discards.size)
            Phase.FINISHED -> emptyList()
        }
        val legal = when {
            seat !in waiting -> emptyList()
            phase == Phase.DING_QUE -> Suit.NUMBERED.map(Action::DingQue)
            else -> listOf(Action.Discard(hand(seat).first()))
        }
        val seats = choices.indices.map {
            val suit = if (phase != Phase.DING_QUE || it == seat) choices[it] else null
            SeatView(it, hand(it).size, emptyList(), listOfNotNull(discards.getOrNull(it)), suit, choices[it] != null, null)
        }
        return RoundView(
            roundNo, seat, setup.dealer, phase, decisionId, 112, discards.size,
            hand(seat), null, seats, discards.lastOrNull(), discards.lastIndex.takeIf { it >= 0 },
            legal, waiting, false, emptyList(), result,
        )
    }

    override fun apply(seat: Int, decisionId: Int, action: Action): ApplyResult {
        if (decisionId != this.decisionId) return ApplyResult.Rejected(RejectCode.STALE_DECISION, "过期")
        val legal = view(seat).legal
        if (legal.isEmpty()) return ApplyResult.Rejected(RejectCode.NOT_YOUR_TURN, "请等待")
        if (action !in legal) return ApplyResult.Rejected(RejectCode.ILLEGAL_ACTION, "非法操作")
        val events = mutableListOf<RoundEvent>()
        when (action) {
            is Action.DingQue -> {
                choices[seat] = action.suit
                if (null !in choices) events += RoundEvent.DingQueDone(choices.filterNotNull())
            }
            is Action.Discard -> {
                discards += action.tile
                events += RoundEvent.Discarded(seat, action.tile)
                result?.let { events += RoundEvent.Ended(it) }
            }
            else -> error("测试状态机不支持该动作")
        }
        return ApplyResult.Ok(events)
    }

    override fun snapshot() = MjJson.encodeToString(this)
}
