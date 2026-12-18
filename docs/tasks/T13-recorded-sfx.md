# T13 去掉合成音效，改用真实录音（安卓）

用户试听后认为合成音效不符合游戏场景，要求任何情况下都不使用合成音效。T11 的出牌、碰、杠、胡音效和 T12 的摸牌声都是 `tools/sounds/generate.py` 合成的，本卡把它们全部移除，出牌和摸牌换成真实录音，碰、杠、胡只用 T12 的真人喊牌。分支 `task/t13-recorded-sfx` 从 `task/t12-voice` 开出，worktree 为 `/home/wjtx/yt/game-wt/t13-recorded-sfx`，只在此目录内工作。

## 素材

素材在仓库外的 `/home/wjtx/yt/mahjong-audio/src/`，只读，只复制音频，不执行或构建其中任何代码。

| 用途 | 文件 | 上游与许可 |
| --- | --- | --- |
| 出牌（牌落桌面） | `whmj.cocos2d_client/assets/game/MJ_weihai_/res/1/audio/ChuPai.mp3` | github.com/hjj2017/whmj.cocos2d_client@7a1bc25，Apache-2.0 |
| 本人摸牌 | `beimi/client/version/chess/assets/resources/sounds/deal.mp3` | github.com/calanay/beimi@5773bf2，Apache-2.0（许可已在 T12 归档） |

原样复制，不转码、不改音量，命名为 `sfx_discard.mp3`、`sfx_draw.mp3`。whmj 的许可全文连同上游地址、提交号和所用文件，参照已有格式放到 `android/src/main/assets/licenses/`，beimi 的许可文件补上 `deal.mp3`。

## 要做的事

1. **删除合成音效**：删除 `android/src/main/res/raw/` 下的 `discard.wav`、`draw.wav`、`peng.wav`、`gang.wav`、`hu.wav`，删除 `tools/sounds/`（目录为空则一并删掉）。仓库里不得再有生成音频的脚本或合成音频，代码中不得再引用它们。
2. **出牌与摸牌**：`TableSound.DISCARD`、`DRAW` 改用上表录音，触发规则和时序沿用 T12：出牌四家都播，积压只播最后一张，随后报牌；摸牌只在本人摸牌时播。录音若开头有明显静音，在代码里按实测调整延迟，不要修改音频文件，在报告中写明实测值。
3. **碰、杠、胡**：去掉 `SoundKind.EFFECT` 和 `PENG`、`GANG`、`HU` 这三个合成音效。语音开启时照旧喊“碰”“杠”“自摸”“胡”；语音关闭时碰、杠、胡无声，不得回退到任何合成音。
4. **开关含义**：“音效”开关管出牌和摸牌的录音，“语音”开关管报牌和喊牌，“震动”不变。两者独立，设置页和持久化不变。
5. 其余要求沿用 T11、T12：去重、重连不重放、后台不出声、失败静默、`R.raw` 常量引用。

不做：新的喊牌或报牌素材，背景音乐，环境声。服务端、`rules/`、`shared/` 不动，不引入新依赖。

## 验收

- `./gradlew :android:testDebugUnitTest :android:assembleDebug` 通过。已有测试只允许修改断言合成音效的部分，改为新行为，不得为通过而删减其他覆盖。本 worktree 没有 `keystore.properties`，不要跑 release 变体，也不要生成密钥。
- 新增或修改的测试覆盖：语音关闭时碰、杠、胡不产生任何声音；语音开启时只有喊牌；出牌、摸牌映射到新录音；`TableSound` 中没有任何资源指向已删除的文件。
- `git ls-files | grep -E '\.wav$|tools/sounds'` 无输出。
- 截图应无变化，若有变化说明原因。`ScreenTest` 保持手动帧时钟。
- 报告给出：新增文件的大小与校验和（与上游逐字节一致），录音开头静音的实测值和所设延迟，debug APK 前后体积。真机听感未经验证，如实写明。

不要连接手机，不要部署，不要连接任何远程服务器。完成后提交到 `task/t13-recorded-sfx`，不要合并或推送，按 [协作约定](README.md) 报告。
