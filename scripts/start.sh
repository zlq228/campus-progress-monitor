#!/usr/bin/env bash
set -euo pipefail
task_project_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
exec python3 "$task_project_root/scripts/local-service.py" start
