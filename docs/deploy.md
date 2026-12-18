# 部署与运维

服务端以 Docker Compose 运行，Compose 项目名固定为 `linshui-mj`。本机同时运行着其他项目的容器，所有脚本只操作这个项目的容器，不会影响别的服务。

| 文件 | 作用 |
| --- | --- |
| `deploy/Dockerfile` | 服务端镜像，基于 `eclipse-temurin:17-jre`，复制宿主机构建好的 fat jar，以非 root 用户 `mj` 运行 |
| `deploy/compose.yaml` | 正式部署：`game-server`（不映射宿主机端口）和 `cloudflared`（`tunnel` profile） |
| `deploy/compose.dev.yaml` | 开发覆盖：映射宿主机 `0.0.0.0:18300`，开启机器人 |
| `deploy/.env.example` | 全部配置变量及说明，复制为 `deploy/.env` 使用 |
| `deploy/data/` | 持久卷，SQLite 数据库 `mj.db` 所在目录（不入库） |
| `tools/*.sh` | 运维脚本，可在任意目录调用 |

脚本一览：

| 脚本 | 用途 |
| --- | --- |
| `tools/dev-up.sh` | 构建 jar 和镜像，以开发模式启动，等待健康检查，打印访问地址 |
| `tools/dev-down.sh` | 停止并删除开发容器和网络，保留数据和镜像 |
| `tools/build-image.sh [标签]` | 只构建 jar 和镜像，打 `<git 短哈希>` 与 `latest` 两个标签 |
| `tools/logs.sh [game-server\|cloudflared] [docker logs 参数]` | 查看日志，默认跟随最近 200 行 |
| `tools/invite.sh <n>` | 生成 n 个一次性邀请码 |
| `tools/backup.sh <目录>` | 在线备份数据库到目录，保留最近 14 份 |
| `tools/restore.sh <备份文件> [--yes]` | 停服、替换数据库、启动 |
| `tools/build-apk.sh [服务器地址]` | 构建 debug APK 并打印路径 |

## 1. 本机开发启动

前提：用户在 `docker` 组中，已按 README“开发环境”装好 JDK 17 和 Android SDK。脚本会自动 `source tools/env.sh`。

```bash
cp deploy/.env.example deploy/.env   # 可选，不建 .env 时全部取默认值
tools/dev-up.sh
```

`dev-up.sh` 依次执行：

1. `./gradlew :server:buildFatJar`，产出 `server/build/libs/game-server.jar`。
2. 构建镜像 `linshui-mj/game-server:<git 短哈希>`，同时打 `latest`。工作区有未提交改动时标签带 `-dirty`。镜像内运行用户的 UID/GID 取当前用户，保证容器能写 `deploy/data`。
3. 由当前用户创建 `deploy/data`，然后 `compose.yaml + compose.dev.yaml` 启动 `game-server`。
4. 等待健康检查通过（最长 120 秒），并从宿主机访问 `http://127.0.0.1:18300/api/health` 再确认一次。
5. 打印本机、局域网、Tailscale 三个访问地址，地址自动探测。

```bash
curl http://127.0.0.1:18300/api/health    # 返回 ok
tools/logs.sh                             # Ctrl-C 退出
tools/dev-down.sh                         # 停止
```

可选环境变量：`MJ_SKIP_JAR=1` 跳过 Gradle，直接用已有 jar；`MJ_SKIP_BUILD=1` 跳过 jar 和镜像构建，直接用 `latest` 镜像。

注意事项：

- 宿主机 8080 已被其他服务占用，开发端口固定映射到 18300。若 18300 也被别的程序占用，`dev-up.sh` 会直接退出，可在 `deploy/.env` 设置 `MJ_DEV_PORT` 换端口。
- 开发和正式部署共用 `deploy/data`。在正式服务器上不要运行 `dev-up.sh`，否则服务会切到开发模式（开放 18300 端口并开启机器人）。
- 18300 绑定在 `0.0.0.0`，局域网和 Tailscale 内的任何设备都能访问。若宿主机开了防火墙（ufw 等），需要放行 18300/tcp。

