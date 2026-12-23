# T5 镜像、Compose、运维脚本、部署文档

为服务端提供容器化部署和日常运维脚本。服务端由 T3 并行开发，入口与子命令约定如下（以 T3 卡为准）：

- `./gradlew :server:buildFatJar` 产出 `server/build/libs/game-server.jar`。
- 无参数启动服务，监听 `MJ_PORT`（默认 8080），数据库 `MJ_DB`。其他变量：`MJ_ADMIN_TOKEN`、`MJ_BOTS`、`MJ_BOT_DELAY_MS`、`MJ_VOTE_GRACE_MS`。
- 子命令：`invite <n>`、`backup <path>`、`close-room <roomId>`。
- 健康检查：`GET /api/health` 返回 `ok`。

## 要做的事

1. `deploy/Dockerfile`：基于 `eclipse-temurin:17-jre`，复制宿主机构建好的 fat jar，非 root 用户运行，`JAVA_OPTS` 默认 `-Xmx512m`，数据目录 `/data`。先确认本机能拉取该镜像（`docker pull`），拉取失败时改用本机已有的可用基础镜像或说明替代方案。
2. `deploy/compose.yaml`：`game-server` 服务，`mem_limit: 768m`，`restart: unless-stopped`，数据卷挂 `./data:/data`，健康检查，环境变量从 `.env` 读取。不映射宿主机端口。`cloudflared` 服务放在 `tunnel` profile 中，用 `TUNNEL_TOKEN`，与 game-server 同网络。
3. `deploy/compose.dev.yaml`：开发覆盖文件，把端口映射到宿主机 `0.0.0.0:18300`（局域网与 Tailscale 都能连），开启 `MJ_BOTS=true`。
4. `deploy/.env.example`：列出全部变量，带注释。`.env` 已在 `.gitignore` 中。
5. `tools/` 下的脚本（bash，`set -euo pipefail`，开头 source `tools/env.sh`，可在仓库任意位置调用）：
   - `dev-up.sh`：构建 fat jar 和镜像，用 dev 覆盖文件启动，等待健康检查通过，打印局域网与 Tailscale 访问地址（本机局域网 192.168.10.40，Tailscale 100.65.41.58，脚本里自动探测）。
   - `dev-down.sh`、`logs.sh`。
   - `invite.sh <n>`：在运行中的容器里执行 `invite` 子命令。
   - `backup.sh <目标目录>`：容器内 `backup` 到 `/data` 下，再复制到目标目录，文件名带时间戳，保留最近 14 份。
   - `restore.sh <备份文件>`：停服、替换数据库、启动，执行前要求确认。
   - `build-apk.sh [服务器地址]`：用 `-Pmj.serverUrl=` 构建 debug APK，打印 APK 路径。
6. `docs/deploy.md`：中文部署文档。包括本机开发启动、真机安装 APK 与连接（局域网、Tailscale）、生成邀请码、备份与恢复演练步骤、正式部署（Cloudflare Tunnel 配置步骤，对应 README 第 6 节）、升级与回滚、常见问题。

## 验收

- T3 合入前，可用 `server/src/main/kotlin/mj/server/Main.kt` 当前的最小服务验证镜像构建与健康检查（它只有 `/api/health`）。`./tools/dev-up.sh` 能起服务，`curl http://127.0.0.1:18300/api/health` 返回 ok，`dev-down.sh` 能停掉。
- 脚本通过 `bash -n`；若本机有 `shellcheck` 则通过 shellcheck。
- 验证完成后停掉自己启动的容器，不要影响本机已有的其他容器和端口。

完成后提交到 `task/t5-deploy`，按 [协作约定](README.md) 报告。
