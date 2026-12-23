# 部署与运维

服务端以 Docker Compose 运行，Compose 项目名固定为 `linshui-mj`。本机同时运行着其他项目的容器，所有脚本只操作这个项目的容器，不会影响别的服务。

| 文件 | 作用 |
| --- | --- |
| `deploy/Dockerfile` | 服务端镜像，基于 `eclipse-temurin:17-jre`，复制宿主机构建好的 fat jar，以非 root 用户 `mj` 运行 |
| `deploy/compose.yaml` | 正式部署：`game-server`（不映射宿主机端口）和 `cloudflared`（`tunnel` profile） |
| `deploy/compose.dev.yaml` | 开发覆盖：映射宿主机 `0.0.0.0:18300`，开启机器人 |
| `deploy/compose.prod.yaml` | 远程生产覆盖，绑定 `127.0.0.1:18300`，限制内存 320 MiB，关闭机器人 |
| `deploy/direct/` | 公网 IP 直连入口：nginx 站点、证书续期的 systemd service 和 timer，见第 10 节 |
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
| `tools/deploy-remote.sh [--dry-run] <ssh目标> [远程目录]` | 本机构建，传输镜像，备份并更新远程服务 |
| `tools/backup-remote.sh <ssh目标> <本地目录>` | 从远程在线备份到本机，保留最近 30 份 |
| `tools/loadtest/run.sh` | 在独立本机项目中用 10 个客户端验证生产配置，见 [压测报告](loadtest.md) |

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

子命令和服务进程共享容器内存上限（基础配置 768m，第 8 节生产覆盖 320m），子命令堆大小由 `MJ_CLI_JAVA_OPTS`（默认 `-Xmx96m`）控制。也可以手工执行：`docker exec linshui-mj-game-server-1 mj invite 4`。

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

按 README 第 6 节第 3、4 条，用不同运营商真机测试并记录往返延迟中位数和 95 分位、断线次数、恢复耗时。若 95 分位超过 500 毫秒，改用第 10 节的公网 IP 直连。App 更换服务器地址时会清除登录凭据，已注册的玩家需用新邀请码重新注册。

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

## 8. 生产部署到远程服务器

适用于已有 Cloudflare Tunnel 且 `cloudflared` 使用宿主机网络的服务器。在 Cloudflare 后台把新增主机名的 HTTP 源站设为 `http://127.0.0.1:18300`。本方案只启动 `linshui-mj` 项目的 `game-server`。第 5 节的 `tunnel` profile 用于单独新建隧道的场景。

本机需有构建环境、Docker、Compose 和 SSH 客户端。远端为 x86_64 Linux，需有 Bash、tar、Docker、Compose v2.20.2+ 和 curl，SSH 用户能执行 Docker 命令并写入部署目录。Java 随镜像提供。下例中 `user@example` 可换成 SSH 配置中的别名。远程目录默认为登录用户主目录下的 `linshui-mj`，也可传入绝对路径。后续部署沿用相同目录。

```bash
tools/deploy-remote.sh --dry-run user@example
tools/deploy-remote.sh user@example
```

1. `--dry-run` 只打印计划。实际部署先同步 `compose.yaml`、`compose.prod.yaml` 和 `.env.example`。若远端缺少 `.env`，脚本会提示并退出。首次在远端部署目录执行以下命令，按需编辑配置，再从本机重跑部署命令。已有 `.env` 会保留。
   ```bash
   cp .env.example .env
   chmod 600 .env
   ```
   仅在需要管理接口时配置 `MJ_ADMIN_TOKEN`，可用 `openssl rand -base64 32` 生成。已有 Tunnel 由宿主机管理，`TUNNEL_TOKEN` 可留空。
2. 本机按远端 `data/` 的非 root UID/GID 构建 fat jar 和镜像。镜像标签为 `prod-<git 短哈希>`，工作区有改动时带 `-dirty`。镜像经 `docker save | gzip` 通过 SSH 送入远端 `docker load`。这次部署显式指定镜像和标签，优先于远端 `.env`。
3. 已有 `data/mj.db` 时，先在 `data/backups/` 留下 `predeploy-日期-时间-进程号.db`。运行中的服务用 `mj backup` 在线备份，服务已停止时使用一次性 Compose 容器。备份失败即终止升级。升级前副本保留在远端，定期检查磁盘占用。
4. 脚本叠加生产覆盖文件，执行 `up -d`，等待容器健康并在远端检查 `http://127.0.0.1:18300/api/health` 返回 `ok`。启动或健康检查失败时输出最近 80 行服务日志并返回非零状态。容器上限 320 MiB，服务堆上限 160 MiB，机器人强制关闭。部署后再从手机检查公网域名的健康接口和 WebSocket 登录。

回滚到远端已有镜像时，在远端部署目录执行下列命令，替换成已验证的旧标签。需要恢复数据库时先按第 4 节准备对应版本的备份。