## 2. 真机安装 APK 与连接

### 构建

```bash
tools/build-apk.sh                               # 默认地址 http://192.168.10.40:18300（构建脚本中的默认值）
tools/build-apk.sh http://100.65.41.58:18300     # Tailscale
tools/build-apk.sh https://mj.example.com        # 正式部署后
```

地址只是登录页的默认值，装好后可以在登录页修改，切换局域网、Tailscale、Tunnel 都不需要重装。APK 输出在 `android/build/outputs/apk/debug/android-debug.apk`。

### 安装

- USB：手机打开开发者选项和 USB 调试，`adb install -r android/build/outputs/apk/debug/android-debug.apk`。`-r` 为覆盖安装，保留登录凭据。
- 无线：把 APK 发到手机（微信、网盘、局域网 HTTP 等），在手机上允许“安装未知来源应用”后安装。

### 连接

| 场景 | 登录页填写 | 条件 |
| --- | --- | --- |
| 同一局域网 | `http://192.168.10.40:18300` | 手机连同一个路由器的 Wi-Fi |
| Tailscale | `http://100.65.41.58:18300` | 手机安装 Tailscale 并登录同一 tailnet，状态为已连接 |
| 正式部署 | `https://mj.example.com` | 见第 5 节 |

先用手机浏览器打开 `<地址>/api/health`，显示 `ok` 再进 App 登录，便于区分网络问题和 App 问题。

## 3. 生成邀请码

```bash
tools/invite.sh 4
```

在运行中的 `game-server` 容器里执行 `invite` 子命令，每行输出一个 8 位一次性邀请码，开发和正式环境都可以用。每次 1～100 个。

子命令和服务进程共享容器的 768m 内存上限，堆大小由 `MJ_CLI_JAVA_OPTS`（默认 `-Xmx96m`）控制。也可以手工执行：`docker exec linshui-mj-game-server-1 mj invite 4`。

## 4. 备份与恢复

### 备份

```bash
tools/backup.sh /mnt/nas/mj-backup
```

1. 在容器内执行 `backup /data/backups/mj-<时间戳>.db`（服务端用 `VACUUM INTO` 做在线备份，不停服）。
2. 复制到目标目录，先写临时文件再改名，并校验 SQLite 文件头。
3. 删除容器内的副本，目标目录只保留最近 14 份 `mj-*.db`（`MJ_BACKUP_KEEP` 可调），其他文件不动。

本机只有一块 NVMe，目标目录应放在本机以外的设备上（NAS、移动硬盘，或者备份后 `rsync` 到另一台机器）。定时备份可以加 crontab，例如每天 4:30：

```cron
30 4 * * * /path/to/repo/tools/backup.sh /mnt/nas/mj-backup >> /path/to/mj-backup.log 2>&1
```

### 恢复

```bash
tools/restore.sh /mnt/nas/mj-backup/mj-20261218-043000.db
```

脚本先显示备份文件、目标容器和数据库路径，输入 `yes` 才继续（自动化场景加 `--yes`）。随后：

1. `docker stop` 停止 `game-server`。
2. 用同一镜像起一次性容器挂载原数据卷，备份文件经标准输入写入。原库改名为 `mj.db.pre-restore-<时间戳>`，删除 `-wal`、`-shm` 残留，新库就位。
3. `docker start` 启动并等待健康检查。

恢复会丢失备份之后的数据，进行中的牌局会断开。若恢复后发现选错了文件，再用 `restore.sh` 恢复 `deploy/data/mj.db.pre-restore-<时间戳>` 即可。确认无误后手动删除这些旧库。

### 恢复演练（M5 交付前必须做一次）

1. 开发环境启动，生成邀请码，用 1 台真机加 3 个机器人打完一局，记下大厅中的积分和战绩。
2. `tools/backup.sh ~/mj-drill`，记下文件名。
3. 再打一局，让数据和备份时不同。
4. `tools/restore.sh ~/mj-drill/mj-<时间戳>.db`，输入 `yes`。
5. 检查：服务健康；手机自动重连回大厅；战绩和积分回到第 1 步的状态；备份后新产生的局不存在；已登录的手机无需重新输入邀请码。
6. 在验收记录中写明演练日期、备份文件大小、停服到恢复完成的耗时。

