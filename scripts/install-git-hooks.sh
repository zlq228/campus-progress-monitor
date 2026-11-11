#!/usr/bin/env bash
set -euo pipefail
task_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
git -C "$task_root" rev-parse --git-dir >/dev/null
chmod +x "$task_root/.githooks/pre-commit" "$task_root/.githooks/pre-push"
git -C "$task_root" config --local core.hooksPath .githooks
echo "已为当前仓库启用提交和推送前隐私检查；未修改全局 Git 配置。"
