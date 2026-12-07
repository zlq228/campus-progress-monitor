#!/usr/bin/env bash
set -euo pipefail
task_project_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
cd "$task_project_root"
task_browser="${MONITOR_BROWSER:-edge}"
case "$task_browser" in
  edge)
    if [ -x "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge" ]; then
      echo "已安装 Microsoft Edge，程序将使用它配合专用配置。"
      exit 0
    fi
    echo "未找到 Microsoft Edge，请先安装，或设置 MONITOR_BROWSER=chrome / chromium 后重试。" >&2
    exit 1
    ;;
  chrome)
    if [ -x "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" ]; then
      echo "已安装 Google Chrome，程序将使用它配合专用配置。"
      exit 0
    fi
    echo "未找到 Google Chrome，请先安装，或设置 MONITOR_BROWSER=edge / chromium 后重试。" >&2
    exit 1
    ;;
  chromium) ;;
  *) echo "MONITOR_BROWSER 只支持 edge、chrome 或 chromium。" >&2; exit 1 ;;
esac
mvn -q -pl backend dependency:build-classpath -Dmdep.outputFile=target/runtime-classpath.txt -DincludeScope=runtime
task_classpath="$(cat backend/target/runtime-classpath.txt)"
exec java -cp "$task_classpath" com.microsoft.playwright.CLI install chromium
