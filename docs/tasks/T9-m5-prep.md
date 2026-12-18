# T9 M5 准备：生产部署脚本、内存压测、正式包与网络诊断

真机测试已通过，代码审查问题已修复。本卡为 M5（公网与交付）做准备，只在本机完成和验证，**不得连接或改动 8.134.134.53 等任何远程服务器**，远程执行由集成方在用户确认后进行。

部署目标（供编写脚本参考）：Ubuntu 24.04，2 核，1.6G 内存（可用约 870M，与其他关键服务共用），x86_64，有 Docker 和 compose，无 Java。已有远程管理的 Cloudflare Tunnel（cloudflared 用 host 网络），新增主机名在 Cloudflare 后台指向 `http://127.0.0.1:18300`，所以不需要部署 cloudflared。

## T9a 服务端与部署（`deploy/`、`tools/`、`server/`、`docs/deploy.md`）

1. `deploy/compose.prod.yaml`：生产覆盖文件。端口只绑定 `127.0.0.1:18300:8080`；`mem_limit: 320m`；`JAVA_OPTS` 为 `-Xmx160m -XX:+UseSerialGC -XX:MaxMetaspaceSize=96m -Xss512k -XX:+ExitOnOutOfMemoryError`（可按压测结果调整并说明）；`MJ_BOTS=false`。
2. `tools/deploy-remote.sh <ssh目标> [远程目录]`：本机构建 fat jar 与镜像，`docker save | gzip | ssh ... docker load` 传输，同步 compose 文件与 `.env.example`（远程已有 `.env` 时不覆盖，没有时提示并退出），远程 `docker compose -p linshui-mj ... up -d`，经 ssh 调用健康检查，失败时打印日志并以非零退出。支持 `--dry-run` 只打印将执行的命令。部署前在远程自动做一次数据库备份（已有数据时）。只操作 `linshui-mj` 项目，不碰远程其他容器。
3. `tools/backup-remote.sh <ssh目标> <本地目录>`：远程容器内在线备份后拉回本机，保留最近 30 份。这是 README 要求的“备份存到本机以外的设备”。
4. **内存压测**：`tools/loadtest/`（可用 Kotlin 测试或独立脚本）在本机用 prod 覆盖配置起容器，模拟 10 个真人客户端按 4＋4＋2 入座（两桌各配齐 4 个模拟客户端、第三桌 2 人等待），两桌连续打满 8 局，记录容器内存峰值（`docker stats`）、GC 情况和每步操作往返延迟中位数与 95 分位。结果写入 `docs/loadtest.md`。若峰值超过 `mem_limit` 的 80%，调整 JVM 参数后重测。
5. `docs/deploy.md` 增加“生产部署到远程服务器”“远程备份”两节。

验收：脚本 `bash -n` 与 shellcheck 通过；`deploy-remote.sh --dry-run user@example` 输出合理；本机用 `localhost` 做目标（如本机 ssh 到自己不可用则用 `--dry-run` 加本机 compose 等效验证）；压测报告完成；`./gradlew :server:test` 通过。

## T9b 安卓正式包与网络诊断（`android/`、`tools/build-release.sh`）

1. **正式签名**：release 构建从仓库根目录 `keystore.properties`（已在 `.gitignore`，需补充）读取签名配置；文件不存在时 release 构建给出明确错误。`tools/build-release.sh [服务器地址]` 首次运行时用 keytool 在仓库外的 `~/.config/linshui-mj/release.jks` 生成密钥并写 `keystore.properties`（提示用户妥善备份），之后构建签名 release APK。release 开启 R8 压缩，补齐 kotlinx.serialization、Ktor、OkHttp 所需的 keep 规则，并确认 release 包能正常解析协议（加一个针对 release 混淆配置的检查或说明验证方法）。
2. **版本号**：`versionCode` 取 git 提交数（或可通过 `-Pmj.versionCode` 覆盖），`versionName` 取 `0.x.y` 加短哈希。设置页显示版本与服务器地址。
3. **网络诊断面板**（M5 实测用）：设置页新增“网络诊断”，展示本次启动以来的 Ping 往返延迟中位数、95 分位、样本数、断线次数、每次重连耗时，以及当前网络类型（Wi-Fi/移动）。提供“复制报告”按钮，生成一段纯文本（含时间、版本、服务器地址、网络类型和上述指标）便于亲友发回。统计逻辑写成纯函数并有单元测试。
4. 截图：新增设置页与网络诊断面板截图。

验收：`./gradlew :android:testDebugUnitTest :android:assembleDebug` 通过；`tools/build-release.sh` 能产出签名 release APK（本机生成测试密钥即可，密钥不入库），`apksigner verify` 通过；报告中给出 release 包体积。

## 约定

两个 agent 并行，**不要执行 `./gradlew --stop`**（会杀掉对方的构建守护进程）。其余按 [协作约定](README.md)。
