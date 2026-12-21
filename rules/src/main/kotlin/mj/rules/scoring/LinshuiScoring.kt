package mj.rules.scoring

import mj.rules.api.HandEvaluator
import mj.rules.api.HandInput
import mj.rules.api.HandScore
import mj.rules.api.Meld
import mj.rules.api.MeldKind
import mj.rules.api.ScoreItem
import mj.rules.api.Suit
import mj.rules.api.Tile
import mj.rules.api.TingResult
import mj.rules.api.WinEvent

/**
 * 邻水麻将番数常量（README 第 3 节“计番”）。集中在此处，开桌时随 RULE_VERSION 固定。
 */
object LinshuiFan {
    const val PING_HU = 2
    const val DA_DUI_ZI = 7
    const val JIN_GOU_DIAO = 12
    const val XIAO_QI_DUI = 9

    /** 小七对、龙七对、双龙七对、三龙七对（下标为龙数）。 */
    val QI_DUI = intArrayOf(9, 14, 15, 16)

    /** 清一色或混一色在常规列上的加番。 */
    const val FLUSH = 6

    const val MEN_QING = 1
    const val KA_BIAN_DIAO = 1
    const val ZI_MO = 1
    const val SI_GUI_YI = 1

    /** 数牌明杠、补杠 / 暗杠。 */
    const val GANG_EXPOSED = 1
    const val GANG_CONCEALED = 2

    /** 中发白刻（碰或手中刻子）/ 明杠、补杠 / 暗杠。 */
    const val DRAGON_KE = 1
    const val DRAGON_GANG_EXPOSED = 2
    const val DRAGON_GANG_CONCEALED = 3

    /** 杠上花、杠上炮、抢杠胡、海底捞、海底炮。 */
    const val EVENT = 5
    const val SAN_YUAN_HUI = 5
    const val DA_SAN_YUAN = 10
    const val SHI_BA_XUE_SHI = 10

    /**
     * 暂定：杠上花、海底捞必然是自摸，即使 events 中漏传 SELF_DRAW 也计自摸 1 番
     * （README：自摸可与杠上花叠加，共加 6）。同时传入时不重复计。
     */
    val IMPLIES_SELF_DRAW: Set<WinEvent> = setOf(WinEvent.GANG_SHANG_HUA, WinEvent.HAI_DI_LAO)
}

/** 邻水麻将判胡与计番。任务卡 T1 实现。纯函数，无状态，线程安全。 */
object LinshuiScoring : HandEvaluator {
    private const val KINDS = Tile.KINDS
    private const val FIRST_HONOR = 27
    private val DRAGONS = intArrayOf(27, 28, 29)

    /** 普通胡中可由事件加番的项目（自摸单独处理），按枚举顺序输出。 */
    private val EVENT_ITEMS = WinEvent.entries.filter { it != WinEvent.SELF_DRAW }

    override fun evaluate(input: HandInput): HandScore? {
        val concealed = input.concealed
        val melds = input.melds
        if (concealed.size != KINDS || melds.size > 4) return null
        val win = input.winTile.id
        if (concealed[win] <= 0) return null

        // 牌数、每种牌张数、定缺校验。
        val held = IntArray(KINDS)
        var count = 0
        for (i in 0 until KINDS) {
            val n = concealed[i]
            if (n < 0) return null
            held[i] = n
            count += n
        }
        if (count != 14 - 3 * melds.size) return null
        for (m in melds) held[m.tile.id] += if (m.kind.isGang) 4 else 3
        var suitMask = 0
        var hasHonor = false
        for (i in 0 until KINDS) {
            if (held[i] == 0) continue
            if (held[i] > 4) return null
            val tile = Tile(i)
            if (tile.suit == input.missingSuit) return null
            if (tile.isHonor) hasHonor = true else suitMask = suitMask or (1 shl (i / 9))
        }
        val flush = when {
            Integer.bitCount(suitMask) != 1 -> Flush.NONE
            hasHonor -> Flush.HUN
            else -> Flush.QING
        }
        val selfDraw = WinEvent.SELF_DRAW in input.events ||
            input.events.any { it in LinshuiFan.IMPLIES_SELF_DRAW }
        // 卡、边、吊只在去掉胡张后仅听这一张时计；金钩钓不计卡边吊，无需枚举。
        val singleWait = melds.size < 4 && waitCount(concealed, held, win, input.missingSuit) == 1
        val ctx = Ctx(input, held, flush, selfDraw, singleWait)

        // 候选按固定顺序产生，只在严格更高时替换，保证相同输入相同输出。
        var best: HandScore? = null
        fun offer(score: HandScore) {
            if (best == null || score.total > best!!.total) best = score
        }

        if (melds.isEmpty()) sevenPairs(ctx)?.let(::offer)

        val work = concealed.copyOf()
        val groups = ArrayList<Group>(5)
        decompose(work, 0, false, groups) { decomposition ->
            // 胡张可能归属的每个组（同形组只试一次）。
            val tried = HashSet<Group>()
            for (g in decomposition) {
                if (g.contains(win) && tried.add(g)) offer(scoreNormal(ctx, decomposition, g))
            }
        }
        return best
    }

