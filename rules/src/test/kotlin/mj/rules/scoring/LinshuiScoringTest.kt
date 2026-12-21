package mj.rules.scoring

import mj.rules.api.HandInput
import mj.rules.api.HandScore
import mj.rules.api.Meld
import mj.rules.api.MeldKind
import mj.rules.api.MeldKind.AN_GANG
import mj.rules.api.MeldKind.BU_GANG
import mj.rules.api.MeldKind.MING_GANG
import mj.rules.api.MeldKind.PENG
import mj.rules.api.ScoreItem
import mj.rules.api.Suit
import mj.rules.api.Tile
import mj.rules.api.Tiles
import mj.rules.api.WinEvent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinshuiScoringTest {
    private fun tile(code: String): Tile = Tiles.parse(code).single()

    private fun meld(kind: MeldKind, code: String) = Meld(kind, tile(code), if (kind == AN_GANG) null else 1)

    private fun eval(
        concealed: String,
        win: String,
        missing: Suit,
        melds: List<Meld> = emptyList(),
        events: Set<WinEvent> = emptySet(),
    ): HandScore? = LinshuiScoring.evaluate(HandInput(Tiles.counts(concealed), melds, missing, tile(win), events))

    private fun score(
        concealed: String,
        win: String,
        missing: Suit,
        melds: List<Meld> = emptyList(),
        events: Set<WinEvent> = emptySet(),
    ): HandScore = assertNotNull(eval(concealed, win, missing, melds, events), "should win: $concealed + $win")

    private fun HandScore.item(name: String): ScoreItem? = items.singleOrNull { it.name == name }

    private fun HandScore.has(name: String, fan: Int, detail: String? = null) {
        val matches = items.filter { it.name == name && it.fan == fan && (detail == null || it.detail == detail) }
        assertTrue(matches.isNotEmpty(), "missing $name $fan ${detail ?: ""} in $this")
    }

    private fun HandScore.lacks(vararg names: String) {
        for (n in names) assertTrue(items.none { it.name == n }, "unexpected $n in $this")
    }

    private fun HandScore.checkSum() = assertEquals(items.sumOf { it.fan }, total)

    // ------------------------------------------------------------ README 第 4 节

    @Test
    fun r02SevenPairsFamily() {
        val cases = listOf(
            "11223344556699w" to ("清七对" to 15),
            "11112233445599w" to ("清龙七对" to 20),
            "11112222334499w" to ("清双龙七对" to 21),
            "11112222333399w" to ("清三龙七对" to 22),
        )
        for ((hand, expected) in cases) {
            val s = score(hand, "9w", Suit.TONG)
            assertEquals(expected.first, s.pattern, hand)
            assertEquals(expected.second, s.total, hand)
            s.has(expected.first, expected.second)
            s.lacks("门清", "吊", "卡", "边", "四归一")
            s.checkSum()
        }
    }

    @Test
    fun r03MixedPairsGoldenHook() {
        val melds = listOf(meld(PENG, "3z"), meld(MING_GANG, "2z"), meld(PENG, "8s"), meld(AN_GANG, "1z"))
        val s = score("99s", "9s", Suit.WAN, melds, setOf(WinEvent.SELF_DRAW, WinEvent.GANG_SHANG_HUA))
        assertEquals("混大对金钩钓", s.pattern)
        assertEquals(35, s.total)
        s.has("混大对金钩钓", 18)
        s.has("中发白刻", 1, "白板碰")
        s.has("中发白明杠", 2, "发财明杠")
        s.has("中发白暗杠", 3, "红中暗杠")
        s.has("三元会", 5)
        s.has("杠上花", 5)
        s.has("自摸", 1)
        s.lacks("吊", "门清", "大三元", "明杠", "暗杠")
        s.checkSum()

        // 杠上花必然自摸：漏传 SELF_DRAW 时仍计 1 番，同时传入不重复计。
        assertEquals(35, score("99s", "9s", Suit.WAN, melds, setOf(WinEvent.GANG_SHANG_HUA)).total)
    }

    @Test
    fun r04BigThreeDragonsAndEighteenScholars() {
        val melds = listOf(meld(AN_GANG, "1z"), meld(MING_GANG, "2z"), meld(BU_GANG, "3z"), meld(AN_GANG, "5w"))
        val s = score("99w", "9w", Suit.TIAO, melds)
        assertEquals("混大对金钩钓", s.pattern)
        s.has("大三元", 10)
        s.has("十八学士", 10)
        s.has("中发白暗杠", 3, "红中暗杠")
        s.has("中发白明杠", 2, "发财明杠")
        s.has("中发白补杠", 2, "白板补杠")
        s.has("暗杠", 2, "五万暗杠")
        s.lacks("三元会", "门清", "吊")
        assertEquals(18 + 3 + 2 + 2 + 2 + 10 + 10, s.total)
        s.checkSum()
    }

    @Test
    fun r10ConcealedDragonTripletAndUpgradedPeng() {
        val concealedOnly = score("111z 123w 456s 77s", "3w", Suit.TONG, listOf(meld(AN_GANG, "5w")))
        concealedOnly.has("门清", 1)
        concealedOnly.has("中发白刻", 1, "红中暗刻")
        concealedOnly.has("暗杠", 2)
        concealedOnly.has("边", 1, "12w 胡 3w")
        concealedOnly.lacks("四归一")
        assertEquals(2 + 1 + 1 + 2 + 1, concealedOnly.total)

        val peng = score("123w 456s 77s", "3w", Suit.TONG, listOf(meld(AN_GANG, "5w"), meld(PENG, "1z")))
        peng.has("中发白刻", 1, "红中碰")
        peng.lacks("门清")
        assertEquals(2 + 1 + 2 + 1, peng.total)

        for (kind in listOf(BU_GANG, MING_GANG)) {
            val gang = score("123w 456s 77s", "3w", Suit.TONG, listOf(meld(AN_GANG, "5w"), meld(kind, "1z")))
            val dragonItems = gang.items.filter { it.detail.startsWith("红中") }
            assertEquals(listOf(2), dragonItems.map { it.fan }, "红中只取一档")
            gang.lacks("门清", "明杠", "补杠", "中发白刻")
            assertEquals(2 + 1 + 2 + 2, gang.total)
        }
    }

    // ------------------------------------------------------------ 平胡与卡边吊

    @Test
    fun plainWinAndKaBianDiao() {
        val hand = "123w 456w 789s 234s 55s"
        val plain = score(hand, "1w", Suit.TONG)
        assertEquals("平胡", plain.pattern)
        assertEquals(listOf("平胡", "门清"), plain.items.map { it.name })
        assertEquals(3, plain.total)

        score(hand, "5w", Suit.TONG).run { has("卡", 1, "46w 胡 5w"); assertEquals(4, total) }
        score(hand, "3w", Suit.TONG).run { has("边", 1, "12w 胡 3w"); assertEquals(4, total) }
        score(hand, "7s", Suit.TONG).run { has("边", 1, "89s 胡 7s"); assertEquals(4, total) }
        // 2345s 同听 2s、5s，不是唯一叫口，不计吊。
        score(hand, "5s", Suit.TONG).run { lacks("吊", "卡", "边"); assertEquals(3, total) }
    }

    @Test
    fun kaBianDiaoNeedsSingleWait() {
        // 2349 只听 9：计吊。
        score("123w 456w 789w 234s 99s", "9s", Suit.TONG).run { has("吊", 1); assertEquals(4, total) }

        // 2444w 同听 2w、3w：胡 3w 可拆成 234 卡 3，胡 2w 可拆成 22 吊，都不计。
        val hand = "789s 234s 111s"
        score("2344w 4w $hand", "3w", Suit.TONG).run { lacks("卡", "边", "吊"); assertEquals(3, total) }
        score("2244w 4w $hand", "2w", Suit.TONG).run { lacks("卡", "边", "吊"); assertEquals(3, total) }

        // 查叫取最高番时同样不计。
        val ting = assertNotNull(LinshuiScoring.bestTing(Tiles.counts("2444w $hand"), emptyList(), Suit.TONG))
        assertEquals(3, ting.score.total)

        // 金钩钓不受影响。
        val pengs = listOf(meld(PENG, "1w"), meld(PENG, "2w"), meld(PENG, "3s"), meld(PENG, "4s"))
        score("55s", "5s", Suit.TONG, pengs).run { lacks("吊"); assertEquals(LinshuiFan.JIN_GOU_DIAO, total) }
    }

    @Test
    fun picksHighestDecomposition() {
        // 111222333w 可拆三刻（大对子）或三顺（平胡加卡），取大对子。
        val s = score("111222333w 555s 99s", "2w", Suit.TONG)
        assertEquals("大对子", s.pattern)
        assertEquals(7 + 1, s.total)
        s.lacks("卡")

        // 12223w 胡 2w：既可作 123 的卡张，也可作 22 的吊张，只计一项，结果确定。
        val input = HandInput(Tiles.counts("12223w 111s 456s 789s"), emptyList(), Suit.TONG, tile("2w"))
        val a = assertNotNull(LinshuiScoring.evaluate(input))
        assertEquals(4, a.total)
        assertEquals(1, a.items.count { it.name == "卡" || it.name == "吊" || it.name == "边" })
        assertEquals(a, LinshuiScoring.evaluate(input))
    }

    @Test
    fun siGuiYi() {
        val inHand = score("111123w 456s 789s 55s", "5s", Suit.TONG)
        inHand.has("四归一", 1)
        assertEquals(2 + 1 + 1 + 1, inHand.total)

        val withPeng = score("567s 123w 456w 99w", "9w", Suit.TONG, listOf(meld(PENG, "5s")))
        withPeng.has("四归一", 1)
        withPeng.lacks("门清")
        assertEquals(2 + 1 + 1, withPeng.total)
    }

    @Test
    fun concealedGangKeepsMenQingAndPengBreaksIt() {
        score("123w 456w 789s 11s", "1s", Suit.TONG, listOf(meld(AN_GANG, "5s"))).has("门清", 1)
        score("123w 456w 789s 11s", "1s", Suit.TONG, listOf(meld(PENG, "5s"))).lacks("门清")
        score("123w 456w 789s 11s", "1s", Suit.TONG, listOf(meld(MING_GANG, "5s"))).run {
            lacks("门清"); has("明杠", 1)
        }
    }

    @Test
    fun invalidHandsReturnNull() {
        // 手中有定缺门。
        assertNull(eval("123w 456w 789p 234s 55s", "5s", Suit.TONG))
        // 牌组属于定缺门。
        assertNull(eval("123w 456w 234s 55s", "5s", Suit.TONG, listOf(meld(PENG, "5p"))))
        // 不成牌。
        assertNull(eval("13579w 24689s 1357s", "1w", Suit.TONG))
        // 张数不对、胡张不在手中、同种牌超过四张。
        assertNull(eval("123w 456w 789s 55s", "5s", Suit.TONG))
        assertNull(eval("123w 456w 789s 234s 55s", "9w", Suit.TONG))
        assertNull(eval("123w 456w 789s 11s", "1s", Suit.TONG, listOf(meld(AN_GANG, "1s"))))
    }

    // ------------------------------------------------------------ 清混与牌组

    @Test
    fun halfFlushWithDragonTriplet() {
        val s = score("111z 123w 456w 789w 55w", "5w", Suit.TIAO)
        assertEquals("混一色", s.pattern)
        s.has("混一色", 8)
        s.has("中发白刻", 1, "红中暗刻")
        assertEquals(8 + 1 + 1 + 1, s.total)

        val three = score("111z 222z 333z 123w 55w", "5w", Suit.TIAO)
        three.has("三元会", 5)
        assertEquals(3, three.items.count { it.name == "中发白刻" })
        assertEquals(8 + 1 + 1 + 3 + 5, three.total)
    }

    @Test
    fun fullFlushAllTriplets() {
        val s = score("111w 333w 555w 777w 99w", "9w", Suit.TONG)
        assertEquals("清大对", s.pattern)
        // 1113335557779w 同听 8w、9w，不计吊。
        assertEquals(13 + 1, s.total)
    }

    @Test
    fun goldenHookSkipsDiao() {
        val melds = listOf(meld(PENG, "1w"), meld(PENG, "3s"), meld(PENG, "5s"), meld(MING_GANG, "7s"))
        val s = score("99s", "9s", Suit.TONG, melds)
        assertEquals("大对子金钩钓", s.pattern)
        s.lacks("吊", "门清")
        s.has("明杠", 1, "七条明杠")
        assertEquals(12 + 1, s.total)
    }

    @Test
    fun winEvents() {
        val hand = "123w 456w 789s 234s 55s"
        assertEquals(3 + 5, score(hand, "1w", Suit.TONG, events = setOf(WinEvent.QIANG_GANG)).total)
        assertEquals(3 + 5, score(hand, "1w", Suit.TONG, events = setOf(WinEvent.GANG_SHANG_PAO)).total)
        assertEquals(3 + 5 + 1, score(hand, "1w", Suit.TONG, events = setOf(WinEvent.HAI_DI_LAO)).total)
        score(hand, "1w", Suit.TONG, events = setOf(WinEvent.SELF_DRAW)).run { has("自摸", 1); assertEquals(4, total) }
    }

    // ------------------------------------------------------------ 查叫

    @Test
    fun tingSingleWait() {
        val t = assertNotNull(LinshuiScoring.bestTing(Tiles.counts("123w 456w 789s 111s 9w"), emptyList(), Suit.TONG))
        assertEquals(tile("9w"), t.tile)
        assertEquals(4, t.score.total)
    }

    @Test
    fun tingPicksHighestThenLowestId() {
        val best = assertNotNull(LinshuiScoring.bestTing(Tiles.counts("22w 22z 123s 456s 789s"), emptyList(), Suit.TONG))
        assertEquals(Tile.FA, best.tile)
        assertEquals(4, best.score.total)
        best.score.has("中发白刻", 1, "发财明刻")

        val tie = assertNotNull(LinshuiScoring.bestTing(Tiles.counts("123w 456s 789s 77w 99w"), emptyList(), Suit.TONG))
        assertEquals(tile("7w"), tie.tile)
        assertEquals(3, tie.score.total)
    }

    @Test
    fun tingNoneWhenNotReady() {
        assertNull(LinshuiScoring.bestTing(Tiles.counts("13579w 2468s 1357s"), emptyList(), Suit.TONG))
    }

    @Test
    fun tingSkipsTileAlreadyHeldFourTimes() {
        val hand = Tiles.counts("123w 456w 789w 5s")
        assertNull(LinshuiScoring.bestTing(hand, listOf(meld(PENG, "5s")), Suit.TONG))
        val t = assertNotNull(LinshuiScoring.bestTing(hand, listOf(meld(PENG, "7s")), Suit.TONG))
        assertEquals(tile("5s"), t.tile)
    }

    @Test
    fun tingMatchesBruteForceOnRandomHands() {
        val rnd = Random(7)
        var ready = 0
        repeat(600) { i ->
            val missing = Suit.NUMBERED[rnd.nextInt(3)]
            val hand = if (i % 2 == 0) readyHand(rnd, missing) else randomHand(rnd, missing)
            val expected = Tile.ALL
                .filter { it.suit != missing && hand[it.id] < 4 }
                .mapNotNull { t ->
                    val c = hand.copyOf().also { it[t.id]++ }
                    LinshuiScoring.evaluate(HandInput(c, emptyList(), missing, t))?.let { t to it.total }
                }
                .maxWithOrNull(compareBy<Pair<Tile, Int>> { it.second }.thenByDescending { it.first.id })
            val actual = LinshuiScoring.bestTing(hand, emptyList(), missing)
            assertEquals(expected?.first, actual?.tile)
            assertEquals(expected?.second, actual?.score?.total)
            if (actual != null) ready++
        }
        assertTrue(ready >= 300, "ready hands: $ready")
    }

    @Test
    fun tingPerformance() {
        val rnd = Random(2026)
        // 一半为必然下叫的手牌，一半完全随机，覆盖拆牌最重的情形。
        val hands = List(1000) { i ->
            val missing = Suit.NUMBERED[rnd.nextInt(3)]
            missing to if (i % 2 == 0) readyHand(rnd, missing) else randomHand(rnd, missing)
        }
        val start = System.nanoTime()
        var ready = 0
        for ((missing, hand) in hands) {
            if (LinshuiScoring.bestTing(hand, emptyList(), missing) != null) ready++
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        println("bestTing x1000: ${ms}ms, ready=$ready")
        assertTrue(ready >= 500, "ready hands: $ready")
        assertTrue(ms < 2000, "bestTing x1000 took ${ms}ms")
    }

    /** 从不含定缺门的 84 张牌中随机取 13 张。 */
    private fun randomHand(rnd: Random, missing: Suit): IntArray {
        val deck = Tile.ALL.filter { it.suit != missing }.flatMap { t -> List(Tile.COPIES) { t } }.shuffled(rnd)
        return Tiles.counts(deck.take(13))
    }

    /** 随机拼一手 4 组加 1 对（或七对）的胡牌，再拿掉一张，得到必然下叫的 13 张。 */
    private fun readyHand(rnd: Random, missing: Suit): IntArray {
        val allowed = Tile.ALL.filter { it.suit != missing }.map { it.id }
        while (true) {
            val c = IntArray(Tile.KINDS)
            fun add(vararg ids: Int): Boolean {
                if (ids.any { c[it] >= 4 }) return false
                ids.forEach { c[it]++ }
                return true
            }
            var ok = true
            if (rnd.nextInt(8) == 0) {
                repeat(7) { val t = allowed.random(rnd); ok = ok && add(t) && add(t) }
            } else {
                val p = allowed.random(rnd)
                ok = add(p) && add(p)
                repeat(4) {
                    val t = allowed.random(rnd)
                    ok = ok && if (t < 27 && t % 9 <= 6 && rnd.nextBoolean()) add(t, t + 1, t + 2) else add(t, t, t)
                }
            }
            if (!ok || c.any { it > 4 }) continue
            val present = (0 until Tile.KINDS).filter { c[it] > 0 }
            c[present.random(rnd)]--
            return c
        }
    }
}
