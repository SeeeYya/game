package mj.rules.game

import mj.rules.api.Action
import mj.rules.api.ApplyResult
import mj.rules.api.HandEvaluator
import mj.rules.api.HandInput
import mj.rules.api.HandScore
import mj.rules.api.Meld
import mj.rules.api.MeldKind
import mj.rules.api.Phase
import mj.rules.api.RejectCode
import mj.rules.api.Round
import mj.rules.api.RoundEvent
import mj.rules.api.RoundView
import mj.rules.api.SEATS
import mj.rules.api.SeatView
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.rules.api.WinEvent

// 暂定：自摸时选择出牌或杠也算过手胡。实际补摸与正常摸牌同样解除。
private const val PASS_ON_DECLINED_SELF_DRAW = true

internal class LinshuiRound(private val state: State, private val evaluator: HandEvaluator) : Round {
    private val players = state.players
    private val current get() = players[state.current]
    private val events = mutableListOf<RoundEvent>()
    override val roundNo get() = state.setup.roundNo
    override val phase get() = state.phase
    override val result get() = state.result
    override val decisionId get() = state.decisionId

    override fun snapshot() = state.snapshot()

    override fun view(seat: Int): RoundView {
        val player = players[seat]
        val decision = state.decisions[seat]?.takeIf { it.answer == null }
        // 响应窗口只公开出牌者以外的在局座位，不能从列表推断谁有选项或已作答。
        val waiting = when (phase) {
            Phase.DING_QUE -> state.decisions.filterValues { it.answer == null }.keys.toList()
            Phase.PLAYING -> if (state.current in state.decisions) listOf(state.current) else othersInOrder()
            Phase.FINISHED -> emptyList()
        }
        // 与线下一致，胡牌不报牌型和番数。本人胡牌或局末才公开，收付金额等于番数，一并隐藏。
        val won = state.wins.any { it.seat == seat }
        val open = phase == Phase.FINISHED || won
        return RoundView(
            roundNo = roundNo,
            mySeat = seat,
            dealer = state.setup.dealer,
            phase = phase,
            decisionId = decisionId,
            wallRemaining = Tile.TOTAL - state.cursor,
            currentSeat = state.current,
            myHand = player.hand.sorted(),
            myDrawn = state.drawn.takeIf { seat == state.current },
            seats = players.mapIndexed { index, other ->
                val watched = won && index != seat
                SeatView(
                    index, other.hand.size, other.melds.toList(), other.discards.toList(),
                    other.missing.takeIf { seat == index || phase != Phase.DING_QUE },
                    other.missing != null, state.wins.find { it.seat == index }?.let { if (open) it else it.concealed() },
                    other.hand.sorted().takeIf { watched },
                    state.drawn.takeIf { watched && index == state.current },
                )
            },
            lastDiscard = state.lastDiscardSeat?.let { players[it].discards.last() },
            lastDiscardSeat = state.lastDiscardSeat,
            robTile = state.robTile,
            robSeat = state.current.takeIf { state.robTile != null },
            legal = decision?.legal?.toList().orEmpty(),
            waitingFor = waiting,
            passedHu = player.passedHu,
            payments = if (open) state.payments.toList() else emptyList(),
            result = result,
        )
    }