## 5. 正式部署（Cloudflare Tunnel）

对应 README 第 6 节。拓扑：手机 → Cloudflare 边缘 → Tunnel → `cloudflared` 容器 → `http://game-server:8080` → SQLite 持久卷。`game-server` 不映射任何宿主机端口。

### 5.1 Cloudflare 侧

1. 域名已托管在 Cloudflare。
2. Cloudflare 控制台进入 Zero Trust → Networks → Tunnels，Create a tunnel，类型选 Cloudflared，命名如 `linshui-mj`。
3. 安装方式选 Docker，页面给出的命令里 `--token` 后面那一长串就是 `TUNNEL_TOKEN`。只复制令牌，不要执行页面上的 `docker run`。
4. 在 Published application routes 中添加：Subdomain 填 `mj`、Domain 选托管域名、Service Type 选 `HTTP`、URL 填 `game-server:8080`。
5. WebSocket 默认开启，无需额外设置。

### 5.2 服务器侧

```bash
cd /path/to/repo
cp deploy/.env.example deploy/.env && chmod 600 deploy/.env
# 编辑 deploy/.env：
#   TUNNEL_TOKEN=<上一步的令牌>
#   MJ_ADMIN_TOKEN=<openssl rand -base64 32 的结果>
#   MJ_BOTS=false

tools/build-image.sh                 # 记下输出的标签，例如 1a2b3c4
mkdir -p deploy/data                 # 必须由当前用户创建
cd deploy
docker compose --profile tunnel up -d
docker compose --profile tunnel ps   # game-server 为 healthy，cloudflared 为 running
cd .. && tools/logs.sh cloudflared   # 出现 "Registered tunnel connection" 即连上
```

`cloudflared` 依赖 `game-server` 健康后才启动。两者在同一 Compose 网络 `linshui-mj_mj` 中，`cloudflared` 通过服务名 `game-server` 访问服务端。

验证：手机流量网络下浏览器打开 `https://mj.example.com/api/health`，返回 `ok`。然后 `tools/build-apk.sh https://mj.example.com` 构建 APK，或在已安装的 App 登录页改地址。

### 5.3 网络要求

- 放行出站 TCP/UDP 7844，保证 DNS 可用。UDP 被拦时在 `.env` 设置 `TUNNEL_TRANSPORT_PROTOCOL=http2`，然后 `docker compose --profile tunnel up -d`。
- 本机 FlClash 若开启 TUN 模式，要把 `argotunnel.com`、`cftunnel.com`、`cloudflare.com` 及 Cloudflare 相关域名设为直连，否则 Tunnel 流量会被代理绕行。
- Tunnel 令牌、APK 签名密钥和 `MJ_ADMIN_TOKEN` 分开保管，不要提交到仓库，也不要打进 APK。
- 对外提供服务前，按 README 第 6 节“备案与接入”核实合规要求。

### 5.4 网络实测

按 README 第 6 节第 3、4 条，用不同运营商真机测试并记录往返延迟中位数和 95 分位、断线次数、恢复耗时。若 95 分位超过 500 毫秒，评估切换到大陆反向代理直连（沿用同一域名和 HTTPS/WSS 协议，客户端只需改登录页地址）。

## 6. 升级与回滚

镜像按 git 短哈希打标签，旧镜像保留在本机，回滚不需要重新构建。

### 升级

```bash
cd /path/to/repo
git pull
tools/backup.sh /mnt/nas/mj-backup          # 升级前先备份
tools/build-image.sh                        # 输出新标签，例如 5d6e7f8，同时更新 latest
cd deploy
docker compose --profile tunnel up -d       # .env 中 MJ_TAG=latest 时直接换成新镜像
docker compose ps                           # 等 game-server 变为 healthy
```

建议在 `.env` 中写明确的标签（`MJ_TAG=5d6e7f8`），升级时改标签再 `up -d`，这样能清楚知道当前跑的是哪个版本。

