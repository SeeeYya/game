# T3 Ktor 服务端

在 `server/` 实现完整服务端。协议见 `shared/src/main/kotlin/mj/shared/Protocol.kt`（文件头注释列出了全部 HTTP 与 WebSocket 接口），牌局逻辑通过 `mj.rules.api.RoundFactory` 调用，生产实现为 `LinshuiRounds(LinshuiScoring)`（T1、T2 并行开发中，合入 master 前是 `TODO()` 桩）。设计依据 README 第 2、5 节。

## 配置（环境变量）

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `MJ_PORT` | 8080 | 监听 `0.0.0.0` |
| `MJ_DB` | `./data/mj.db` | SQLite 文件，目录不存在时创建 |
| `MJ_ADMIN_TOKEN` | 无 | 未设置时 `/api/admin/*` 一律拒绝 |
| `MJ_BOTS` | `false` | 开启开发用机器人 |
| `MJ_BOT_DELAY_MS` | 800 | 机器人每步操作前的延迟 |
| `MJ_VOTE_GRACE_MS` | 60000 | 掉线后投票仍等该玩家表态的宽限期 |

## 命令行子命令

`java -jar game-server.jar` 无参数时启动服务；另支持：

- `invite <n>`：直接写库生成 n 个邀请码并打印，每行一个。
- `backup <path>`：用 `VACUUM INTO` 做在线备份。
- `close-room <roomId>`：关闭房间。

## 功能

1. **身份**：邀请码 8 位（去掉易混字符），一次性。兑换后创建玩家并签发随机凭据（32 字节，base64url），库中只存 SHA-256。`/api/session` 校验凭据。昵称 1～12 字，头像编号 0～7。
2. **连接**：`/ws?token=`。WebSocket 设 15 秒 ping、45 秒超时。同一玩家新连接建立后关闭旧连接。连接后依次发 `Welcome`、`Lobby`，已入座则再发该房间 `RoomUpdate`。
3. **房间**：6 位数字房间号。每个房间一个协程串行处理消息（Channel 或 Mutex），房间之间互不阻塞。一个玩家同时只能占一个座位（全局约束，并发抢座只成功一次）。局数只允许 4、8、16。
4. **开局**：坐满 4 人且全部准备后开局。首局随机选庄，之后取 `RoundResult.nextDealer`。每局牌墙用随机种子 `shuffledWall(seed)`，种子入库。一局结束进入 `BETWEEN_ROUNDS`，清空准备状态；打满局数进入 `FINISHED` 并释放座位。累计积分按 `RoundResult.net` 累加。
5. **牌局操作**：`Play` 转给 `Round.apply`。按 `actionId` 在房间内去重，重复请求返回首次的 `ActionResult`。`RejectCode` 映射为同名 `ErrorCode`。
6. **广播**：房间每次变化 `version` 加 1，给房间内每个在线玩家发按其座位裁剪的 `RoomUpdate`（`round = round.view(seat)`），附本次公开事件。大厅摘要变化时给所有在线连接发 `Lobby`。
7. **离线**：断线保留座位，`RoomSeat.online` 置 false，不替其操作。重连后发最新快照。
8. **解散**：牌局中任一玩家发起 `VoteDissolve(true)`，其余在线真人全部同意则解散，任一反对则取消投票。掉线者在宽限期内仍须表态，超时未归才不再等待。已完成的局保留在战绩中。
9. **持久化**：SQLite 表至少包括 players、sessions、invites、rooms（房间 JSON，含 `Round.snapshot()`）、round_results、processed_actions。每次成功操作在一个事务里写入房间快照和动作记录，然后再广播。启动时恢复所有未结束的房间，用 `RoundFactory.restore` 还原牌局。
10. **机器人**（`MJ_BOTS=true`）：`AddBot` 在空位加入机器人（`PlayerInfo.isBot = true`），机器人自动准备。轮到机器人有合法操作时，延迟后按简单策略行动：定缺选张数最少的一门；能胡就胡；能杠就杠；碰牌随机；出牌优先缺门牌，其次孤张字牌、孤张边张，再次随机。机器人不计入在线人数，房间只剩机器人时自动解散。

## 代码结构建议

`Main.kt`（入口与子命令）、`Config.kt`、`db/`（JDBC 访问，不引入 ORM）、`auth/`、`room/`（Room、RoomManager、Bot）、`ws/`（连接管理）、`http/`（路由）。`RoundFactory` 通过构造注入，便于测试。

## 测试

`./gradlew :server:test` 全部通过。用 `testApplication` 和 WebSocket 客户端，至少覆盖：

- 兑换邀请码、恢复登录、无效凭据被拒。
- 同一账号并发抢两个座位只成功一次；两个房间并行互不干扰。
- 重复 `actionId` 只执行一次，返回相同结果；过期 `decisionId` 返回 `STALE_DECISION`。
- 1 名测试客户端加 3 个机器人打完一场 4 局；所有局 `net` 之和为 0，累计积分一致。
- 重启恢复：同一数据库关闭服务再启动，房间、座位、牌局状态和积分一致，可继续打。
- 测试客户端只能收到本人手牌。

T1、T2 合入 master 前，测试用自写的简单 `RoundFactory` 假实现。集成方会在 T1、T2 合入后通知你执行 `git merge master`，之后把上面的端到端测试切换到 `LinshuiRounds(LinshuiScoring)`。

完成后提交到 `task/t3-server`，按 [协作约定](README.md) 报告。另需确认 `./gradlew :server:buildFatJar` 产出 `server/build/libs/game-server.jar`，并能用 `MJ_PORT=18300 MJ_BOTS=true java -jar ...` 启动。
