# T-019 — Dev handoff (round 1, work package 1 of 3)

Branch: `t-019-recover-source` · Gate: green

Scope of this package: Gradle scaffold, permanent signing key, database (`.sq` + migration), and the
`domain`, `domain/time`, `sync`, `data`, `data/repo` layers plus `AppInfo`, with unit tests and the
class map. `planning` and `ui/model` follow in WP2; `ui`, `android` and the desktop app follow in WP3.
The Android and desktop entry points in this package are **placeholders** (they only show
"Planner 0.1.1").

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test / check |
|---|---|---|
| Follows `recovery/README.md`; Gradle 9.7.0 wrapper with gradle.org checksum | `gradle/wrapper/gradle-wrapper.properties:3-4` (`distributionSha256Sum=84fbba45…873ae`, the value gradle.org publishes for `gradle-9.7.0-bin.zip`; the wrapper downloads and verifies it) | `./gradlew --version` → Gradle 9.7.0 |
| Toolchain per D8 | `gradle/libs.versions.toml:2-19` (Kotlin 2.4.21, AGP 9.3.1, Compose MP 1.12.2, Material3 1.12.0-alpha03, SQLDelight 2.4.1, coroutines 1.11.0, datetime 0.8.0, serialization 1.11.0, kotest-property 6.2.6, ktlint-gradle 14.2.0, detekt 1.23.8, SDK 37/36/26); JDK 21 with bytecode 17 in `shared/build.gradle.kts`, `androidApp/build.gradle.kts`, `desktopApp/build.gradle.kts` | gate |
| Modules `shared`, `androidApp`, `desktopApp` | `settings.gradle.kts:19`; `shared` uses `com.android.kotlin.multiplatform.library` + `jvm("desktop")` (`shared/build.gradle.kts`) | gate |
| Package and applicationId `com.kyle.planner` | `androidApp/build.gradle.kts:23`; Kotlin packages `com.kyle.planner.*`; `shared` namespace `com.kyle.planner` (`shared/build.gradle.kts:13`, matches the APK's `com.kyle.planner.R`); app namespace `com.kyle.planner.android` (matches the APK's `com.kyle.planner.android.R`) | `aapt2 dump badging` → `package: name='com.kyle.planner'` |
| Every APK class re-created or listed as compiler-generated | `recovery/class-map.md` — all 284 files: 69 ported, 116 compiler-generated, 66 pending WP2, 33 pending WP3 | API check: every public member of each ported decompiled class exists in the Kotlin (script run during WP1); internal members match the APK's `$habit_planner_shared` set exactly |
| SQLDelight generates exactly `schema-v2-from-apk.sql`; version 2 with 1→2 migration | `shared/src/commonMain/sqldelight/com/kyle/planner/db/*.sq`, `1.sqm` | `db/SchemaFromApkTest` (version 2; normalised create+migrate statements == spec, 20 statements; migration is only the `pushed` column), `db/QueriesFromApkTest` (all 36 spec statements generated; every generated statement is in the spec, plus 2 field-write UPDATEs built at runtime and the nullable `selectForOccurrence` variant), `db/MigrationTest` (v1 rows survive, `pushed = '[]'`, columns equal a fresh v2) |
| New keystore, RSA 2048, ≥ 25 years, wired into debug and release; SHA-256 in README | `keystore/planner.jks` (PKCS12, alias `planner`, RSA 2048, valid 2026-12-20 → 2054-05-07), `keystore/signing.properties`; `androidApp/build.gradle.kts:37-52`; `README.md` "Signing key" | `apksigner verify --print-certs` on debug **and** release APKs → SHA-256 `2029dbde…52acae74`, same as README |
| versionName 0.1.1, versionCode > 0.1.0's | `androidApp/build.gradle.kts:33-34` (versionCode 2; 0.1.0 was 1 per `aapt2` on the old APK); `AppInfo.VERSION = "0.1.1"` | `aapt2` → `versionCode='2' versionName='0.1.1'` |
| Gate green; APK and desktop jar build | — | `bash scripts/gate.sh` → GATE GREEN (ktlint, detekt, Android lint, 42 desktop tests, 27 Android host tests, 0 failures); `:androidApp:assembleDebug`, `:androidApp:assembleRelease`, `:desktopApp:packageUberJarForCurrentOS` all succeed |
| Disagreements listed, not resolved | "Spec disagreements" below | — |
| Committed and pushed | 4 commits on `t-019-recover-source` (not pushed — Orchestrator pushes) | — |

