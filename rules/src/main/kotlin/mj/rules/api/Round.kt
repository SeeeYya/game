package mj.rules.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 座位 0..3，逆时针行牌：0 → 1 → 2 → 3 → 0。
 * 一局从发牌到三家胡牌或牌墙耗尽结算为止，见 README 第 3 节。
 */
const val SEATS = 4

/** 玩家操作意图。客户端只能发送 [RoundView.legal] 中出现的操作。 */
@Serializable
sealed interface Action {
    @Serializable @SerialName("dingque")
    data class DingQue(val suit: Suit) : Action

    @Serializable @SerialName("discard")
    data class Discard(val tile: Tile) : Action

    @Serializable @SerialName("peng")
    data object Peng : Action

    /** 杠。响应弃牌时为直杠；本人回合时按手牌与牌组判定为暗杠或补杠。 */
    @Serializable @SerialName("gang")
    data class Gang(val tile: Tile) : Action

    /** 胡。响应弃牌时为点炮胡，本人回合时为自摸，补杠被抢时为抢杠胡。 */
    @Serializable @SerialName("hu")
    data object Hu : Action

    /** 放弃本次响应（碰、杠、胡）。放弃胡会进入过手胡状态。 */
    @Serializable @SerialName("pass")
    data object Pass : Action
}

enum class Phase { DING_QUE, PLAYING, FINISHED }

@Serializable
data class RoundSetup(
    val roundNo: Int,
    val dealer: Int,
    /** 120 张完整牌序。从 wall[0] 开始依次发牌和摸牌，杠后补牌也从同一端摸。 */
    val wall: List<Tile>,
    val ruleVersion: String = RULE_VERSION,
)

/**
 * 公开事件，用于动画和日志。[RoundEvent.Won] 的计番会透露暗牌，发给未胡玩家前要经 [visibleTo] 裁剪，
 * 其余事件除局末 [RoundEvent.Ended] 亮出四家手牌外不含暗牌信息，可原样广播。
 */
@Serializable
sealed interface RoundEvent {
    @Serializable @SerialName("dealt") data class Dealt(val dealer: Int) : RoundEvent
    @Serializable @SerialName("dingqueDone") data class DingQueDone(val suits: List<Suit>) : RoundEvent
    @Serializable @SerialName("drew") data class Drew(val seat: Int) : RoundEvent
    @Serializable @SerialName("discarded") data class Discarded(val seat: Int, val tile: Tile) : RoundEvent
    @Serializable @SerialName("melded") data class Melded(val seat: Int, val meld: Meld) : RoundEvent
    @Serializable @SerialName("won") data class Won(val wins: List<WinRecord>) : RoundEvent
    /** 已停用：广播会暴露该座位曾有碰杠胡选项。保留声明以兼容旧快照与旧客户端，状态机不再产生此事件。 */
    @Serializable @SerialName("passed") data class Passed(val seat: Int) : RoundEvent
    @Serializable @SerialName("ended") data class Ended(val result: RoundResult) : RoundEvent
}

@Serializable
data class WinRecord(
    val seat: Int,
    val tile: Tile,
    /** 点炮或被抢杠者，自摸为 null。 */
    val fromSeat: Int?,
    val score: HandScore,
    /** 本局第几个胡牌（从 1 开始），一炮多响的赢家序号相同。 */
    val order: Int,
) {
    /** 计番已对本人隐藏，见 [concealed]。 */
    val scoreHidden: Boolean get() = score.pattern.isEmpty()

    /** 只留下牌桌上看得到的抢杠、杠上花等事件，去掉牌型、番数和牌组。 */
    fun concealed(): WinRecord {
        val seen = score.items.filter { item -> WinEvent.entries.any { it.label == item.name } }
        return copy(score = HandScore("", seen.map { it.copy(fan = 0) }, 0))
    }
}

@Serializable
data class Payment(val from: Int, val to: Int, val amount: Int, val reason: String)

/** 牌墙耗尽时未胡玩家的查叫结果。未下叫时 tile 为 null、fan 为 0。 */
@Serializable
data class ChaJiaoRecord(val seat: Int, val fan: Int, val tile: Tile?, val score: HandScore?)

/** 局末亮出的一家手牌。tiles 已排序，不含胡张，胡张见 [WinRecord.tile]。 */
@Serializable
data class FinalHand(val tiles: List<Tile>, val melds: List<Meld>, val missingSuit: Suit)

