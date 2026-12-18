# shellcheck shell=bash
# 开发环境：source tools/env.sh
export JAVA_HOME="$HOME/.local/share/toolchain/jdk17"
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
