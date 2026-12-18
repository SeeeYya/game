# 任务卡与协作约定

| 卡 | 内容 | 目录 | 分支 |
| --- | --- | --- | --- |
| [T1](T1-scoring.md) | 判胡、计番、查叫 | `rules/src/*/kotlin/mj/rules/scoring/` | `task/t1-scoring` |
| [T2](T2-round.md) | 单局状态机、结算、庄家 | `rules/src/*/kotlin/mj/rules/game/` | `task/t2-round` |
| [T3](T3-server.md) | Ktor 服务端、房间、持久化、机器人 | `server/` | `task/t3-server` |
| [T4](T4-android.md) | 安卓客户端 | `android/` | `task/t4-android` |
| [T5](T5-deploy.md) | 镜像、Compose、运维脚本、部署文档 | `deploy/`、`tools/`、`docs/deploy.md` | `task/t5-deploy` |
| [T6](T6-history-server.md) | 战绩接口、抢杠视图 | `server/`、`rules/.../game/` | `task/t6-history-server` |
| [T7](T7-history-android.md) | 战绩界面、牌组显示、抢杠提示 | `android/` | `task/t7-history-android` |
| [T8](T8-review-fixes.md) | 代码审查修复 | T8a：`server/`、`rules/.../game/`；T8b：`android/` | `task/t8a-fixes-server`、`task/t8b-fixes-android` |
| [T9](T9-m5-prep.md) | M5 准备：生产部署脚本、内存压测；正式包、网络诊断 | T9a：`deploy/`、`tools/`、`server/`；T9b：`android/` | `task/t9a-deploy-prod`、`task/t9b-android-release` |
| T10 | 牌桌界面与动画重做（集成方直接完成，无任务卡） | `android/` | `task/t10-table-ui` |
| [T11](T11-sound.md) | 出牌、碰、杠、胡音效与开关 | `android/`、`tools/sounds/` | `task/t11-sound` |
| [T12](T12-voice.md) | 喊牌、报牌语音，摸牌声，震动 | `android/`、`tools/sounds/` | `task/t12-voice` |
| [T13](T13-recorded-sfx.md) | 去掉全部合成音效，改用真实录音 | `android/`、`tools/sounds/` | `task/t13-recorded-sfx` |

## 约定

1. 每张卡在自己的 git worktree 和分支上开发，只改上表中自己负责的目录。规则、协议以 README 第 3 节和第 5 节为准。
2. 共享接口是 `rules/src/main/kotlin/mj/rules/api/` 和 `shared/src/main/kotlin/mj/shared/`。各卡按接口编程，不得修改其中已有的声明。确需修改时，在最终报告中写明原因和建议改法，由集成方统一调整。可以只新增、不改动已有内容的情况也要在报告中列出。
3. 开始前执行 `source tools/env.sh`。构建用仓库内的 `./gradlew`，不要升级 Gradle、Kotlin、AGP 等版本。
4. 测试数据统一用 `Tiles.parse` 简写：`w` 万、`s` 条、`p` 筒，`1z` 中、`2z` 发、`3z` 白。
5. 本机内存紧张，跑 Gradle 时不要同时开多个守护进程，任务结束时执行 `./gradlew --stop`。
6. 完成后在分支上提交（可多次提交，提交信息写清楚做了什么），工作区保持干净。最终报告写明：完成了哪些要求、测试命令与结果、未完成或暂定的处理、对共享接口的修改建议。
7. 遇到 README 规则未覆盖的情形，按最合理的方式实现，集中写成常量或注释并在报告中列出，不要停下来等确认。
8. 所有音频（音效、语音、音乐）只用现成的真实录音，不得用脚本、TTS 或其他方式合成。没有合适录音的事件保持无声。
