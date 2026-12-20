# Planner — habit tracker and daily planner (Android + Windows)

Local-first app for daily checklists, time blocks and habits, with a timer on every item,
copy across days and weeks, a master to-do list with projects and nested subtasks, and stats.
Built with Kotlin Multiplatform + Compose Multiplatform + SQLDelight. No server and no running cost.

Spec: `docs/white-paper.md` · Rules verified at CP1: `docs/spec/behaviour-rules.md` ·
Decisions: `coordination/DECISIONS.md` · Board: `coordination/BOARD.md`.

## Status (2026-12-17)

| Version | State | What it has |
|---|---|---|
| 0.1.0 | Passed CP1 on Kyle's phone | Today (time blocks, cascade, checklist, timer, snooze, move to date, Undo move, copy item/day/week), Plan (priority list, projects, nested subtasks, add to day), item detail with breadcrumb, Stats, Settings (day start) |
| 0.1.1 | Next (T-019 to T-021) | 0.1.0 recovered into this repo after the source was lost; new permanent signing key; same database |
| 0.2.0 | Planned (T-016 to T-027) | Calendar view, project import (JSON), project reorder / hide-show / edit / delete, trash with 30-day auto-erase, Show moved / Show deleted, reminders, time-log CSV export, undo/redo |
| Later | Planned | Windows app (T-011), phone↔PC sync via Google Drive (T-003, T-012), Android widget (T-014) |

## Build (after T-019 recreates the Gradle project)

Prerequisites on Windows: Git for Windows, JDK 21, Android Studio (for the Android SDK and `adb`).
Create `local.properties` with `sdk.dir=C:\\Users\\<you>\\AppData\\Local\\Android\\Sdk`.

```
bash scripts/gate.sh                         # build, unit tests, ktlint, detekt
./gradlew :androidApp:assembleDebug          # APK in androidApp/build/outputs/apk/debug/
./gradlew :desktopApp:run                    # desktop app
./gradlew :desktopApp:packageUberJarForCurrentOS   # runnable jar (java -jar, JRE 17+)
```
T-019 confirms these task names and updates this section if they differ.

## Installing updates on the phone

- Every build is signed with `keystore/planner.jks`. Because the key never changes, a new APK
  installs **over** the old one and keeps all tasks, habits, times and calendar data.
- 0.1.1 is the single exception: the 0.1.0 key was lost, so uninstall 0.1.0 once before installing 0.1.1.
- Before a database change, the app copies its database to a backup file and restores it if the
  upgrade fails. Database changes only ever add columns or tables.

## Signing key

- File: `keystore/planner.jks`, alias `planner`; passwords in `keystore/signing.properties`.
- SHA-256 certificate fingerprint: _filled in by T-019_.
- It is committed on purpose so it can't be lost again. **Keep this repository private.** It is a
  personal sideloading key, not a Play Store upload key.

## Repository layout

```
CLAUDE.md                 Orchestrator protocol for Claude Code (read first)
.claude/agents/           researcher, developer, tester subagents
coordination/             BOARD.md (tasks + acceptance), DECISIONS.md (Kyle's decisions)
docs/white-paper.md       product and architecture spec
docs/spec/                behaviour rules, schema v2 and SQL from the APK, CP1 test script
docs/import/              Asana export converted to the import format (open tasks only)
docs/history/             reports from the original build (T-001 to T-010)
recovery/                 how to rebuild the source from the 0.1.0 APK
tools/                    asana_csv_to_planner.py, dex_strings.py
handoffs/                 per-task developer and tester reports
templates/                handoff, test report, research brief and ADR templates
scripts/gate.sh           quality gate
shared/ androidApp/ desktopApp/   app code (recreated by T-019)
```

## Importing projects from Asana

Export the Asana project as CSV, then:
```
python tools/asana_csv_to_planner.py Task_List.csv docs/import/asana-open-tasks.json
```
Sections become projects; only open tasks are included (a completed parent stays if it has open
subtasks). Import the JSON in the app under Settings → Import projects (from 0.2.0). Re-importing
updates matching tasks and never deletes anything.

## Working on it with Claude Code

Open this folder in Claude Code and ask it to continue the board. The Orchestrator in `CLAUDE.md`
picks the next task, runs the Developer and Tester agents, asks you before any decision, and
commits and pushes after every finished task.
