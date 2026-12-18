# 邻水麻将生产配置内存压测

2026-12-18 在本机测试了两次，服务端代码基于 `0b22ff0`。两轮共完成 32 局、2,779 次牌局操作。两桌各自的四份最终视图均通过逐局零和与累计分校验，第三桌两人保持在线等待。两次均无操作拒绝、掉线、容器重启或 OOM。

| 每轮均为 4＋4＋2 | 第一次 | 第二次 |
| --- | ---: | ---: |
| 两桌各打满 8 局用时 | 2.61 s | 2.58 s |
| Play → ActionResult 样本数 | 1,403 | 1,376 |
| 往返延迟中位数 | 2.914 ms | 2.986 ms |
| 往返延迟 P95 | 6.389 ms | 6.714 ms |
| docker stats 峰值 | 118.30 MiB | 124.40 MiB |
| docker stats 采样数 | 18 | 18 |
| cgroup v2 memory.peak | 128.82 MiB | 134.19 MiB |
| GC 暂停次数（含 Full GC） | 80 | 80 |
| Full GC 次数 | 2 | 2 |
| GC 暂停总计 | 196.558 ms | 180.380 ms |
| 最长单次暂停 | 12.097 ms | 12.980 ms |

`docker stats` 最高占容器限额的 38.88%。为覆盖采样间隙，另记录包含文件缓存的 cgroup 高水位，最高约 41.93%。两者都低于 80%（256 MiB）的调整阈值，保留生产 JVM 参数。

```text
-Xmx160m -XX:+UseSerialGC -XX:MaxMetaspaceSize=96m -Xss512k -XX:+ExitOnOutOfMemoryError
```

GC 日志从 JVM 启动开始统计。第二轮两次 Full GC 分别发生在启动后 0.398 秒和 4.422 秒，原因为 Allocation Failure 和 Metadata GC Threshold，暂停 7.923 和 12.980 毫秒。

## 复现方法

本机使用 Linux x86_64、Docker 29.7.2、Compose 5.5.0、Temurin 17 JRE、Node.js 26.14.0。运行脚本需 Compose 2.24.4+（支持 `!override`）、Node.js 22.4+（内置 WebSocket）、OpenSSL、cgroup v2、已缓存的 Gradle 依赖及本地 `eclipse-temurin:17-jre` 镜像。

```bash
tools/loadtest/run.sh
```

- 脚本离线构建 fat jar，叠加 `compose.yaml` 和 `compose.prod.yaml`。每次使用独立项目名、镜像标签及 `server/build/loadtest.*/data`，将端口替换为 `127.0.0.1:18310`，CPU 配额设为 2 核，内存上限 320 MiB。测试时通过 `JAVA_TOOL_OPTIONS` 增加 GC 文件日志，退出后清理本轮容器、网络、镜像标签和临时目录。
- 客户端通过临时管理员令牌生成 10 个邀请码，分别兑换身份、建立 WebSocket 连接。两桌各四人在同一时间开始八局，第三桌两人留在等待状态。服务端机器人关闭，每个客户端仅依据自己的合法操作列表行动，主动选缺、胡、杠、碰、过和出牌，无人为思考间隔。
- 使用单调时钟从发送 `Play` 前计时，至收到对应 `actionId` 的成功 `ActionResult` 为止。每轮合并两桌所有操作，偶数样本取中间两项均值，P95 取排序后第 `ceil(0.95 × 样本数)` 项。登录、准备、房间广播和等待其他人的时间不计入。牌墙随机，两轮样本数可能不同。
- 测量范围为本机回环网络上的短时并发对局。公网 Tunnel、手机网络延迟、长期运行及与其他服务争用资源需在目标环境另测。
