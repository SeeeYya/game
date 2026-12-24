package mj.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mj.rules.api.Action
import mj.rules.api.RoundEvent
import mj.rules.api.RoundResult
import mj.rules.api.RoundView

/*
 * 客户端与服务端协议。
 *
 * HTTP，基址为登录页填写的服务器地址，例如 http://192.168.10.40:18300 或 https://mj.example.com
 *   GET  /api/health                      -> "ok"
 *   POST /api/redeem   RedeemRequest      -> AuthResponse     兑换邀请码，首次进入
 *   POST /api/session  SessionRequest     -> AuthResponse     用保存的凭据恢复登录
 *   POST /api/admin/invites  CreateInvitesRequest -> InvitesResponse   需请求头 X-Admin-Token
 *   GET  /api/matches                  -> List<MatchSummary>  本人参与过的牌局，新的在前，最多 50 场
 *   GET  /api/matches/{roomId}         -> MatchDetail         仅参与者可查
 *   以上两个接口需请求头 Authorization: Bearer <token>。
 *   失败时返回 4xx 和 ApiError。
 *
 * WebSocket：/ws?token=<token>，文本帧，每帧一条 ClientMsg / ServerMsg 的 JSON（使用 [MjJson]）。
 *   连接后服务端先发 Welcome，再发 Lobby；若玩家已入座再发 RoomUpdate。
 *   同一玩家新连接建立后旧连接被关闭。
 */

const val PROTOCOL_VERSION = 1

val MjJson: Json = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class PlayerInfo(val id: String, val nickname: String, val avatar: Int, val isBot: Boolean = false)

@Serializable
data class RedeemRequest(val code: String, val nickname: String, val avatar: Int)

@Serializable
data class SessionRequest(val token: String)

@Serializable
data class AuthResponse(val player: PlayerInfo, val token: String)

@Serializable
data class CreateInvitesRequest(val count: Int = 1)

@Serializable
data class InvitesResponse(val codes: List<String>)

enum class ErrorCode {
    BAD_REQUEST,
    INVALID_INVITE,
    INVALID_TOKEN,
    ROOM_NOT_FOUND,
    ROOM_FULL,
    SEAT_TAKEN,
    ALREADY_SEATED,
    NOT_IN_ROOM,
    GAME_IN_PROGRESS,
    BOTS_DISABLED,
    STALE_DECISION,
    NOT_YOUR_TURN,
    ILLEGAL_ACTION,
    ROUND_FINISHED,
    INTERNAL,
}

@Serializable
data class ApiError(val code: ErrorCode, val message: String)

enum class RoomStatus {
    /** 未坐满或未全部准备。 */
    WAITING,

    /** 一局进行中。 */
    PLAYING,

    /** 一局结束，等待四家准备下一局。 */
    BETWEEN_ROUNDS,

    /** 整场打完或已解散，只读。 */
    FINISHED,
}

@Serializable
data class RoomSummary(
    val roomId: String,
    val status: RoomStatus,
    /** 长度 4，空位为 null。 */
    val seats: List<PlayerInfo?>,
    /** 已开始的局数，未开局为 0。 */
    val roundNo: Int,
    val totalRounds: Int,
)

@Serializable
data class LobbyView(val onlineCount: Int, val rooms: List<RoomSummary>)

@Serializable
data class RoomSeat(
    val player: PlayerInfo,
    val ready: Boolean,
    val online: Boolean,
    /** 本场累计积分。 */
    val total: Int,
    /** 胡牌后正在观看的座位，未观看为 null。每局结束时清空。 */
    val watching: Int? = null,
)

@Serializable
data class DissolveVote(
    val requestedBy: Int,
    /** 长度 4，按座位，未表态为 null。 */
    val votes: List<Boolean?>,
)

/** 延长对局一次可加的局数。 */
val EXTEND_OPTIONS = listOf(8, 16)

@Serializable
data class ExtendVote(
    val requestedBy: Int,
    /** 通过后增加的局数，取自 [EXTEND_OPTIONS]。 */
    val rounds: Int,
    /** 长度 4，按座位，未表态为 null。 */
    val votes: List<Boolean?>,
)

@Serializable
data class RoomView(
    val roomId: String,
    /** 房间状态版本号，每次变化递增。客户端丢弃版本不大于已有版本的更新。 */
    val version: Long,
    val status: RoomStatus,
    val totalRounds: Int,
    val roundNo: Int,
    /** 长度 4，空位为 null。 */
    val seats: List<RoomSeat?>,
    /** 收信人的座位，观战或已离座为 null。 */
    val mySeat: Int?,
    /** 进行中的一局（按收信人座位裁剪），否则为 null。 */
    val round: RoundView?,
    /** 本场已结束各局的结算，按局序。 */
    val history: List<RoundResult>,
    val dissolve: DissolveVote?,
    /** 整场结束（FINISHED）时的参赛者与总分，座位已释放后仍可据此展示排名。 */
    val match: MatchSummary? = null,
    /** 进行中的延长投票。最后一局打完时仍未表决完，则停在 BETWEEN_ROUNDS 等待结果，此时不能准备。 */
    val extend: ExtendVote? = null,
)