```bash
docker images linshui-mj/game-server
MJ_IMAGE=linshui-mj/game-server MJ_TAG=prod-旧哈希 docker compose -p linshui-mj \
  -f compose.yaml -f compose.prod.yaml up -d --no-build --pull never --wait game-server
```

## 9. 远程备份

在本机执行，目标目录应放在独立于远程服务器的设备上。本机需有 Bash、GNU coreutils、SSH 客户端和 Python 3（含 sqlite3 模块）。

```bash
tools/backup-remote.sh user@example "$HOME/mj-backups"
```

脚本按 Compose 项目和服务标签定位唯一运行中的容器，在容器内用 `mj backup` 生成 SQLite 一致性副本，经过 SSH 标准输出传回本机。临时文件通过 SQLite 文件头和 `PRAGMA integrity_check` 校验后才发布为 `mj-remote-YYYYmmdd-HHMMSS.db`，标准输出打印完整路径。传输或校验失败时保留已有备份。每次成功后仅轮转该目录里相同命名格式的文件，保留最新 30 份。不同服务器请使用各自的目录。

可在本机配置 SSH 密钥和定时任务，每天 4:30 拉取一次。恢复时将选定的备份复制到运行服务的机器，按第 4 节操作。

```cron
30 4 * * * /path/to/repo/tools/backup-remote.sh user@example /path/to/mj-backups >> /path/to/mj-remote-backup.log 2>&1
```

## 10. 公网 IP 直连（HTTPS，不经 Cloudflare）

拓扑：手机 → `https://8.134.134.53:18443` → 宿主机 nginx → `http://127.0.0.1:18300` → `game-server`。不需要域名，`game-server` 仍只绑定 `127.0.0.1`，可与 Tunnel 并存。App 登录页填 `https://8.134.134.53:18443`，或用 `tools/build-apk.sh https://8.134.134.53:18443` 打成默认地址。

证书由 Let's Encrypt 的 `shortlived` profile 签发，直接签给公网 IP，有效期约 6 天。验证走 HTTP-01，因此安全组除 TCP 18443 外，TCP 80 也须对所有来源开放。

| 服务器上的位置 | 内容 |
| --- | --- |
| `/etc/nginx/sites-available/linshui-mj` | `deploy/direct/linshui-mj.nginx`，在 `sites-enabled` 中有软链接 |
| `/etc/systemd/system/linshui-mj-cert.{service,timer}` | `deploy/direct/` 中的同名文件，每天检查两次，换了新证书才 reload nginx |
| `/opt/lego/lego` | lego v5.10.3 官方程序，下载后须核对 sha256 |
| `/var/lib/lego/` | ACME 账号、证书和私钥，仅 root 可读 |
| `/var/www/acme/` | HTTP-01 验证文件目录 |

80 端口的现有站点（`r15-test`）里加了一条规则，换服务器时要在对应的 80 端口站点中同样添加：

```nginx
location ^~ /.well-known/acme-challenge/ {
    root /var/www/acme;
    default_type text/plain;
}
```

换服务器时把 `deploy/direct/` 中的 IP 全部替换。先放好验证路径和 lego，执行 `systemctl start linshui-mj-cert` 签出证书，再启用 nginx 站点，否则 `nginx -t` 会因证书不存在而失败。这台 nginx 还服务于其他项目，修改后先 `sudo nginx -t`，通过后只用 `reload`。

检查证书和续期：

```bash
systemctl list-timers linshui-mj-cert.timer
sudo journalctl -u linshui-mj-cert -n 30
echo | openssl s_client -connect 8.134.134.53:18443 2>/dev/null | openssl x509 -noout -enddate
```

所有玩家同时无法登录而服务健康时，先看证书是否过期。停用直连时删除 `sites-enabled/linshui-mj` 软链接并 reload nginx，再执行 `sudo systemctl disable --now linshui-mj-cert.timer`。

## 11. 发布 App 更新

App 回到前台时检查 `https://8.134.134.53:18443/app/version.json`（一小时内不重复），在登录页或大厅提示新版本，下载并校验后打开系统安装界面。设置页可手动检查。更新源是打包时写入的默认服务器，与登录页填写的地址无关。调试包签名不同，不会自动提示。

首次使用前在服务器上建目录，并更新 nginx 站点（见第 10 节）：

```bash
sudo install -d -m 755 -o admin -g admin /var/www/linshui-mj /var/www/linshui-mj/app
```

之后每次提交改动后执行一条命令。脚本构建正式包，核对版本号、签名和默认服务器，上传后再下载一遍校验：

```bash
tools/publish-apk.sh admin@8.134.134.53 $'· 第一条说明\n· 第二条说明'
```

新玩家从 `https://8.134.134.53:18443/app/latest.apk` 安装，链接固定不变。改动了通信协议、旧版无法继续使用时加 `--required`，旧版玩家必须更新后才能继续。服务端改动仍用 `tools/deploy-remote.sh` 部署。