    override fun apply(seat: Int, decisionId: Int, action: Action): ApplyResult {
        if (phase == Phase.FINISHED) return ApplyResult.Rejected(RejectCode.ROUND_FINISHED, "本局已结束")
        if (decisionId != this.decisionId) return ApplyResult.Rejected(RejectCode.STALE_DECISION, "决策已过期")
        val decision = state.decisions[seat]
        if (decision == null || decision.answer != null) {
            return ApplyResult.Rejected(RejectCode.NOT_YOUR_TURN, "当前无需该座位操作")
        }
        if (action !in decision.legal) return ApplyResult.Rejected(RejectCode.ILLEGAL_ACTION, "当前不能执行该操作")

        events.clear()
        decision.answer = action
        when {
            action is Action.DingQue -> {
                players[seat].missing = action.suit
                if (allAnswered()) {
                    events += RoundEvent.DingQueDone(players.map { checkNotNull(it.missing) })
                    state.phase = Phase.PLAYING
                    beginTurn()
                }
            }
            seat != state.current -> {
                // 有胡权而选碰、直杠同样视作放过。碰牌不解除，直杠要等实际补摸。
                if (decision.score != null && action != Action.Hu) players[seat].passedHu = true
                if (allAnswered()) resolveResponses()
            }
            action == Action.Hu -> {
                win(checkNotNull(state.drawn), listOf(seat), null)
            }
            else -> {
                if (PASS_ON_DECLINED_SELF_DRAW && decision.score != null) current.passedHu = true
                when (action) {
                    is Action.Discard -> discard(action.tile)
                    is Action.Gang -> ownGang(action.tile)
                    else -> error("未知的本人回合操作 $action")
                }
            }
        }
        return ApplyResult.Ok(events.toList())
    }

    private fun allAnswered() = state.decisions.values.all { it.answer != null }

    private fun beginTurn() {
        val hand = current.hand.distinct().sorted()
        val missing = hand.filter { it.suit == current.missing }
        val legal = mutableListOf<Action>()
        missing.ifEmpty { hand }.mapTo(legal) { Action.Discard(it) }

        // 碰后没有摸牌，只能出牌。庄家的第十四张视为起手摸牌。
        val drawn = state.drawn
        var score: HandScore? = null
        if (drawn != null) {
            if (!state.exhausted) {
                for (tile in hand) {
                    if (tile.suit == current.missing) continue
                    if (current.hand.count { it == tile } == 4 || hasPeng(tile)) legal += Action.Gang(tile)
                }
            }
            val flags = buildSet {
                add(WinEvent.SELF_DRAW)
                if (state.afterGang) add(WinEvent.GANG_SHANG_HUA)
                if (state.exhausted) add(WinEvent.HAI_DI_LAO)
            }
            score = evaluate(current, drawn, flags)
            if (score != null) legal += Action.Hu
        }
        state.decisionId++
        state.decisions = mapOf(state.current to Decision(legal, score))
    }

    private fun evaluate(player: Player, tile: Tile, flags: Set<WinEvent>): HandScore? {
        if (player.passedHu) return null
        val counts = Tiles.counts(player.hand)
        if (WinEvent.SELF_DRAW !in flags) counts[tile.id]++
        return evaluator.evaluate(HandInput(counts, player.melds.toList(), checkNotNull(player.missing), tile, flags))
    }

    private fun discard(tile: Tile) {
        current.hand.remove(tile)
        current.discards += tile
        state.drawn = null
        state.lastDiscardSeat = state.current
        events += RoundEvent.Discarded(state.current, tile)
        val flags = buildSet {
            if (state.afterGang) add(WinEvent.GANG_SHANG_PAO)
            if (state.exhausted) add(WinEvent.HAI_DI_PAO)
        }
        if (!openResponses(tile, flags)) advance()
    }

    private fun hasPeng(tile: Tile) = current.melds.any { it.kind == MeldKind.PENG && it.tile == tile }

    private fun ownGang(tile: Tile) {
        if (!hasPeng(tile)) {
            state.lastDiscardSeat = null
            meld(MeldKind.AN_GANG, tile)
        } else if (openResponses(tile, setOf(WinEvent.QIANG_GANG))) {
            state.robTile = tile
        } else {
            state.lastDiscardSeat = null
            meld(MeldKind.BU_GANG, tile)
        }
    }