Tests for the requested behaviours:
- Schema equality: `shared/src/desktopTest/kotlin/com/kyle/planner/db/SchemaFromApkTest.kt`
- Migration 1→2: `shared/src/desktopTest/kotlin/com/kyle/planner/db/MigrationTest.kt`
- Writer/DbApplier round trip: `shared/src/desktopTest/kotlin/com/kyle/planner/data/WriterTest.kt` (8 tests: change rows per field, replay to a second device gives identical tables incl. `change_log` and then all DUPLICATE, shuffled replay converges, +2 days ahead quarantined then applied by `retryQuarantined`, invalid remote values REJECTED and invalid local writes refused, delete cascades to live subtasks and stops their timer, remote delete stops this device's timer at the delete clock, one timer at a time)
- HLC ordering: `shared/src/commonTest/kotlin/com/kyle/planner/sync/HlcTest.kt` (property tests: encode/decode round trip, text order == clock order), `HlcClockTest.kt`, `MergeTest.kt`
- LogicalDay with 02:00 day start: `shared/src/commonTest/kotlin/com/kyle/planner/domain/time/LogicalDayTest.kt` (02:00 in Berlin, midnight, day range, DST-gap shift 02:30→03:30 in New York, 23-hour day, `DayClock` zone fallback)
- Also: `UuidV7GeneratorTest`, `OccurrenceIdTest`, `data/JsonCodecTest` (Recurrence/Pushed JSON).

## Files changed
- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat` — scaffold; ktlint + detekt applied to every module and wired into `check`.
- `config/detekt/detekt.yml`, `.editorconfig` — lint config (max line 140 for both tools; Composable naming exemptions for WP3).
- `.gitignore` — adds `.kotlin/`.
- `keystore/planner.jks`, `keystore/signing.properties` — permanent key (D30), committed on purpose.
- `README.md` — Signing key section (fingerprints) and Build section (JDK 21 + Android SDK, `local.properties`, task names).
- `shared/build.gradle.kts` — KMP library, SQLDelight `PlannerDatabase` in `com.kyle.planner.db`, tests get `planner.specDir` = `docs/spec`.
- `shared/src/commonMain/sqldelight/com/kyle/planner/db/` — 10 `.sq` files + `1.sqm`.
- `shared/src/commonMain/kotlin/com/kyle/planner/` — `AppInfo.kt`, `domain/` (13 files), `domain/time/` (8), `sync/` (7), `data/` (32), `data/repo/` (7).
- `shared/src/androidMain/kotlin/com/kyle/planner/data/AndroidDriverFactory.kt` — Android SQLite driver (`planner.db`).
- `shared/src/commonTest/...`, `shared/src/desktopTest/...` — tests listed above (no `Tester*` files).
- `androidApp/` — manifest, launcher icons/theme/strings copied from the APK resources, signing, **placeholder** `MainActivity.kt`.
- `desktopApp/` — Compose desktop app (MSI + uber jar), **placeholder** `Main.kt`.
- `recovery/class-map.md` — class inventory.

## How to run
```
bash scripts/gate.sh
./gradlew :androidApp:assembleDebug            # androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :desktopApp:packageUberJarForCurrentOS  # desktopApp/build/compose/jars/Planner-<os>-0.1.1.jar
./gradlew :desktopApp:run
```
Needs JDK 21 and an Android SDK (`local.properties` with `sdk.dir`, git-ignored).

## Addressed from previous test report
- n/a (first round).

## Known limits / follow-ups
- **Placeholders (WP3):** `androidApp/src/main/kotlin/com/kyle/planner/android/MainActivity.kt` and `desktopApp/src/desktopMain/kotlin/com/kyle/planner/desktop/Main.kt` only show the app name and version. `android/Env` (needs `ui.model.AppEnv`) is not ported yet. A desktop `DriverFactory` (JDBC file database) comes with the desktop app in WP3.
- **Pending:** `planning` (64 files) and `ui/model` (14) in WP2; `ui` (87) and `android` (2 hand-written) in WP3 — see `recovery/class-map.md`. Classes in those packages with `$` in the name are pre-marked compiler-generated; the package that ports them confirms.
- Rules that live in `planning`/`ui` (manual log 1–1440 min, MOVED-line write refusal, timer stop on move, tick = status + `completed_at`, D18 top-level display of orphaned subtasks) are not checked in this package.
- Deviations from the APK, on purpose: `AppInfo.VERSION` is "0.1.1" (APK: "0.1.0"). A database migrated from v1 has `pushed` as the last column of `occurrence` (SQLite `ALTER TABLE` appends); a fresh v2 database has it in the spec position. Same column set, harmless; the APK behaves the same.
- ktlint engine pinned to 1.5.0 in `gradle/libs.versions.toml` (D8 names only the ktlint-gradle plugin version).
- detekt deviations from defaults: `MaxLineLength` 140 (same as ktlint), `ReturnCount` max 3, `MagicNumber`/`TooManyFunctions` off in tests.
- Libraries used that are not named in D8/D10, all artifacts of D8 libraries:
  - bundled in the 0.1.0 APK: SQLDelight `android-driver` and `coroutines-extensions` 2.4.1, `kotlinx-coroutines-android` 1.11.0, `androidx.activity:activity-compose` 1.13.0;
  - not in the APK (desktop only): SQLDelight `sqlite-driver` 2.4.1 (pulls `org.xerial:sqlite-jdbc` 3.53.4.0) — used by desktop tests now and by the desktop app in WP3; Compose desktop runtime for the current OS plus `desktop-jvm-windows-x64` (so the jar built in the cloud also runs on Windows). See OPEN QUESTIONS.
- `kotlinx-coroutines-swing` is **not** included (unused in WP1); WP3 will likely need it for `Dispatchers.Main` on desktop. See OPEN QUESTIONS.
- APK installation on an emulator/device was not tested (no emulator in the cloud environment); `aapt2`/`apksigner` checks only.

## Spec disagreements
Every place where the ported (decompiled) code and `docs/spec/behaviour-rules.md` differ or could be read
two ways. None were resolved; the code does what the APK did.

1. **§9 "Local and remote writes use the same validators."** In the APK, local and remote changes share
   only the *field-level* check (`Entities.problem`: entity id accepted, value fits the column type/format;
   `data/Entities.kt`, used in `Writer.kt` for both paths). The *entity-level* validators run on local
   writes only (`EntityWrites` with `Item::validationError`, `TimeEntry::validationError`,
   `Schedule::validationError`, `SettingsWrites`, and `ItemWrites.requireNoCycle`). A remote change with
   e.g. `priority = 7`, `endedAt` before `startedAt`, a schedule `endDate` before `startDate`, an unknown
   time zone, or a parent that forms a cycle is **applied**, not REJECTED; reads then normalise it
   (priority clamped to 0..3 in `RowMappers.kt`, unknown zone → device zone in `Settings.zone`, cycles
   broken in `ItemTree.breakParentCycles`, durations clamped at 0). Whether that matches the rule's
   intent ("same validators" + "reads normalise merged state") is for Kyle/T-012 to say.
2. **§9 deferred items are present exactly as in 0.1.0** (not disagreements, listed for T-020/T-012):
   R3-1 — `liveDescendantIds` (`data/Writes.kt`) walks stored parent links, including through deleted
   intermediate items, so cascade delete and `ItemRepo.descendantCount` follow the stored tree, not the
   displayed tree. R3-2 — `Writer.afterRemoteWin` stops this device's timer at the tombstone's HLC wall
   time, not capped at local now. D18 — nothing in the data layer re-parents a subtask whose parent was
   deleted concurrently; it keeps `parentId` pointing at the deleted parent (display is WP2/WP3).
3. **§9 clock warning wording.** "A device whose clock ran far ahead shows a clock warning": the code
   (`Writer.clockWarning`) shows it while the stored last HLC is more than 24 h ahead of the physical
   clock, checked every 60 s. So it appears *after* the clock was set back (or after accepting a change
   within the 24 h window that keeps the HLC ahead), not while the clock is simply fast. Probably the
   intended meaning; flagged because the rule's wording reads differently.

## OPEN QUESTIONS
- Spec disagreement 1: should remote changes that break entity-level rules (priority range, end before
  start, unknown zone, parent cycle) be REJECTED like local writes, or is "apply, then normalise on read"
  (what 0.1.0 does) the intended behaviour? Recovery keeps 0.1.0 behaviour until decided.
- Approve the desktop-only artifacts not in D8/D10 and not in the APK: SQLDelight `sqlite-driver` 2.4.1
  (with `org.xerial:sqlite-jdbc`), the Compose desktop Windows x64 runtime, and (for WP3)
  `kotlinx-coroutines-swing` 1.11.0.

---

# T-019 — Dev handoff, work package 2 of 3 (`planning`, `ui/model`)

Branch: `t-019-recover-source` · Gate: see the Gate line in the final report (run `bash scripts/gate.sh`).

Scope: every decompiled class under `planning/` and `ui/model/` is now Kotlin in `shared/src/commonMain`
(`recovery/class-map.md`: ported 135, compiler-generated 116, pending WP3 33; WP2 rows are all `ported`
or `compiler-generated`). Names, signatures and logic follow the decompiled code; lambdas, `$WhenMappings`
and `$$inlined$map$1` flow classes are compiler output and are not ported. The 38 files that were already
in the tree from the earlier WIP checkpoint were compared with the decompiled classes one by one and needed
no change.

## WP2 acceptance criteria → implementation
Rules are from `docs/spec/behaviour-rules.md`. (File:line are in `shared/src/commonMain/kotlin/com/kyle/planner/`.)

| Rule | Where | Unit test |
|---|---|---|
| One placement function for add, copy, snooze, move to date, add to day (§2) | `planning/Timeline.kt:72` (`place`), `planning/Planning.kt` (`createPlaced`) | `TimelineTest.placeAddsATimedLineWithoutOverlap`, `placeWithCascadeOffNeverShiftsAnotherLine`, `placeSkipsItemsMovedAwayFromTheDay` |
| Cascade on: edits repack later lines; per-day toggle over `cascadeDefault` (§2) | `planning/Cascade.kt:8,31`; `planning/Timeline.kt:45,56` | `CascadeTest.*`, `TimelineTest.resizeWithCascadeOn…`, `…Off…`, `cascadeDefaultSettingAppliesWhenThereIsNoDayToggle` |
| Lines pushed past midnight keep order and show "+1 day" (§2) | `planning/TimeMath.kt`, `ui/model/Format.kt` (`nextDay`) | `TimelineTest.linesPushedPastTheEndOfTheDay…`, `FormatAndInputTest.timeRangeShowsEndAndNextDaySuffix` |
| Recurrence: daily, weekdays, every N days, N per week; Monday-Sunday weeks (§1, D5) | `planning/Recurrences.kt:16,24` and top-level week helpers | `RecurrencesTest.*` |
| Move: source becomes MOVED (read-only), target gets an unticked copy; timer stops at the move instant (§3) | `planning/DayEdits.kt:42`; `planning/DayService.kt:77` | `DayEditsTest.moveMarksTheSourceMoved…`, `PlanningServicesTest.startingATimerAndMovingTheLineStopsItAtTheMoveInstant` |
| Moving back is Undo while untouched, else refused (§3/§5) | `planning/DayEdits.kt:42,66` | `DayEditsTest.movingBackToTheOriginalDay…`, `undoMove…` |
| UndoMove settle: untouched pushed lines return to the earliest free start, never later than now; edited or later-added lines stay (§5) | `planning/Timeline.kt:106`; `planning/Cascade.kt:51` | `CascadeTest.settleReturns…`, `DayEditsTest.undoMoveReopens…`, `undoMoveLeavesPushedLinesThatWereEdited…`, `PlanningServicesTest.movingASecondItemOverAnotherPushes…` |
| Copy item / day / week: unticked, habit once per day, same weekday, skips items MOVED away on the target (§6) | `planning/DayEdits.kt:114,129`; `planning/CopyService.kt` | `DayEditsTest.copies…`, `copyWeekLandsOnTheSameWeekday`, `PlanningServicesTest.copyDay…`, `copyWeek…` |
| Stats: completion judges past OPEN lines only, skipped excluded, today not judged; streaks in days, quota habits in weeks (§8) | `planning/Stats.kt:19,40,50` | `StatsTest.*` |
| Manual time log 1 to 1440 min; per-line timer (§7) | `planning/TimeLogService.kt:15`; `planning/DayService.kt:121` | `PlanningServicesTest.manualTimeLogTakes1To1440Minutes` |
| Day starts at the configured logical time (02:00 case) (§4) | `domain/time/LogicalDay.kt`; `planning/DayService.kt:43`; `planning/TimeMath.kt:11` | `PlanningServicesTest.dayStartOf0200…`, `TimelineTest.dayStartAt0200…` |
| Sort keys: between/spread (§1) | `planning/SortKeys.kt:13,23` | `SortKeysTest.*` |
| ui/model: input parsing, labels, drafts, rows, reorder, commands | `ui/model/*.kt`, `Commands.kt:19,41,90` | `FormatAndInputTest`, `DraftsTest`, `PlanningServicesTest` |

## Files changed
- `shared/src/commonMain/kotlin/com/kyle/planner/planning/` — `PlanningStore`, `Planning` (+ `PlanningKt` functions), `BacklogService`, `PlanViews`, `DayService`, `TimelineService`, `CopyService`, `TimeLogService`, `StatsService` added; the 38 WIP files kept. Top-level (`…Kt`) functions live in the file of the class they came from; see the class map notes.
- `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/` — `AppEnv`, `Commands`, `Dates`, `Format`, `Input`, `Messages`, `PlanRow`, `QuickAddDraft`, `Reorder`, `RepeatDraft`, `RepeatKind`.
- `shared/src/commonTest/kotlin/com/kyle/planner/planning/` — `PlanningFixtures`, `CascadeTest`, `TimelineTest`, `RecurrencesTest`, `DayEditsTest`, `StatsTest`, `SortKeysTest`.
- `shared/src/commonTest/kotlin/com/kyle/planner/ui/model/` — `FormatAndInputTest`, `DraftsTest`.
- `shared/src/desktopTest/kotlin/com/kyle/planner/planning/PlanningServicesTest.kt` — service-level tests over the in-memory database (`TestPlanner`).
- `recovery/class-map.md` — WP2 rows `ported`, totals updated.
- `handoffs/T-019-dev.md` — this section.

## How to run
```
bash scripts/gate.sh
./gradlew :shared:desktopTest --offline --tests 'com.kyle.planner.planning.*' --tests 'com.kyle.planner.ui.model.*'
```
No new dependencies. No `Tester*` files were touched; T-020 rebuilds the tester suites.

## jadx corrections (bytecode checked with `dexdump -d`)
jadx output was wrong in these places; the bytecode decided:
- `Commands.quickAdd`: jadx printed the placement condition inverted. Bytecode: the item is placed on the day only when there is **no** repeat rule (`rule == null && draft.placeOnDay`).
- `Commands.copyTo` (task path): jadx showed `copy$default` mask 16351 (more fields reset); bytecode mask is 14334, so only `id` and `sortKey` change and every other field (title, notes, project, parent, priority, defaults, target) is kept.
- `Commands.setRepeat`: jadx garbled the filter; bytecode: current schedules are those with `endDate == null || endDate >= from`; those starting on or after `from` are deleted, earlier ones end the day before `from`.
- jadx "Code duplicated" blocks can invert boolean tests; no other class in this package was affected after checking `Stats.completion` and the other branchy methods.

## Known limits / follow-ups
- `TestPlanner.START_MS` (`shared/src/desktopTest/.../data/TestPlanner.kt`, WP1) has a wrong comment: 1_798_106_400_000 is 2026-12-24T10:00Z, not 2026-12-20. Tests here do not depend on it (dates are fixed, the clock is set where it matters). Not changed because it is outside WP2.
- `DayService.observeTodayDate` rechecks the logical day every 30 s (as in 0.1.0), so a rollover can show up to 30 s late; tests read it once with `first()`.
- Service tests run on the JVM only (`desktopTest`); the pure planning functions are also in `commonTest`, so they run on the Android host tests too.

## Spec disagreements (WP2)
Code and `docs/spec/behaviour-rules.md` were not reconciled; the code is as in 0.1.0.
1. **§6 "copies are unticked with no time copied (A16, A18)".** `Lines.copyTo` (`planning/Lines.kt:25`) builds the copy with `TimeFrame.of(occurrence)`, so copy item, copy day and copy week keep the planned start, length and day offset (and place them with the cascade rule). Status, completion and logged time are not copied. Agent report 012 also says "keeping time frames". The rule text and checkpoint rows A16/A18 can be read as "no logged time" (A16 says "with no time logged") or as "no planned time". Tests assert the code behaviour (`DayEditsTest.copiesAreUnticked…`); if the rule means no planned time, `Lines.copyTo` must drop the frame.
2. **§6 "Copies skip items that are MOVED away on the target day"** holds, but not inside `DayEdits.copies`: it proposes the line and `Timeline.place` (the one placement function) drops it. Same outcome through every service path (`CopyService`, `Commands.copyTo`); only a caller that bypasses `place` would write over a MOVED row. Noted for T-020, not a behaviour difference.
3. WP1 items 1 to 3 above stand (remote entity-level validation, deferred R3-1/R3-2/D18, clock warning wording). Item 1 was answered (D32): keep 0.1.0 behaviour.

## OPEN QUESTIONS (WP2)
- Spec disagreement 1: do copies keep the planned time frame (code, 0.1.0) or drop it (rule text "no time copied")? Recovery keeps 0.1.0 behaviour until decided.