    override fun bestTing(concealed: IntArray, melds: List<Meld>, missingSuit: Suit): TingResult? {
        if (concealed.size != KINDS) return null
        val held = concealed.copyOf()
        for (m in melds) held[m.tile.id] += if (m.kind.isGang) 4 else 3
        val hand = concealed.copyOf()
        var best: TingResult? = null
        for (id in 0 until KINDS) {
            val tile = Tile(id)
            if (tile.suit == missingSuit || held[id] >= Tile.COPIES) continue
            hand[id]++
            val score = evaluate(HandInput(hand, melds, missingSuit, tile))
            hand[id]--
            if (score != null && (best == null || score.total > best.score.total)) {
                best = TingResult(tile, score)
            }
        }
        return best
    }

    // ---------------------------------------------------------------- 拆牌

    private enum class GroupKind { PAIR, TRIPLET, SEQUENCE }

    private data class Group(val kind: GroupKind, val tile: Int) {
        fun contains(id: Int): Boolean =
            if (kind == GroupKind.SEQUENCE) id in tile..tile + 2 else id == tile

        /** 简写，例如 "123w"、"111z"、"99s"。 */
        override fun toString(): String = when (kind) {
            GroupKind.PAIR -> digit(tile).repeat(2) + suitChar(tile)
            GroupKind.TRIPLET -> digit(tile).repeat(3) + suitChar(tile)
            GroupKind.SEQUENCE -> "${digit(tile)}${digit(tile + 1)}${digit(tile + 2)}${suitChar(tile)}"
        }
    }

    /**
     * 枚举 counts 拆成一对将加若干顺子、刻子的全部方式。每次处理编号最小的剩余牌，
     * 因此每种拆法只产生一次，且顺序固定。
     */
    private fun decompose(
        c: IntArray,
        from: Int,
        pairUsed: Boolean,
        cur: ArrayList<Group>,
        emit: (List<Group>) -> Unit,
    ) {
        var i = from
        while (i < KINDS && c[i] == 0) i++
        if (i == KINDS) {
            if (pairUsed) emit(cur.toList())
            return
        }
        if (!pairUsed && c[i] >= 2) {
            c[i] -= 2; cur += Group(GroupKind.PAIR, i)
            decompose(c, i, true, cur, emit)
            cur.removeAt(cur.lastIndex); c[i] += 2
        }
        if (c[i] >= 3) {
            c[i] -= 3; cur += Group(GroupKind.TRIPLET, i)
            decompose(c, i, pairUsed, cur, emit)
            cur.removeAt(cur.lastIndex); c[i] += 3
        }
        if (i < FIRST_HONOR && i % 9 <= 6 && c[i + 1] > 0 && c[i + 2] > 0) {
            c[i]--; c[i + 1]--; c[i + 2]--; cur += Group(GroupKind.SEQUENCE, i)
            decompose(c, i, pairUsed, cur, emit)
            cur.removeAt(cur.lastIndex); c[i]++; c[i + 1]++; c[i + 2]++
        }
    }

    // ---------------------------------------------------------------- 计分

    private enum class Flush { NONE, QING, HUN }

    private class Ctx(
        val input: HandInput,
        /** 每种牌在手牌加牌组中的张数（杠记 4 张）。 */
        val held: IntArray,
        val flush: Flush,
        val selfDraw: Boolean,
        /** 去掉胡张后的十三张只听一种牌。 */
        val singleWait: Boolean,
    )