    private fun openResponses(tile: Tile, flags: Set<WinEvent>): Boolean {
        val choices = mutableMapOf<Int, Decision>()
        for (seat in othersInOrder()) {
            val player = players[seat]
            val score = evaluate(player, tile, flags)
            val legal = mutableListOf<Action>()
            if (score != null) legal += Action.Hu
            if (WinEvent.QIANG_GANG !in flags && !state.exhausted && tile.suit != player.missing) {
                val count = player.hand.count { it == tile }
                if (count >= 2) legal += Action.Peng
                if (count == 3) legal += Action.Gang(tile)
            }
            if (legal.isNotEmpty()) choices[seat] = Decision(legal + Action.Pass, score)
        }
        if (choices.isEmpty()) return false
        state.decisionId++
        state.decisions = choices
        return true
    }

    private fun resolveResponses() {
        // 决策按出牌人的下家起依次插入，与各家点击的先后无关。
        val claims = state.decisions.filterValues { it.answer != Action.Pass }
        val winners = claims.filterValues { it.answer == Action.Hu }.keys.toList()
        val robTile = state.robTile
        state.robTile = null
        if (robTile != null) {
            if (winners.isEmpty()) {
                meld(MeldKind.BU_GANG, robTile)
            } else {
                current.hand.remove(robTile)
                state.drawn = null
                win(robTile, winners, state.current)
            }
            return
        }

        if (claims.isEmpty()) {
            advance()
            return
        }
        val from = state.current
        val tile = current.discards.removeLast()
        state.lastDiscardSeat = null
        // 同一张弃牌只从牌河取一次。先按原出牌人结算，再由碰杠者完成本回合。
        if (winners.isNotEmpty()) {
            events += RoundEvent.Won(state.recordWins(tile, winners, from))
        }
        val meldClaim = claims.entries.firstOrNull { it.value.answer != Action.Hu }
        val lastClaimant = claims.keys.last()
        if (meldClaim == null) {
            advance(lastClaimant)
            return
        }
        state.current = meldClaim.key
        state.resumeAfterMeld = lastClaimant.takeUnless { it == state.current }
        val kind = if (meldClaim.value.answer == Action.Peng) MeldKind.PENG else MeldKind.MING_GANG
        meld(kind, tile, from)
    }

    private fun meld(kind: MeldKind, tile: Tile, from: Int? = null) {
        val count = when (kind) {
            MeldKind.PENG -> 2
            MeldKind.MING_GANG -> 3
            MeldKind.AN_GANG -> 4
            MeldKind.BU_GANG -> 1
        }
        repeat(count) { current.hand.remove(tile) }
        val meld = if (kind == MeldKind.BU_GANG) {
            val index = current.melds.indexOfFirst { it.tile == tile }
            val upgraded = current.melds[index].copy(kind = kind)
            current.melds[index] = upgraded
            upgraded
        } else {
            Meld(kind, tile, from).also { current.melds += it }
        }
        events += RoundEvent.Melded(state.current, meld)
        if (meld.kind.isGang) {
            draw(state.current, afterGang = true)
        } else {
            state.afterGang = false
            beginTurn()
        }
    }

    private fun win(tile: Tile, winners: List<Int>, from: Int?) {
        events += RoundEvent.Won(state.recordWins(tile, winners, from))
        // 多人抢同一张补杠也按一炮多响轮转。
        advance(if (winners.size > 1) winners.last() else state.current)
    }

    private fun othersInOrder(after: Int = state.current): List<Int> {
        val active = state.active
        return (1 until SEATS).map { (after + it) % SEATS }.filter { it in active }
    }

    private fun advance(after: Int = state.resumeAfterMeld ?: state.current) {
        state.resumeAfterMeld = null
        if (state.active.size == 1 || state.exhausted) {
            state.phase = Phase.FINISHED
            state.decisions = emptyMap()
            val result = state.settle(evaluator)
            state.result = result
            events += RoundEvent.Ended(result)
        } else {
            draw(othersInOrder(after).first(), afterGang = false)
        }
    }

    private fun draw(seat: Int, afterGang: Boolean) {
        state.current = seat
        state.afterGang = afterGang
        val tile = state.setup.wall[state.cursor++]
        state.drawn = tile
        current.hand += tile
        current.passedHu = false
        events += RoundEvent.Drew(seat)
        beginTurn()
    }
}
