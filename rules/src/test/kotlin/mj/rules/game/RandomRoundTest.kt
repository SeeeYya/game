package mj.rules.game

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import mj.rules.api.Action
import mj.rules.api.HandEvaluator
import mj.rules.api.MeldKind
import mj.rules.api.Phase
import mj.rules.api.RoundEvent
import mj.rules.api.RoundSetup
import mj.rules.api.RoundView
import mj.rules.api.SEATS
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.rules.api.WinEvent
import mj.rules.scoring.LinshuiScoring

class RandomRoundTest {
    @Test
    fun thousandSeedsWithTestEvaluator() {
        // 字牌作胡张，增加随机选择放过、多人胡、提前结束的覆盖率。
        simulate(TestEvaluator { input ->
            if (input.winTile.isHonor && Tile.ALL.none { it.suit == input.missingSuit && input.concealed[it.id] > 0 }) {
                2 + input.events.size
            } else {
                null
            }
        })
    }

    @Test
    fun thousandSeedsWithFrequentRobbery() {
        // 补杠必可抢，杠后常可自摸或点炮，覆盖抢杠和杠后胡牌的轮转。
        simulate(TestEvaluator { input ->
            val afterGang = input.events.any { it == WinEvent.GANG_SHANG_HUA || it == WinEvent.GANG_SHANG_PAO }
            if (WinEvent.QIANG_GANG in input.events || afterGang && input.winTile.id % 3 == 0) 5 else null
        })
    }

    @Test
    fun thousandSeedsWithLinshuiScoring() = simulate(LinshuiScoring)

    private fun simulate(evaluator: HandEvaluator) {
        val factory = LinshuiRounds(evaluator)
        repeat(1000) { seed ->
            val random = Random(seed)
            val dealer = seed % SEATS
            val wall = factory.shuffledWall(seed.toLong())
            assertEquals(wall, factory.shuffledWall(seed.toLong()))
            val round = factory.start(RoundSetup(1, dealer, wall))
            val table = Table(dealer, wall)
            var steps = 0
            while (true) {
                val views = List(SEATS) { round.view(it) }
                table.verify(views)
                if (round.phase == Phase.FINISHED) break
                check(++steps < 500) { "未结束 seed=$seed" }
                // waitingFor 在响应窗口内不点名，实际需要决定的座位以 legal 为准。
                val deciding = views.filter { it.legal.isNotEmpty() }.map { it.mySeat }
                val seat = deciding.random(random)
                val view = views[seat]
                val action = view.legal.random(random)
                val id = round.decisionId
                val remaining = deciding - seat
                val events = round.play(seat, action)
                if (remaining.isNotEmpty()) {
                    check(round.decisionId == id && round.view(seat).legal.isEmpty())
                    check(remaining.all { round.view(it).legal.isNotEmpty() })
                } else if (round.phase != Phase.FINISHED) {
                    check(round.decisionId == id + 1)
                }
                table.update(events)
            }
            val result = assertNotNull(round.result)
            assertEquals(0, result.net.sum(), "seed=$seed")
            val net = MutableList(SEATS) { 0 }
            for (payment in result.payments) {
                check(payment.amount > 0 && payment.from != payment.to)
                net[payment.from] -= payment.amount
                net[payment.to] += payment.amount
            }
            assertEquals(net, result.net)
            check(result.wins.size == 3 || round.view(0).wallRemaining == 0)
            for ((seat, final) in result.hands.withIndex()) {
                val view = round.view(seat)
                val win = result.wins.find { it.seat == seat }
                assertEquals(view.seats[seat].melds, final.melds)
                assertEquals(view.seats[seat].missingSuit, final.missingSuit)
                assertEquals(13, final.tiles.size + final.melds.size * 3, "seed=$seed")
                assertEquals(view.myHand, if (win != null && win.fromSeat == null) (final.tiles + win.tile).sorted() else final.tiles)
            }
            assertEquals(SEATS, result.hands.size)
        }
    }

    // 只用初始牌序和公开事件另记手牌，与四个裁剪视图逐步互验。
    private class Table(dealer: Int, private val wall: List<Tile>) {
        private val hands = List(SEATS) { seat ->
            val start = (seat - dealer + SEATS) % SEATS * 13
            wall.subList(start, start + 13).toMutableList()
        }
        private var cursor = 53
        private var discardPending = false
        private var drawn: Tile? = wall[52]
        private val winsSharingMeld = mutableSetOf<Int>()
        private val active = (0 until SEATS).toMutableSet()
        private var lastUser = dealer

