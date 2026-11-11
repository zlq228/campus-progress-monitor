#!/usr/bin/env bash
set -euo pipefail
task_project_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
cd "$task_project_root"
if [ ! -f backend/target/campus-progress-monitor.jar ]; then
  echo "请先执行 bash scripts/build.sh 构建项目。" >&2
  exit 1
fi
# A running JVM must not load classes from a JAR later overwritten by Maven.
task_runtime_dir="$task_project_root/data/runtime"
mkdir -p "$task_runtime_dir"
chmod 700 "$task_project_root/data" "$task_runtime_dir"
task_digest="$(shasum -a 256 backend/target/campus-progress-monitor.jar | cut -d ' ' -f 1)"
task_runtime_jar="$task_runtime_dir/monitor-$task_digest.jar"
if [ ! -f "$task_runtime_jar" ]; then
  cp backend/target/campus-progress-monitor.jar "$task_runtime_jar"
fi
exec java -jar "$task_runtime_jar" "$@"
