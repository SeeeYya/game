package mj.rules.api

import kotlinx.serialization.Serializable

enum class MeldKind(val label: String) {
    /** 碰。 */
    PENG("碰"),

    /** 直杠，杠别人打出的牌。 */
    MING_GANG("明杠"),

    /** 补杠，已碰的牌摸到第四张后加杠。计分同明杠。 */
    BU_GANG("补杠"),

    /** 暗杠，不破门清。 */
    AN_GANG("暗杠");

    val isGang: Boolean get() = this != PENG
}

/** 已亮出的牌组。fromSeat 为供牌人，暗杠为 null。 */
@Serializable
data class Meld(val kind: MeldKind, val tile: Tile, val fromSeat: Int? = null)

/** 只由胡牌当时的实际事件决定的加番项。 */
enum class WinEvent(val label: String) {
    SELF_DRAW("自摸"),
    GANG_SHANG_HUA("杠上花"),
    GANG_SHANG_PAO("杠上炮"),
    QIANG_GANG("抢杠胡"),
    HAI_DI_LAO("海底捞"),
    HAI_DI_PAO("海底炮"),
}

/**
 * 计分输入。
 * concealed：手里未亮出的牌计数（长度 30），已包含胡张 [winTile]。
 * melds：已碰杠的牌组，不计入 concealed。
 */
class HandInput(
    val concealed: IntArray,
    val melds: List<Meld>,
    val missingSuit: Suit,
    val winTile: Tile,
    val events: Set<WinEvent> = emptySet(),
)

/** 一个计分项。detail 写归属牌组或理由，例如 "白板碰"、"24 胡 3"，供结算页逐项核对。 */
@Serializable
data class ScoreItem(val name: String, val fan: Int, val detail: String = "")

/** 一手牌的计分结果。pattern 为基础牌型名（如 "清龙七对"），items 含基础牌型在内的全部加番项。 */
@Serializable
data class HandScore(val pattern: String, val items: List<ScoreItem>, val total: Int)

/** 查叫结果：最高番对应的胡张及其计分。 */
@Serializable
data class TingResult(val tile: Tile, val score: HandScore)

/** 判胡与计番。实现见 mj.rules.scoring.LinshuiScoring。 */
interface HandEvaluator {
    /** 能胡则返回分值最高拆法的计分，不能胡（含违反定缺）返回 null。 */
    fun evaluate(input: HandInput): HandScore?

    /**
     * 查叫。concealed 为未胡玩家当前手牌（不含待胡张），枚举 30 种牌，
     * 过滤定缺禁牌和本人手牌加牌组已有四张的牌，按 README 第 3 节不计事件分。
     * 未下叫返回 null。
     */
    fun bestTing(concealed: IntArray, melds: List<Meld>, missingSuit: Suit): TingResult?
}
