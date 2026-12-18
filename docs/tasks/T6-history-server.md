# T6 战绩接口与抢杠视图（服务端 + 规则视图）

真机测试已通过，本卡补齐 M4 的战绩查询，并让抢杠窗口在视图中有独立字段。共享接口已由集成方更新（见 `shared/.../Protocol.kt` 的 `MatchSummary`、`MatchDetail`、`RoomView.match`，以及 `rules/.../api/Round.kt` 的 `RoundView.robTile`、`robSeat`），不要再改这些声明。

## 要做的事

1. **战绩持久化**：新增 matches 表（或扩展现有 rooms 表），记录每场的房间号、开始与结束时间、状态、是否解散、局数、已打局数、四家玩家与累计积分。开局、每局结束、打满、解散时更新。已有数据库需能自动迁移（启动时建表即可，不要求迁移历史数据）。
2. **接口**：`GET /api/matches` 返回本人参与过的最近 50 场（新的在前），`GET /api/matches/{roomId}` 返回 `MatchDetail`（含各局 `RoundResult`），非参与者返回 404。两个接口用 `Authorization: Bearer <token>` 鉴权，无效凭据返回 401 和 `ApiError(INVALID_TOKEN)`。只有开局后的牌局才算一场。
3. **整场结束视图**：房间进入 `FINISHED` 后发给原参赛者的最后一次 `RoomUpdate` 里填上 `RoomView.match`。
4. **抢杠视图**（`rules/src/main/kotlin/mj/rules/game/`）：补杠后等待抢杠响应期间，`RoundView.robTile`、`robSeat` 填补杠的牌与座位，`lastDiscard`、`lastDiscardSeat` 保持为真正的最后一张弃牌，不再复用。窗口结束后两个字段回到 null。机器人策略按需适配。
5. **测试**：战绩接口（本人可见、他人 404、无效凭据 401、打满与解散都出现在列表中、积分与 `RoundResult.net` 累加一致）；抢杠窗口视图字段（在 rules 测试里构造补杠被抢与未被抢两种情况）。`./gradlew :rules:test :server:test` 全部通过。

完成后提交到 `task/t6-history-server`，按 [协作约定](README.md) 报告。
