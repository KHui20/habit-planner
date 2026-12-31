# Planner — habit tracker and daily planner (Android + Windows)

Local-first app for daily checklists, time blocks and habits, with a timer on every item,
copy across days and weeks, a master to-do list with projects and nested subtasks, and stats.
Built with Kotlin Multiplatform + Compose Multiplatform + SQLDelight. No server and no running cost.

Spec: `docs/white-paper.md` · Rules verified at CP1: `docs/spec/behaviour-rules.md` ·
Decisions: `coordination/DECISIONS.md` · Board: `coordination/BOARD.md`.

## Status (2026-12-31)

| Version | State | What it has |
|---|---|---|
| 0.1.0 | Passed CP1 on Kyle's phone | Today (time blocks, cascade, checklist, timer, snooze, move to date, Undo move, copy item/day/week), Plan (priority list, projects, nested subtasks, add to day), item detail with breadcrumb, Stats, Settings (day start) |
| 0.1.1 | Passed on Kyle's phone (CP1-R) | 0.1.0 recovered into this repo after the source was lost; new permanent signing key; same database |
| 0.2.0 | Replaced by 0.2.1 (T-027) | Calendar view, project import (JSON), project reorder / hide-show / edit / delete, trash with 30-day auto-erase, Show moved / Show deleted, reminders, time-log CSV export, undo/redo |
| 0.2.1 | Passed on Kyle's phone (T-034); on `main` | Missed task opens its day, calendar Day view as a time grid with tick boxes, hidden-list arrows point right, undo/redo keeps the deletion date |
| 0.3.0 | Built and tested on the computer; waiting for Kyle's phone test (T-038) | Delete on a repeating item: this one / this and following / all; changes to a repeating item ask which days they apply to; database schema v4 |
| Later | Planned | Windows app (T-011), phone↔PC sync through the hidden Google Drive app folder with Google sign-in (T-003, T-012), Android widget (T-014) |

## Build

Prerequisites: JDK 21 and the Android SDK (platform `android-37.0`, build-tools 36.0.0).
Create `local.properties` (git-ignored) with the SDK path, e.g. `sdk.dir=/opt/android-sdk` in the cloud
workspace or `sdk.dir=C:\\Users\\<you>\\AppData\\Local\\Android\\Sdk` on Windows.
The Gradle wrapper (9.7.0) downloads Gradle and checks its SHA-256.

```
bash scripts/gate.sh                         # build, unit tests, ktlint, detekt
./gradlew :androidApp:assembleDebug          # APK in androidApp/build/outputs/apk/debug/
./gradlew :androidApp:assembleRelease        # signed APK in androidApp/build/outputs/apk/release/
./gradlew :desktopApp:run                    # desktop app
./gradlew :desktopApp:packageUberJarForCurrentOS   # runnable jar (java -jar, JRE 17+) in desktopApp/build/compose/jars/
```
The uber jar bundles the Windows runtime as well, so a jar built on Linux also runs on Windows.
The desktop app keeps its database in `%APPDATA%\Planner\planner.db` (Windows),
`~/Library/Application Support/Planner/` (macOS) or `$XDG_DATA_HOME/planner/` (Linux); set
`PLANNER_DATA_DIR` to use another folder. An older database file is copied to `planner.db.bak-v<old>`
before it is migrated; the same rules as on the phone apply (see "Installing updates on the phone"): the copy is
put back if the migration fails or the app is killed during it.

Libraries approved beyond the Android set (D33): SQLDelight `sqlite-driver` 2.4.1 with
org.xerial `sqlite-jdbc` 3.53.4.0 (desktop database), `kotlinx-coroutines-swing` 1.11.0 (desktop UI
thread) and the Compose Desktop Windows x64 runtime. None of them is in the APK.

### Release builds are minified (D36)

From 0.1.1 the release APK is shrunk and obfuscated with R8 (`androidApp/build.gradle.kts`, rules in
`androidApp/proguard-rules.pro`); the debug APK is not. Both are signed with the same key and install over
each other, so the debug APK is the fallback if the release build misbehaves on a phone.

