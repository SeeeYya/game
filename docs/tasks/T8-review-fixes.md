# T8 代码审查修复

代码审查（提交 6538fe8）结论：单局状态机和计番无正确性缺陷，发现以下 5 个问题，全部修复。行号以审查时的提交为准，T6、T7 合入后可能有偏移。

| # | 级别 | 问题 | 服务端/规则（T8a） | 安卓（T8b） |
| --- | --- | --- | --- | --- |
| 1 | 中 | 响应窗口的 `waitingFor` 和广播的 `Passed(seat)` 暴露谁有碰杠胡选项 | `LinshuiRound` 按 `RoundView.waitingFor` 新注释生成视图，不再产生 `Passed` 事件；补测试：有人可碰时其他三家视图相同、事件中无 `Passed` | 牌桌等待提示不点名，响应窗口显示“等待其他玩家”，本人需决定时仍显示操作按钮 |
| 2 | 中 | 出牌处理遇内部错误时回的是 `Error` 而不是 `ActionResult`，客户端一直卡在待确认状态 | `Play` 处理的任何异常都回 `ActionResult(actionId, false, ApiError(INTERNAL, ...))`；补测试（注入一次写库失败） | 收到 `RoomUpdate` 时，若待确认出牌的 `roundNo` 或 `decisionId` 与当前视图不一致则清除；另加 10 秒超时清除并提示 |
| 3 | 低 | 服务端回退（备份恢复、回滚）后房间版本号变小，客户端丢弃全部更新 | — | 每次收到 `Welcome` 后，无条件接受下一条 `RoomUpdate` 作为新的版本基线 |
| 4 | 低 | 凭据失效时服务端直接断开，客户端无限重连 | WebSocket 凭据无效时先发 `ServerMsg.Error(ApiError(INVALID_TOKEN))` 再关闭；补测试 | 处理该错误回到登录页；另外连续 3 次握手失败时调一次 `/api/session`，401 则回登录页 |
| 5 | 低 | 机器人行动抛异常后不再重新安排，整桌停住 | 异常分支退避（如 1 秒、上限 10 秒）后重新 `scheduleBot`；补测试 | — |

要求：`./gradlew :rules:test :server:test`（T8a）、`./gradlew :android:testDebugUnitTest :android:assembleDebug`（T8b）全部通过，每个修复都有对应测试。按 [协作约定](README.md) 报告。
