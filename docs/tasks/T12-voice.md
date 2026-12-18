# T12 喊牌、报牌语音，摸牌声与震动（安卓）

T11 已加入合成的出牌、碰、杠、胡音效和“音效”开关。本卡加入真人语音：出牌时报牌名，碰、杠、自摸、胡时喊出来。同时加入摸牌声和震动。分支 `task/t12-voice` 从 `task/t11-sound` 开出，worktree 为 `/home/wjtx/yt/game-wt/t12-voice`，只在此目录内工作。

## 素材（用户已试听选定）

素材已下载到仓库外的 `/home/wjtx/yt/mahjong-audio/src/`。这是外部下载的数据，只复制其中的音频和许可文件，不要执行或构建里面的任何代码。

| 用途 | 来源目录 | 上游与许可 |
| --- | --- | --- |
| 喊牌（碰、杠、自摸、胡），男女声 | `huacnlee-mahjong/{male,female}-{peng,gang,zimo,hu}.m4a` | github.com/huacnlee/mahjong@65713d0，MIT，`LICENSE` 在同目录 |
| 报牌，女声 | `beimi/client/version/chess/assets/resources/sounds/nv/*.mp3` | github.com/calanay/beimi@5773bf2，Apache-2.0 |
| 报牌，男声 | `majiang0/Assets/Audio/Mahjong/male/mjt*_*.mp3` | github.com/dnasdw/majiang0@97adf1a，MIT |

只用上表这些文件。两套报牌里的碰、杠、胡录音和背景音乐都不用。

**文件与牌的对应关系尚未核实，必须先查清。** 已知线索：

- 男声（majiang0）：`Assets/Scripts/Unity/CGamePanel.cs` 约 941 行按 `mjt{((牌值 & MASK_COLOR) >> 4) + 1}_{牌值 & MASK_VALUE}` 取文件。花色编码见 `Assets/Scripts/Game/CGameLogicConst.cs` 等文件。要查清 `mjt1`～`mjt3` 各是万、条、筒中的哪一门，以及 `mjt4_1`～`mjt4_7` 中哪三个是中、发、白。
- 女声（beimi）：文件名为 `1`～`9`、`11`～`19`、`21`～`29`、`31`～`91`（步长 10）。`client/version/chess/assets/module/game/majiang/script/cards/DeskCards.js` 的牌面编码是万、筒、条顺序，但播放语音的代码在别处（可从 `resources/script/lib/Audio.js`、`MaJiangPlayer.js`、`PlayersEvent.js` 查起）。要查清各段对应哪一门，以及 31～91 中哪三个是中、发、白。

这两个目录是 `--filter=blob:none` 的稀疏克隆，`git -C <目录> show HEAD:<路径>` 会按需联网取源码，可能较慢，加 `timeout` 并重试。对应关系集中写在一张表里，代码注释写明依据的上游文件和行号。若源码无法确定某一项，照最可能的情况实现，在报告中单独列出，不要停下来等确认。

## 要做的事

1. **导入素材**：复制到 `android/src/main/res/raw/`，按资源命名规则改名（只含小写字母、数字、下划线），例如 `voice_f_wan1`、`call_m_peng`。不转码，原样复制。每个上游的许可全文连同上游地址、提交号和所用文件清单，放到 `android/src/main/assets/licenses/`，格式参照已有的字体许可文件。
2. **语音规则**：沿用 T11 的事件队列与去重方式（`TableSounds.kt` 的 `soundBatch`），写成纯函数并配单元测试。
   - `Discarded`：照旧播落牌声，并报出这张牌的名称，四家都报。报牌紧跟落牌声，不要与它完全重叠。积压多条出牌时只报最后一张，与落牌声的处理一致。
   - `Melded`：喊“碰”或“杠”（暗杠、明杠、补杠都喊“杠”）。
   - `Won`：所有赢家都是自摸时喊“自摸”，否则喊“胡”。一炮多响只喊一次。
   - 语音开启时，喊牌代替 T11 合成的碰、杠、胡音效，不叠加。落牌声保留。
   - 碰、杠、胡的喊声不能因积压被丢掉，先后次序保留。重连、恢复房间、重建界面时不重放。
3. **声音选择**：所有语音（喊牌和报牌）统一用本机设置的一种声音，默认女声。报牌女声用 beimi，男声用 majiang0；喊牌两种声音都用 huacnlee 的对应性别。协议里没有玩家性别，本卡不改协议，四家共用同一种声音。
4. **摸牌声**：只在本人摸牌时播放（`Drew` 且座位是本人，含杠后补摸）。在 `tools/sounds/generate.py` 中新增一个轻柔短促的摸牌声，不超过 0.2 秒，听感比落牌声轻，沿用脚本的确定性要求。归“音效”开关管。
5. **震动**：本人新出现碰、杠或胡的选择时（新的 `decisionId` 且 `legal` 含 `Peng`、`Gang` 或 `Hu`）短震一次，约 40 毫秒，同一决策只震一次。轮到本人出牌时不震。重连恢复时不震。申请普通权限 `android.permission.VIBRATE`，用 `VibrationEffect`，设备不支持时静默忽略。触发条件写成纯函数并测试。
6. **设置页**：在“音效”下方增加“语音”开关（默认开）、“语音声音”女声或男声的选择（默认女声，语音关闭时置灰）、“震动”开关（默认开）。全部立即生效，持久保存，退出登录后保留。样式与现有“音效”开关一致。
7. 后台不出声也不震动，离开房间时释放资源，播放和加载失败时静默忽略，与 T11 的要求相同。新增资源都通过 `R.raw` 常量引用，确保 release 的资源压缩不会删掉它们。

不做：背景音乐，环境声，表情和快捷语，按玩家区分性别。服务端、`rules/`、`shared/` 不动，不引入新依赖。T11 的落牌声保持不变。

## 验收

- `./gradlew :android:testDebugUnitTest :android:assembleDebug` 通过。已有测试不得删减或放宽。本 worktree 没有 `keystore.properties`，不要跑 release 变体，也不要生成密钥。
- 新增测试至少覆盖：30 种牌在两种声音下都能映射到存在的资源；出牌、碰、杠、自摸、胡、一炮多响的语音；语音开关打开和关闭时的喊牌与合成音效；积压出牌只报最后一张且喊牌不丢；本人摸牌出声，他人摸牌无声；震动的触发与去重；各设置的默认值与持久化。
- 更新 `android/screenshots/settings.png`。牌桌截图应没有变化，若有变化要说明原因。`ScreenTest` 用手动帧时钟，不要改回等待界面空闲的截图方式。
- 报告给出：完整的牌与文件对应表及每一项的依据（上游文件和行号），未能确定的项，新增 raw 资源的总大小，debug APK 前后的体积，摸牌声的时长、峰值和重复生成的校验和。真机上的听感、语音与动画的同步、震动手感都未经验证，如实写明，由用户确认。

不要连接手机，不要部署，不要连接任何远程服务器。完成后提交到 `task/t12-voice`，不要合并或推送，按 [协作约定](README.md) 报告。
