# T7 战绩界面与牌桌细节（安卓）

真机测试已通过（布局、点击、重连都正常），本卡补齐战绩查询并改进两处细节。共享接口已由集成方更新（`MatchSummary`、`MatchDetail`、`RoomView.match`、`RoundView.robTile`、`RoundView.robSeat`），服务端实现由 T6 并行开发，你这边按协议实现，测试用假数据或模拟服务器。

## 要做的事

1. **战绩**：大厅顶栏加“战绩”入口。列表页调用 `GET /api/matches`（`Authorization: Bearer <token>`），每项显示日期时间、房间号、局数进度、四家昵称与总分（本人高亮，正负着色）、是否解散。点进详情调用 `GET /api/matches/{roomId}`，按局展示胡牌记录、逐项计番、收付、查叫，复用现有结算组件。
2. **整场结束排名**：房间 `FINISHED` 时优先用 `RoomView.match` 展示总排名，替换现在依据本地缓存推算的做法。
3. **牌组完整显示**：碰显示 3 张，明杠、补杠显示 4 张，暗杠显示两侧牌背、中间两张牌面。本人牌组正常大小，对手牌组可缩小，注意横屏下不要挤压手牌区和牌河。
4. **抢杠提示**：`robTile` 非 null 时在补杠者 `robSeat` 的牌组旁高亮这张牌并标“补杠”，本人可抢时胡按钮显示“抢杠胡”。
5. **验收**：`./gradlew :android:assembleDebug :android:testDebugUnitTest` 通过；更新 `android/screenshots/`，新增战绩列表、战绩详情、抢杠窗口、完整牌组（含四种牌组）截图。

完成后提交到 `task/t7-history-android`，按 [协作约定](README.md) 报告。
