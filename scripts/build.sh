#!/usr/bin/env bash
set -euo pipefail
task_project_root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
npm --prefix "$task_project_root/frontend" ci
npm --prefix "$task_project_root/frontend" run build
mvn -B -f "$task_project_root/pom.xml" clean verify
