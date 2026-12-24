#!/usr/bin/env bash
# Quality gate run by Developer, Tester and Orchestrator before any state change.
# Before T-019 recreates the Gradle project, it only checks the coordination files.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() { echo "GATE RED: $*" >&2; exit 1; }

# 1. Coordination files exist and every board task has acceptance criteria.
[[ -f coordination/BOARD.md && -f coordination/DECISIONS.md ]] || fail "coordination files missing"
for id in $(grep -oE '^\| T-[0-9]{3}' coordination/BOARD.md | tr -d '| '); do
  grep -q "^### $id\$" coordination/BOARD.md || fail "$id has no acceptance criteria section"
done

# 2. Build, unit tests, lint (once the KMP project exists).
if [[ -x ./gradlew ]]; then
  # --rerun-tasks: a cached or up-to-date test task can hide a failing test (T-016 round 2).
  ./gradlew check --rerun-tasks --console=plain || fail "./gradlew check failed"
elif [[ -f ./gradlew.bat ]]; then
  cmd.exe /c gradlew.bat check --rerun-tasks || fail "gradlew.bat check failed"
else
  echo "NOTE: Gradle project not recreated yet (T-019); build checks skipped."
fi

echo "GATE GREEN"
