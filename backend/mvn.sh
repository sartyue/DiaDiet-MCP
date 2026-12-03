#!/usr/bin/env bash
# Maven 启动包装脚本
# ---------------------------------------------------------------------------
# 本机直接跑 `mvn` 会报 "找不到主类 org.codehaus.plexus.classworlds.launcher.Launcher"
# （Git-Bash 下 MAVEN_HOME 的路径分隔符传给 java 后不被识别）。
# 直接用 java 指定 classworlds 并把路径统一成正斜杠就能启动。
#
# 用法：
#   ./mvn.sh compile
#   ./mvn.sh test
#   ./mvn.sh spring-boot:run
# ---------------------------------------------------------------------------
set -e

DIR="$(cd "$(dirname "$0")" && pwd)"
# Git-Bash 下 pwd 给的是 /c/Users/... ，java 会把它解释成 C://c//Users//...
# cygpath -m 转成 C:/Users/... 这种"混合风格"，Windows 上的 java 才认
DIR_WIN="$(cygpath -m "$DIR" 2>/dev/null || echo "$DIR")"

if command -v mvn >/dev/null 2>&1 && mvn -v >/dev/null 2>&1; then
  exec mvn -s "$DIR_WIN/settings.xml" "$@"
fi

# 路径统一成正斜杠：java 在 Windows 上接受 D:/x/y 形式，但不接受 D:\x\y
MH="${MAVEN_HOME:-D:/develop/apache-maven-3.8.8}"
MH="${MH//\\//}"
CP="$MH/boot/plexus-classworlds-2.6.0.jar"

if [ ! -f "$CP" ]; then
  echo "找不到 $CP" >&2
  echo "请设置 MAVEN_HOME 指向 Maven 安装目录（例如 export MAVEN_HOME=D:/develop/apache-maven-3.8.8）" >&2
  exit 1
fi

exec java \
  -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 \
  -classpath "$CP" \
  -Dclassworlds.conf="$MH/bin/m2.conf" \
  -Dmaven.home="$MH" \
  -Dmaven.multiModuleProjectDirectory="$DIR" \
  org.codehaus.plexus.classworlds.launcher.Launcher \
  -s "$DIR_WIN/settings.xml" -f "$DIR_WIN/pom.xml" "$@"