- For the build that is handed out, run `./gradlew :androidApp:assembleRelease -PsaveReleaseMapping`: it copies
  the R8 mapping, gzipped, to `release-mappings/<versionName>-mapping.txt.gz` (task `copyReleaseMapping`) and refuses to replace a
  different mapping already saved for that version. An ordinary `assembleRelease` leaves `release-mappings/` alone
  (its mapping stays in `androidApp/build/outputs/mapping/release/mapping.txt`, which is what to pass to
  `tools/check_release_dex.py`). Commit the saved file together with the code that produced it (about 40 MB unpacked, under 3 MB gzipped).
- `python3 -I tools/check_release_dex.py <release.apk> <mapping.txt[.gz]>` checks without a device that the manifest
  classes, the SQLDelight schema, the services loaded by name and the Compose entry points are in the dex.

#### Decoding a release crash

A stack trace from the release app shows names like `at a6.<init>(SourceFile:20)`. Paste it into a file and run
R8's retrace with the mapping of **the same version** (`logcat` or the crash dialog gives the trace; the version is
on the Settings screen):

R8's retrace cannot read `.gz`, so unpack outside `release-mappings/` first (on Windows without `zcat`, use 7-Zip):

```
zcat release-mappings/0.2.0-mapping.txt.gz > /tmp/mapping.txt
/opt/android-sdk/cmdline-tools/latest/bin/retrace /tmp/mapping.txt crash.txt
```
(On Windows: `%LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest\bin\retrace.bat`.) The output has the real class,
method, file and line, e.g. `at com.kyle.planner.data.AndroidDriverFactory.<init>(AndroidDriverFactory.kt:21)`.
Line numbers are kept in the APK for this purpose (`-keepattributes SourceFile,LineNumberTable`).

## Installing updates on the phone

- Every build is signed with `keystore/planner.jks`. Because the key never changes, a new APK
  installs **over** the old one and keeps all tasks, habits, times and calendar data.
- 0.1.1 is the single exception: the 0.1.0 key was lost, so uninstall 0.1.0 once before installing 0.1.1.
- Before a database change (a higher schema version), the app copies its database file to
  `planner.db.bak-v<old>` in the app's private `databases` folder, then writes a marker file
  (`planner.db.migrating`). The copy is written under a temporary name and renamed into place, so a failed
  copy (for example a full disk) cannot damage an existing backup; an older backup of the same version is
  kept as `planner.db.bak-v<old>.prev`. If the backup cannot be written, the change does not start and the app
  shows an error screen.
- The change and the new version number are applied in one database transaction. If it fails, the app puts the
  backup back, checks that the restored file is byte-identical to the backup, removes the marker and shows an
  error screen instead of opening. If the app is killed during the change, or putting the backup back fails, the
  marker stays and the next start puts the backup back before anything else opens the database.
- A database that is new or already current gets no backup and no marker and is not touched. If the database file
  is missing but a backup exists, the app says so and does not create an empty database.
- Not covered: a corrupt database file on Android is still deleted by Android's default handling, as in 0.1.0
  (this is not the upgrade path), and a database from a newer app version is not downgraded or repaired.
- Database changes only ever add columns or tables.

## Signing key

- File: `keystore/planner.jks`, alias `planner`; passwords in `keystore/signing.properties`.
- Created 2026-12-20 (T-019): RSA 2048, `CN=Planner`, valid until 2054-05-07 (10,000 days).
- SHA-256 certificate fingerprint:
  `20:29:DB:DE:DC:C7:EF:12:E9:76:7E:09:BE:58:A3:1B:74:86:79:C5:CC:FF:19:49:62:53:11:17:52:AC:AE:74`
- SHA-1 (for Google OAuth Android client, T-003): `DA:2E:ED:54:4C:E9:0B:D2:6C:BB:E1:1E:BA:06:00:A0:BF:A0:1E:46`
- Check an APK with `apksigner verify --print-certs <apk>`; the SHA-256 must match the line above.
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
tools/                    asana_csv_to_planner.py, dex_strings.py, check_release_dex.py
release-mappings/         R8 mapping of each release APK (decode crashes)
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
