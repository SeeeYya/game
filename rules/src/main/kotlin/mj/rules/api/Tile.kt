package mj.rules.api

import kotlinx.serialization.Serializable

/** 规则版本号。开桌时写入牌局，同一场内不变。 */
const val RULE_VERSION = "linshui-1"

enum class Suit(val label: String) {
    WAN("万"), TIAO("条"), TONG("筒"), HONOR("字");

    companion object {
        /** 可作为定缺的三门数牌。 */
        val NUMBERED = listOf(WAN, TIAO, TONG)
    }
}

/**
 * 牌种，编号 0..29：0-8 为一至九万，9-17 为一至九条，18-26 为一至九筒，27 中，28 发，29 白。
 * 同种牌有 4 张，牌张本身不区分实体。
 */
@JvmInline
@Serializable
value class Tile(val id: Int) : Comparable<Tile> {
    init {
        require(id in 0 until KINDS) { "tile id out of range: $id" }
    }

    val suit: Suit
        get() = when (id / 9) {
            0 -> Suit.WAN
            1 -> Suit.TIAO
            2 -> Suit.TONG
            else -> Suit.HONOR
        }

    val isHonor: Boolean get() = id >= 27

    /** 数牌点数 1..9，字牌为 0。 */
    val rank: Int get() = if (isHonor) 0 else id % 9 + 1

    /** 简写，与 [Tiles.parse] 互逆：1w 9s 5p 1z(中) 2z(发) 3z(白)。 */
    val code: String
        get() = when (suit) {
            Suit.WAN -> "${rank}w"
            Suit.TIAO -> "${rank}s"
            Suit.TONG -> "${rank}p"
            Suit.HONOR -> "${id - 26}z"
        }

    /** 中文名，用于界面和结算明细。 */
    val label: String
        get() = when (id) {
            27 -> "红中"
            28 -> "发财"
            29 -> "白板"
            else -> CN_RANKS[rank - 1] + suit.label
        }

    override fun compareTo(other: Tile): Int = id.compareTo(other.id)
    override fun toString(): String = code

    companion object {
        const val KINDS = 30
        const val COPIES = 4
        const val TOTAL = KINDS * COPIES

        val ZHONG = Tile(27)
        val FA = Tile(28)
        val BAI = Tile(29)
        val ALL: List<Tile> = (0 until KINDS).map(::Tile)

        fun of(suit: Suit, rank: Int): Tile = when (suit) {
            Suit.WAN -> Tile(rank - 1)
            Suit.TIAO -> Tile(9 + rank - 1)
            Suit.TONG -> Tile(18 + rank - 1)
            Suit.HONOR -> Tile(26 + rank)
        }

        private val CN_RANKS = listOf("一", "二", "三", "四", "五", "六", "七", "八", "九")
    }
}

object Tiles {
    /**
     * 解析测试和日志用的简写。数字后跟花色字母，可连写，空格忽略。
     * `w` 万、`s` 条、`p` 筒、`z` 字牌（1z 中、2z 发、3z 白）。
     * 例：`"11223344556699w"`、`"123w 456s 789p 11z"`。
     */
    fun parse(text: String): List<Tile> {
        val result = mutableListOf<Tile>()
        val pending = mutableListOf<Int>()
        for (ch in text) {
            when {
                ch.isWhitespace() -> continue
                ch.isDigit() -> pending += ch.digitToInt()
                else -> {
                    val suit = when (ch) {
                        'w' -> Suit.WAN
                        's' -> Suit.TIAO
                        'p' -> Suit.TONG
                        'z' -> Suit.HONOR
                        else -> throw IllegalArgumentException("unknown suit '$ch' in \"$text\"")
                    }
                    require(pending.isNotEmpty()) { "suit '$ch' without ranks in \"$text\"" }
                    pending.forEach { result += Tile.of(suit, it) }
                    pending.clear()
                }
            }
        }
        require(pending.isEmpty()) { "trailing ranks without suit in \"$text\"" }
        return result
    }

    /** 转成长度 30 的计数数组。 */
    fun counts(tiles: Iterable<Tile>): IntArray {
        val counts = IntArray(Tile.KINDS)
        tiles.forEach { counts[it.id]++ }
        return counts
    }

    fun counts(text: String): IntArray = counts(parse(text))
}
