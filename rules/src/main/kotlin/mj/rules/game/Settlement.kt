package mj.rules.game

import mj.rules.api.ChaJiaoRecord
import mj.rules.api.FinalHand
import mj.rules.api.HandEvaluator
import mj.rules.api.Payment
import mj.rules.api.RoundResult
import mj.rules.api.SEATS
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.rules.api.WinRecord

internal fun State.recordWins(tile: Tile, winners: List<Int>, from: Int?): List<WinRecord> {
    // 同一张牌并列，之后按已胡人数排位。
    val order = wins.size + 1
    val newWins = winners.map { seat ->
        val score = checkNotNull(decisions.getValue(seat).score)
        val payers = if (from == null) active - seat else listOf(from)
        val kind = if (from == null) "自摸" else "点炮"
        for (payer in payers) {
            payments += Payment(payer, seat, score.total, "$kind ${score.pattern} ${score.total}番")
        }
        WinRecord(seat, tile, from, score, order)
    }
    wins += newWins
    return newWins
}

internal fun State.settle(evaluator: HandEvaluator): RoundResult {
    val chaJiao = if (exhausted) checkTing(evaluator) else emptyList()
    val net = MutableList(SEATS) { 0 }
    for (payment in payments) {
        net[payment.from] -= payment.amount
        net[payment.to] += payment.amount
    }
    // 暂定：多次一炮多响取最后一次，抢杠多人胡也按一炮多响处理。
    val multiple = wins.groupBy { it.order }.values.lastOrNull { it.size > 1 }
    val nextDealer = multiple?.first()?.fromSeat ?: wins.firstOrNull()?.seat ?: setup.dealer
    return RoundResult(setup.roundNo, wins.toList(), chaJiao, payments.toList(), net, nextDealer, finalHands())
}

private fun State.finalHands() = players.mapIndexed { seat, player ->
    // 自摸的胡张仍在手牌中，点炮和抢杠的不在，统一为不含胡张。
    val selfDrawn = wins.find { it.seat == seat && it.fromSeat == null }?.tile
    val tiles = player.hand.sorted()
    FinalHand(if (selfDrawn == null) tiles else tiles - selfDrawn, player.melds.toList(), checkNotNull(player.missing))
}

private fun State.checkTing(evaluator: HandEvaluator): List<ChaJiaoRecord> {
    val records = active.map { seat ->
        val player = players[seat]
        val ting = evaluator.bestTing(Tiles.counts(player.hand), player.melds.toList(), checkNotNull(player.missing))
        ChaJiaoRecord(seat, ting?.score?.total ?: 0, ting?.tile, ting?.score)
    }
    for ((i, first) in records.withIndex()) {
        for (second in records.drop(i + 1)) {
            if (first.fan == second.fan) continue
            val (low, high) = if (first.fan < second.fan) first to second else second to first
            val amount = high.fan - low.fan
            payments += Payment(low.seat, high.seat, amount, "查叫补差 ${high.fan}−${low.fan}＝${amount}番")
        }
    }
    return records
}
