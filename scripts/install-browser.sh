#!/usr/bin/env bash
set -euo pipefail
task_project_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
cd "$task_project_root"
if [ -x "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" ]; then
  echo "已安装 Google Chrome，程序将使用它配合专用配置，无需再下载 Chromium。"
  exit 0
fi
mvn -q -pl backend dependency:build-classpath -Dmdep.outputFile=target/runtime-classpath.txt -DincludeScope=runtime
task_classpath="$(cat backend/target/runtime-classpath.txt)"
exec java -cp "$task_classpath" com.microsoft.playwright.CLI install chromium