服务端按 README 要求保留已开始牌局的规则版本，升级不会改变同一局的计分。升级会重启容器，在线玩家会断线并自动重连，尽量在没人打牌时升级。

### 回滚

```bash
docker images linshui-mj/game-server        # 查看可用的旧标签
# 编辑 deploy/.env：MJ_TAG=<旧标签>
cd deploy && docker compose --profile tunnel up -d
```

若新版本已经改动了数据库结构而旧版本无法读取，回滚镜像后再用升级前的备份 `tools/restore.sh` 恢复。

清理旧镜像时至少保留最近两个版本：`docker rmi linshui-mj/game-server:<标签>`。

## 7. 常见问题

**`dev-up.sh` 报端口 18300 已被占用。** 用 `ss -ltnp 'sport = :18300'` 查看是谁占用。不要停别人的服务，在 `deploy/.env` 设置 `MJ_DEV_PORT=<其他端口>` 后重试，APK 地址也要相应修改。

**容器启动后日志报数据库无法写入（readonly database、Permission denied）。** `deploy/data` 的属主与镜像内的 `mj` 用户 UID 不一致，多半是目录由 Docker 以 root 自动创建。修复：`tools/dev-down.sh`（或 `docker compose down`），把 `deploy/data` 的属主改回当前用户（需要 root 时请管理员处理，或备份数据库后新建目录），再用 `tools/build-image.sh` 重建镜像（会自动传入当前 UID）后启动。

**健康检查一直不通过。** `tools/logs.sh` 查看启动日志。常见原因：jar 不是最新的（去掉 `MJ_SKIP_JAR`）、数据库目录不可写、内存不足（`docker inspect -f '{{.State.OOMKilled}}' linshui-mj-game-server-1` 为 true 时说明被 OOM 杀掉，检查 `JAVA_OPTS` 是否超过 512m）。

**手机连不上局域网地址。** 先在手机浏览器打开 `http://192.168.10.40:18300/api/health`。打不开时检查手机和服务器是否在同一网段、路由器是否开了 AP 隔离、宿主机防火墙是否放行 18300。浏览器能打开而 App 不行时检查登录页地址是否多了路径或写成了 https。

**Tailscale 地址打不开。** 手机 Tailscale App 是否显示 Connected；`tailscale status` 查看手机是否在线；服务器 `tailscale ip -4` 确认地址未变。

**`invite.sh` 或 `backup.sh` 报容器未运行。** 先 `tools/dev-up.sh` 或 `docker compose up -d`。脚本只认 Compose 项目 `linshui-mj` 的 `game-server` 容器，若用 `-p` 指定过别的项目名，需设置 `MJ_PROJECT=<项目名>`。

**`invite.sh` 报 Address already in use。** 当前镜像还是 T3 合入前的最小服务，不支持子命令。合入 T3 后重新 `tools/dev-up.sh`。

**镜像构建时无法访问 Docker Hub。** 构建只需要本机已有的 `eclipse-temurin:17-jre`，Dockerfile 不使用 `# syntax=` 指令，无需拉取前端镜像。基础镜像丢失时先 `docker pull eclipse-temurin:17-jre`，网络不通可配置 Docker 镜像加速，或在能联网的机器上 `docker save` 后拷过来 `docker load`。

**`cloudflared` 反复重启。** `tools/logs.sh cloudflared` 查看原因：`TUNNEL_TOKEN` 为空或有误；7844 出站被拦（改 `TUNNEL_TRANSPORT_PROTOCOL=http2`）；FlClash TUN 模式未设直连。

**Cloudflare 返回 502/1033。** 1033 表示 Tunnel 未连接，检查 `cloudflared`。502 表示 Tunnel 已连接但到不了源站：确认 Published application 的 URL 是 `game-server:8080`、类型为 HTTP，且 `game-server` 处于 healthy。

**WebSocket 偶发断开。** Cloudflare 边缘更新时会断开长连接，属于预期行为，客户端会自动重连。若频繁断开，记录时间点和 `cloudflared` 日志，作为是否切换直连的依据。