    /**
     * 去掉胡张后的十三张能胡的牌种数（含七对）。与查叫一致，本人手牌和牌组中
     * 已有四张的牌不算听口，定缺门的牌不算听口。
     */
    private fun waitCount(concealed: IntArray, held: IntArray, win: Int, missingSuit: Suit): Int {
        val hand = concealed.copyOf()
        hand[win]--
        val sevenPairsAllowed = hand.sum() == 13
        var n = 0
        for (id in 0 until KINDS) {
            val heldBefore = if (id == win) held[id] - 1 else held[id]
            if (Tile(id).suit == missingSuit || heldBefore >= Tile.COPIES) continue
            hand[id]++
            if (isComplete(hand, sevenPairsAllowed)) n++
            hand[id]--
        }
        return n
    }

    private fun isComplete(c: IntArray, sevenPairsAllowed: Boolean): Boolean {
        if (sevenPairsAllowed && c.all { it % 2 == 0 }) return true
        var found = false
        decompose(c, 0, false, ArrayList()) { found = true }
        return found
    }

    private fun basePattern(core: String, regular: String, flush: Flush): String = when (flush) {
        Flush.NONE -> regular
        Flush.QING -> "清$core"
        Flush.HUN -> "混$core"
    }

    private fun baseFan(regular: Int, flush: Flush): Int =
        if (flush == Flush.NONE) regular else regular + LinshuiFan.FLUSH

    /** 七对系列：已含门清、单吊；龙只按七对计，不计四归一、中发白刻杠、三元会。 */
    private fun sevenPairs(ctx: Ctx): HandScore? {
        val c = ctx.input.concealed
        var dragons = 0
        for (n in c) {
            if (n % 2 != 0) return null
            if (n == 4) dragons++
        }
        val core = when (dragons) {
            0 -> "七对"
            1 -> "龙七对"
            2 -> "双龙七对"
            else -> "三龙七对"
        }
        val regular = if (dragons == 0) "小七对" else core
        val pattern = basePattern(core, regular, ctx.flush)
        val pairs = (0 until KINDS).filter { c[it] > 0 }.joinToString(" ") { id ->
            digit(id).repeat(c[id]) + suitChar(id)
        }
        val items = mutableListOf(ScoreItem(pattern, baseFan(LinshuiFan.QI_DUI[dragons], ctx.flush), pairs))
        addEventItems(ctx, items)
        return HandScore(pattern, items, items.sumOf { it.fan })
    }