/** 一场牌（一个房间从开局到打满或解散）的摘要。 */
@Serializable
data class MatchSummary(
    val roomId: String,
    val startedAt: Long,
    /** 未结束为 null。 */
    val endedAt: Long?,
    val status: RoomStatus,
    val dissolved: Boolean,
    val totalRounds: Int,
    val roundsPlayed: Int,
    /** 长度 4，按座位。 */
    val players: List<PlayerInfo>,
    /** 长度 4，按座位，累计积分。 */
    val totals: List<Int>,
)

@Serializable
data class MatchDetail(val summary: MatchSummary, val rounds: List<RoundResult>)

@Serializable
sealed interface ClientMsg {
    @Serializable @SerialName("ping")
    data class Ping(val clientTime: Long) : ClientMsg

    @Serializable @SerialName("createRoom")
    data class CreateRoom(val totalRounds: Int = 8) : ClientMsg

    /** 入座。seat 为 null 时坐第一个空位。已在本房间时可用于重新订阅房间。 */
    @Serializable @SerialName("joinRoom")
    data class JoinRoom(val roomId: String, val seat: Int? = null) : ClientMsg

    /** 离座。牌局进行中不可离座，需投票解散。 */
    @Serializable @SerialName("leaveRoom")
    data object LeaveRoom : ClientMsg

    /** 准备。四家都准备后开下一局。 */
    @Serializable @SerialName("setReady")
    data class SetReady(val ready: Boolean) : ClientMsg

    /** 开发用：在空位加入机器人。服务端未开启机器人时返回 BOTS_DISABLED。 */
    @Serializable @SerialName("addBot")
    data class AddBot(val seat: Int? = null) : ClientMsg

    /** 牌局操作。actionId 由客户端生成（UUID），重发时保持不变，服务端按 actionId 去重。 */
    @Serializable @SerialName("play")
    data class Play(
        val actionId: String,
        val roundNo: Int,
        val decisionId: Int,
        val action: Action,
    ) : ClientMsg

    /** 胡牌后观看 seat 的视角，null 表示回到自己。手牌已随快照下发，此消息只用于统计观看人数。 */
    @Serializable @SerialName("watch")
    data class Watch(val seat: Int?) : ClientMsg

    /** 发起或回应解散投票。四家中在线者全部同意则解散。 */
    @Serializable @SerialName("voteDissolve")
    data class VoteDissolve(val agree: Boolean) : ClientMsg

    /**
     * 发起或回应延长投票。四家中在线者全部同意则总局数增加 rounds，任一反对则取消，发起者也可借此撤回。
     * 回应时 rounds 须与进行中的投票一致，避免两人同时发起不同局数时被误计为同意。
     */
    @Serializable @SerialName("voteExtend")
    data class VoteExtend(val rounds: Int, val agree: Boolean) : ClientMsg
}

@Serializable
sealed interface ServerMsg {
    @Serializable @SerialName("welcome")
    data class Welcome(
        val player: PlayerInfo,
        val protocolVersion: Int,
        val serverTime: Long,
        /** 玩家当前所在房间，用于断线重进直接回桌。 */
        val roomId: String?,
    ) : ServerMsg

    @Serializable @SerialName("pong")
    data class Pong(val clientTime: Long, val serverTime: Long) : ServerMsg

    @Serializable @SerialName("lobby")
    data class Lobby(val lobby: LobbyView) : ServerMsg

    /** 房间快照（按收信人裁剪），events 为本次变化对应的公开牌局事件。 */
    @Serializable @SerialName("room")
    data class RoomUpdate(val room: RoomView, val events: List<RoundEvent> = emptyList()) : ServerMsg

    /** 收信人已离开房间（主动离座、解散或被管理员关闭）。 */
    @Serializable @SerialName("leftRoom")
    data class LeftRoom(val roomId: String, val reason: String) : ServerMsg

    /** Play 的处理结果。重复 actionId 返回首次结果。 */
    @Serializable @SerialName("actionResult")
    data class ActionResult(val actionId: String, val ok: Boolean, val error: ApiError? = null) : ServerMsg

    @Serializable @SerialName("error")
    data class Error(val error: ApiError) : ServerMsg
}
