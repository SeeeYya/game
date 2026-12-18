#!/bin/sh
# 容器入口，安装为 /usr/local/bin/mj。
#   mj                    启动服务（堆大小取 JAVA_OPTS）
#   mj invite 5           执行子命令（堆大小取 MJ_CLI_JAVA_OPTS）
#   mj backup /data/x.db
#   mj close-room 123456
# JAVA_OPTS 需要按空格拆成多个参数，因此这里故意不加引号。
set -e

JAR=/app/game-server.jar

if [ "$#" -eq 0 ]; then
    # shellcheck disable=SC2086
    exec java ${JAVA_OPTS:-} -jar "$JAR"
fi

# shellcheck disable=SC2086
exec java ${MJ_CLI_JAVA_OPTS:-} -jar "$JAR" "$@"
