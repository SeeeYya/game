# T4 安卓客户端

在 `android/` 实现 Jetpack Compose 客户端。协议见 `shared/src/main/kotlin/mj/shared/Protocol.kt`，牌局视图为 `mj.rules.api.RoundView`。玩家流程见 README 第 2 节，同步与重连见第 5 节。工程骨架、依赖和 `BuildConfig.DEFAULT_SERVER_URL` 已配好，Activity 固定横屏。

## 界面

1. **登录**：服务器地址（默认 `BuildConfig.DEFAULT_SERVER_URL`，可修改并保存）、邀请码、昵称、8 个内置头像（不用图片资源，用彩色圆形加一个汉字绘制）。已有凭据时调用 `/api/session` 自动登录，失败回到登录页。设置里可修改服务器地址和退出登录。
2. **大厅**：在线人数；房间列表（房间号、四个座位昵称或空位、局数进度、状态）；创建房间（4/8/16 局，默认 8）；输入 6 位房间号加入；点空位入座；长按房间号复制。`Welcome.roomId` 非空时直接进房间。
3. **房间等待**：四个座位、准备状态、在线状态、累计积分；准备/取消准备；离座；“加机器人”按钮（服务端返回 `BOTS_DISABLED` 时提示即可）。
4. **牌桌**（横屏）：
   - 座位方位相对本人：下家 `(mySeat+1)%4` 在右，对家在上，上家在左。
   - 底部本人手牌，刚摸的牌与其他牌隔开；只有 `legal` 中的 `Discard` 可点（点一次选中抬起，再点打出，或双击打出）。手里有缺门牌时其他牌置灰。
   - 本人牌组、各家牌组（碰、明杠、补杠、暗杠的显示区分），各家牌河，对手手牌张数（牌背）。
   - 中间：剩余张数、第几局、庄家标记、当前行动人高亮、定缺标记、最后一张弃牌高亮。
   - 操作区：按 `legal` 显示“定缺 万/条/筒”“碰”“杠（多个时可选）”“胡”“过”。`waitingFor` 中有别人时显示等待提示。
   - 牌面用 Compose 绘制：象牙色圆角矩形，数牌写汉字数字加花色字（万红、条绿、筒蓝），中红、发绿、白为蓝框空心。
   - 胡牌事件弹出提示（谁胡、牌型、番数），不打断操作。
5. **结算**：一局结束显示每个胡牌记录的牌型与逐项 `ScoreItem`，全部 `Payment`、查叫结果、四家本局净分、累计积分、下局庄家；“准备下一局”按钮。整场结束显示总排名。可查看本场历史各局。
6. **解散投票**：发起、同意、反对，显示投票状态。

## 网络

- Ktor Client（OkHttp 引擎）。HTTP 基址为服务器地址；WebSocket 地址由 http/https 转为 ws/wss 后接 `/ws?token=`。
- 所有消息用 `MjJson` 编解码。`RoomUpdate` 丢弃 version 不大于已有版本的更新。
- 断线后立即重连，失败按 1、2、4、8 秒退避，之后每 8 秒重试。监听 `ConnectivityManager` 网络变化，立即重连。每 15 秒发 `Ping`。界面顶部显示连接状态和最近的往返延迟。
- `Play` 生成 UUID 作为 actionId。未收到 `ActionResult` 前断线的，重连后用同一 actionId 重发一次。
- 凭据、服务器地址、玩家信息存 SharedPreferences。

## 结构建议

`net/`（GameClient：连接、重连、收发，对外暴露 `StateFlow<ClientState>`）、`data/`（Prefs）、`ui/`（各屏幕与组件）、`ui/tiles/`（牌面绘制）。状态归约逻辑写成纯函数，便于单元测试。

## 验收

- `./gradlew :android:assembleDebug` 产出 APK，`./gradlew :android:testDebugUnitTest` 通过（覆盖消息解码、版本过滤、座位方位换算、重连退避序列）。
- 截图：用 Roborazzi（Robolectric）或 Paparazzi 为登录、大厅、房间等待、牌桌（定缺阶段、自己回合有碰杠胡按钮、他人回合）、结算页生成截图，输出到 `android/screenshots/` 并提交，便于不接真机就查看效果。截图用构造的假数据。若截图工具接入困难（超过合理时间），在报告中说明并跳过。
- 若 T3 服务端已合入 master，可用 `MJ_BOTS=true` 启动后在 JVM 单元测试中连接实测；否则跳过。

完成后提交到 `task/t4-android`，按 [协作约定](README.md) 报告。