    private fun scoreNormal(ctx: Ctx, concealedGroups: List<Group>, winGroup: Group): HandScore {
        val input = ctx.input
        val melds = input.melds
        val win = input.winTile.id
        val items = ArrayList<ScoreItem>()

        // 基础牌型。
        val jinGouDiao = melds.size == 4
        val daDui = concealedGroups.none { it.kind == GroupKind.SEQUENCE }
        val (pattern, regularFan) = when {
            jinGouDiao -> basePattern("大对金钩钓", "大对子金钩钓", ctx.flush) to LinshuiFan.JIN_GOU_DIAO
            daDui -> basePattern("大对", "大对子", ctx.flush) to LinshuiFan.DA_DUI_ZI
            else -> basePattern("一色", "平胡", ctx.flush) to LinshuiFan.PING_HU
        }
        val layout = (concealedGroups.map { it.toString() } + melds.map { meldName(it) }).joinToString(" ")
        items += ScoreItem(pattern, baseFan(regularFan, ctx.flush), layout)

        // 门清：暗杠不破门清。
        if (melds.all { it.kind == MeldKind.AN_GANG }) {
            items += ScoreItem("门清", LinshuiFan.MEN_QING, if (melds.isEmpty()) "无碰杠" else "仅暗杠")
        }

        // 卡、边、吊至多一项，且只听这一张时才计；金钩钓已含单吊。
        if (!jinGouDiao && ctx.singleWait) kaBianDiao(winGroup, win)?.let(items::add)

        addEventItems(ctx, items)

        // 四归一：四张同种牌分在不同组，已成杠的不算。
        for (id in 0 until KINDS) {
            if (ctx.held[id] != 4 || melds.any { it.kind.isGang && it.tile.id == id }) continue
            val parts = concealedGroups.filter { it.contains(id) }.map { it.toString() } +
                melds.filter { it.tile.id == id }.map { meldName(it) }
            items += ScoreItem("四归一", LinshuiFan.SI_GUI_YI, "${Tile(id).label}：${parts.joinToString(" ")}")
        }

        // 牌组番：数牌杠；中发白每组取一档。
        for (m in melds) {
            val label = m.tile.label
            if (m.tile.isHonor) {
                val fan = when (m.kind) {
                    MeldKind.PENG -> LinshuiFan.DRAGON_KE
                    MeldKind.MING_GANG, MeldKind.BU_GANG -> LinshuiFan.DRAGON_GANG_EXPOSED
                    MeldKind.AN_GANG -> LinshuiFan.DRAGON_GANG_CONCEALED
                }
                val name = if (m.kind == MeldKind.PENG) "中发白刻" else "中发白${m.kind.label}"
                items += ScoreItem(name, fan, "$label${m.kind.label}")
            } else if (m.kind.isGang) {
                val fan = if (m.kind == MeldKind.AN_GANG) LinshuiFan.GANG_CONCEALED else LinshuiFan.GANG_EXPOSED
                items += ScoreItem(m.kind.label, fan, "$label${m.kind.label}")
            }
        }
        for (g in concealedGroups) {
            if (g.kind != GroupKind.TRIPLET || g.tile < FIRST_HONOR) continue
            // 点炮或抢杠胡的胡张补成的刻子记为明刻，番数相同。
            val form = if (g == winGroup && !ctx.selfDraw) "明刻" else "暗刻"
            items += ScoreItem("中发白刻", LinshuiFan.DRAGON_KE, "${Tile(g.tile).label}$form")
        }

        // 三元会 / 大三元：中发白各成一组刻或杠。
        val dragonSets = DRAGONS.map { d ->
            melds.firstOrNull { it.tile.id == d }
                ?: concealedGroups.firstOrNull { it.kind == GroupKind.TRIPLET && it.tile == d }
        }
        if (dragonSets.all { it != null }) {
            val allGang = dragonSets.all { it is Meld && it.kind.isGang }
            if (allGang) {
                items += ScoreItem("大三元", LinshuiFan.DA_SAN_YUAN, "中发白三杠，不再计三元会")
            } else {
                items += ScoreItem("三元会", LinshuiFan.SAN_YUAN_HUI, "中发白各成一组")
            }
        }

        if (melds.size == 4 && melds.all { it.kind.isGang }) {
            items += ScoreItem("十八学士", LinshuiFan.SHI_BA_XUE_SHI, "四组杠加一对将")
        }

        return HandScore(pattern, items, items.sumOf { it.fan })
    }

    private fun kaBianDiao(g: Group, win: Int): ScoreItem? {
        val s = suitChar(win)
        return when (g.kind) {
            GroupKind.PAIR -> ScoreItem("吊", LinshuiFan.KA_BIAN_DIAO, "单吊 ${digit(win)}$s")
            GroupKind.TRIPLET -> null
            GroupKind.SEQUENCE -> {
                val pos = win - g.tile
                val startRank = g.tile % 9 + 1
                val rest = (0..2).filter { it != pos }.joinToString("") { digit(g.tile + it) } + s
                val detail = "$rest 胡 ${digit(win)}$s"
                when {
                    pos == 1 -> ScoreItem("卡", LinshuiFan.KA_BIAN_DIAO, detail)
                    pos == 2 && startRank == 1 -> ScoreItem("边", LinshuiFan.KA_BIAN_DIAO, detail)
                    pos == 0 && startRank == 7 -> ScoreItem("边", LinshuiFan.KA_BIAN_DIAO, detail)
                    else -> null
                }
            }
        }
    }

    private fun addEventItems(ctx: Ctx, items: MutableList<ScoreItem>) {
        if (ctx.selfDraw) items += ScoreItem(WinEvent.SELF_DRAW.label, LinshuiFan.ZI_MO, "")
        for (e in EVENT_ITEMS) {
            if (e in ctx.input.events) items += ScoreItem(e.label, LinshuiFan.EVENT, "")
        }
    }

    private fun meldName(m: Meld): String = "${m.kind.label}${m.tile.label}"

    private fun digit(id: Int): String = if (id >= FIRST_HONOR) "${id - 26}" else "${id % 9 + 1}"

    private fun suitChar(id: Int): Char = "wspz"[id / 9]
}