@Serializable
data class RoundResult(
    val roundNo: Int,
    val wins: List<WinRecord>,
    val chaJiao: List<ChaJiaoRecord>,
    /** 本局全部收付，按发生顺序。 */
    val payments: List<Payment>,
    /** 四家本局净分，和为 0。 */
    val net: List<Int>,
    val nextDealer: Int,
    /** 长度 4，按座位，用于复盘。此字段加入前保存的牌局为空。 */
    val hands: List<FinalHand> = emptyList(),
)

@Serializable
data class SeatView(
    val seat: Int,
    val handCount: Int,
    val melds: List<Meld>,
    val discards: List<Tile>,
    /** 定缺阶段内只对本人可见，四家都选定后公开。 */
    val missingSuit: Suit?,
    val dingQueChosen: Boolean,
    val won: WinRecord?,
    /** 该座位的手牌（已排序，含刚摸的牌），只发给已胡玩家观看，本人座位及其他情况为 null。 */
    val hand: List<Tile>? = null,
    /** 该座位刚摸的牌，可见范围同 [hand]。 */
    val drawn: Tile? = null,
)

/**
 * 某个座位能看到的牌局快照。服务端按座位裁剪，不含牌墙。
 * 本人胡牌或局末之前，他人的胡牌记录不含计番，[payments] 为空。
 * 本人胡牌后不再参与本局，可以看到其余各家手牌，见 [SeatView.hand]；未胡玩家的视图不含他人暗手。
 */
@Serializable
data class RoundView(
    val roundNo: Int,
    val mySeat: Int,
    val dealer: Int,
    val phase: Phase,
    /** 当前决策编号。客户端发操作时带上，编号过期的操作会被拒绝。 */
    val decisionId: Int,
    val wallRemaining: Int,
    /** 当前轮到摸打的座位。 */
    val currentSeat: Int,
    /** 本人手牌（已排序，含刚摸的牌）。 */
    val myHand: List<Tile>,
    val myDrawn: Tile?,
    val seats: List<SeatView>,
    /** 最近一张等待响应或刚打出的弃牌。 */
    val lastDiscard: Tile?,
    val lastDiscardSeat: Int?,
    /** 本人当前可执行的操作，为空表示等待他人。 */
    val legal: List<Action>,
    /**
     * 正在等待作出决定的座位。定缺阶段为尚未选定的座位，本人回合为当前座位。
     * 弃牌或抢杠响应窗口内不暴露谁有碰杠胡选项：对所有视图都列出除出牌（补杠）者外仍在局的全部座位，
     * 本人是否需要决定以 [legal] 为准。
     */
    val waitingFor: List<Int>,
    /** 本人处于过手胡（放弃胡牌后到下一次摸牌前）。 */
    val passedHu: Boolean,
    val payments: List<Payment>,
    val result: RoundResult?,
    /** 抢杠响应窗口中正在补杠的牌，其余时候为 null。此时 lastDiscard 不表示这张牌。 */
    val robTile: Tile? = null,
    /** 正在补杠（可被抢）的座位。 */
    val robSeat: Int? = null,
) {
    /** 本人未胡且本局未结束，不能看牌型、番数、收付和战绩。 */
    val scoresHidden: Boolean get() = phase != Phase.FINISHED && seats[mySeat].won == null
}

/** 按收信人的牌局视图裁剪事件。 */
fun RoundEvent.visibleTo(view: RoundView): RoundEvent =
    if (this is RoundEvent.Won && view.scoresHidden) RoundEvent.Won(wins.map { it.concealed() }) else this

sealed interface ApplyResult {
    data class Ok(val events: List<RoundEvent>) : ApplyResult
    data class Rejected(val code: RejectCode, val message: String) : ApplyResult
}

enum class RejectCode { STALE_DECISION, NOT_YOUR_TURN, ILLEGAL_ACTION, ROUND_FINISHED }

/** 一局牌的状态机。实例只能被单线程（房间协程）调用。 */
interface Round {
    val roundNo: Int
    val phase: Phase
    val result: RoundResult?
    val decisionId: Int

    fun apply(seat: Int, decisionId: Int, action: Action): ApplyResult
    fun view(seat: Int): RoundView

    /** 完整状态序列化，用于 SQLite 快照和重启恢复。 */
    fun snapshot(): String
}

/** 实现见 mj.rules.game.LinshuiRounds。 */
interface RoundFactory {
    fun start(setup: RoundSetup): Round
    fun restore(snapshot: String): Round

    /** 按种子洗出 120 张牌序，种子相同结果相同。 */
    fun shuffledWall(seed: Long): List<Tile>
}