        init {
            hands[dealer] += wall[52]
        }

        // 每张牌按来源起的座次取最后一位用牌者，除杠后补摸外，都由其下一位在局玩家摸牌。
        private fun verifyTurn(events: List<RoundEvent>) {
            val wins = events.filterIsInstance<RoundEvent.Won>().flatMap { it.wins }
            val melded = events.filterIsInstance<RoundEvent.Melded>().singleOrNull()
            val claim = melded?.takeIf { it.meld.kind == MeldKind.PENG || it.meld.kind == MeldKind.MING_GANG }
            val users = wins.map { it.seat } + listOfNotNull(claim?.seat)
            if (users.isNotEmpty()) {
                val source = wins.firstOrNull()?.let { it.fromSeat ?: it.seat } ?: checkNotNull(claim?.meld?.fromSeat)
                lastUser = users.maxBy { (it - source + SEATS) % SEATS }
            }
            active -= wins.map { it.seat }.toSet()
            val drew = events.filterIsInstance<RoundEvent.Drew>().singleOrNull() ?: return
            if (melded != null) {
                assertEquals(melded.seat, drew.seat)
            } else {
                val next = (1..SEATS).map { (lastUser + it) % SEATS }.first { it in active }
                assertEquals(next, drew.seat, "最后用牌者 $lastUser，事件 $events")
                lastUser = drew.seat
            }
        }

        fun update(events: List<RoundEvent>) {
            verifyTurn(events)
            val won = events.filterIsInstance<RoundEvent.Won>().singleOrNull()
            if (won != null && events.any { it is RoundEvent.Melded }) {
                winsSharingMeld += won.wins.first().order
            }
            for (event in events) {
                when (event) {
                    is RoundEvent.Drew -> {
                        val tile = wall[cursor++]
                        hands[event.seat] += tile
                        drawn = tile
                        discardPending = false
                    }
                    is RoundEvent.Discarded -> {
                        check(hands[event.seat].remove(event.tile))
                        drawn = null
                        discardPending = true
                    }
                    is RoundEvent.Melded -> {
                        val count = when (event.meld.kind) {
                            MeldKind.PENG -> 2
                            MeldKind.MING_GANG -> 3
                            MeldKind.AN_GANG -> 4
                            MeldKind.BU_GANG -> 1
                        }
                        repeat(count) { check(hands[event.seat].remove(event.meld.tile)) }
                        discardPending = false
                    }
                    is RoundEvent.Won -> {
                        val first = event.wins.first()
                        val from = first.fromSeat
                        if (from != null && !discardPending) {
                            check(hands[from].remove(first.tile))
                            drawn = null
                        }
                        discardPending = false
                    }
                    else -> Unit
                }
            }
        }

        fun verify(views: List<RoundView>) {
            val public = views.first()
            check(public.wallRemaining == wall.size - cursor)
            val counts = Tiles.counts(wall.subList(cursor, wall.size))
            // 一牌多用时实体牌已算在碰杠中，同一批胡牌共用该张。
            val claimed = winsSharingMeld.toMutableSet()
            for ((seat, view) in views.withIndex()) {
                check(view.mySeat == seat && view.myHand == hands[seat].sorted())
                check(view.myDrawn == drawn.takeIf { seat == public.currentSeat })
                check(view.waitingFor == public.waitingFor)
                if (view.legal.isNotEmpty()) check(seat in view.waitingFor)
                check(view.legal.distinct().size == view.legal.size)
                for (other in view.seats) {
                    check(other.handCount == hands[other.seat].size)
                    if (view.phase == Phase.DING_QUE && other.seat != seat) check(other.missingSuit == null)
                }
                val own = view.seats[seat]
                val discards = view.legal.filterIsInstance<Action.Discard>()
                if (discards.isNotEmpty() && view.myHand.any { it.suit == own.missingSuit }) {
                    check(discards.all { it.tile.suit == own.missingSuit })
                }
                view.myHand.forEach { counts[it.id]++ }
                own.discards.forEach { counts[it.id]++ }
                own.melds.forEach {
                    check(it.tile.suit != own.missingSuit)
                    counts[it.tile.id] += if (it.kind.isGang) 4 else 3
                }
                val win = own.won
                // 自摸仍在手中，点炮、抢杠从来源移除，多响只计一张。
                if (win?.fromSeat != null && claimed.add(win.order)) counts[win.tile.id]++
            }
            check(counts.all { it == Tile.COPIES }) { counts.contentToString() }
        }
    }
}
