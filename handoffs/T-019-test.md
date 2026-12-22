# T-019 — Test report (round 1)

Verdict: **PASS** · Gate: green (3 consecutive `check --rerun-tasks` runs plus `bash scripts/gate.sh`) · Criteria passed: 7/7

Branch `t-019-recover-source`, tested at ef89780 (Developer) plus the Tester commits listed at the end.
No production code was edited. No emulator or device exists in the cloud environment, so everything that
needs an installed app is listed under "Manual checks for Kyle".

## Criteria
| # | Criterion (BOARD.md) | How I checked it | Result | Notes |
|---|---|---|---|---|
| 1 | Follows recovery/README; Gradle 9.7.0 wrapper with gradle.org checksum; D8 toolchain; modules; package/applicationId | Fetched `https://services.gradle.org/distributions/gradle-9.7.0-bin.zip.sha256` (follows a 301): `84fbba45…873ae`, identical to `distributionSha256Sum`. Compared every version in `gradle/libs.versions.toml` with D8; read `settings.gradle.kts`, `androidApp/build.gradle.kts`, `desktopApp/build.gradle.kts`; `aapt2 dump badging` | pass | All D8 versions exact. One addition: `ktlint = "1.5.0"` engine pin (D8 only names the ktlint-gradle plugin 14.2.0), see F-5. Modules `shared`, `androidApp`, `desktopApp`; applicationId and package `com.kyle.planner`; JDK 21, bytecode 17 |
| 2 | Every APK class re-created or listed as compiler-generated; no dependency classes copied | Script: 284 jadx files = 284 rows of `class-map.md`, no extra, no missing; every `ported`/`UI rewrite` target file exists. All source packages are `com.kyle.planner.*`. Compiled the new debug APK and compared it with the old one with `dexdump -f`: the set of non-`$` classes under `com.kyle.planner` is identical (1171 vs 1173 classes in total; the only differences are compiler-generated lambda and `$$inlined$map` classes), and for the 156 hand-written non-generated classes outside `db` the method and field signatures are identical except visibility widening and UI private helpers (list in F-6). 25+ ported entries read side by side against jadx (see below) | pass | Findings F-1 (Hlc.toString) and F-6 |
| 3 | SQLDelight generates exactly `schema-v2-from-apk.sql`; 36 queries; version 2 with 1.sqm | `TesterSchemaMigrationTest` parses the spec itself, builds a reference DB from it and compares `sqlite_master` text (whitespace-normalised, 19 statements), `PRAGMA table_info` of all 11 tables and the 8 indexes with `PlannerDatabase.Schema.create`: identical. The migration is exactly the one `ALTER TABLE … pushed` statement. Separate Python diff of the 36 spec queries against the generated `*Queries.kt`: all 36 present, the only extras are 2 UPDATEs and one runtime-built variant that I confirmed are string constants in the 0.1.0 dex. A populated v1 database (built by me from the spec minus `pushed`, every one of the 11 tables seeded with rows) migrates through `JvmDriverFactory`, every v1 column of every row is equal afterwards, `pushed` is `'[]'` on all pre-existing rows, `user_version` 2, and `planner.db.bak-v1` exists and is byte-identical to the original | pass | `Schema.version` = 2 |
| 4 | Keystore RSA 2048, ≥ 25 y, wired into debug and release, fingerprint in README | `keytool -list -v`: alias `planner`, 2048-bit RSA, 2026-12-20 → 2054-05-07 (27.4 y). `apksigner verify --print-certs` on debug and release APKs that I rebuilt with `--rerun-tasks`: SHA-256 `2029dbde…52acae74` on both = README = keytool. Both use `signingConfigs.planner`. (Old APK: `CN=Planner Debug`, `1300725f…`, so T-021's uninstall is required, as planned.) | pass | v2 signature only (no v1), fine for minSdk 26 |
| 5 | versionName 0.1.1, versionCode > 0.1.0's; gate green; APK and jar build | `aapt2`: versionCode 2 / 0.1.1 (old: 1 / 0.1.0). `check --rerun-tasks` 3 times and `gate.sh`: green (desktop 186 tests, 1 ignored, Android host 99 tests, 0 failures, detekt, ktlint, lint). Rebuilt debug APK, release APK and uber jar with `--rerun-tasks`. Jar contains Windows skiko and sqlite natives and starts under Xvfb and creates `planner.db` | pass | Old vs new APK below |
| 6 | Code vs spec disagreements listed, not silently resolved | Compared the Developer's 6-item list with my own probes of the same rules; items 1, 2, 4 and 5 reproduce exactly as described (see "Known items confirmed"); item 3 (clock warning wording) I read in code only; item 6 is a UI note, not a rule disagreement. I found no further code-vs-spec disagreement; my extra findings are code-vs-APK or code-vs-README (F-1 to F-4) | pass | |
| 7 | Committed and pushed | `git log origin/t-019-recover-source` contains every commit; working tree clean | pass | |

### Old APK vs new APK (aapt2 / manifest dump)
Same: package `com.kyle.planner`, minSdk 26, targetSdk 36, compileSdk 37, the single permission
`com.kyle.planner.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, the one exported launcher activity
`com.kyle.planner.android.MainActivity`, `allowBackup=true`, `supportsRtl=true`, `extractNativeLibs=false`,
the startup provider and profile-installer receiver, label "Planner", native ABIs, 340 resources.
The full manifest dump of old and new debug APK differs only in versionCode (1 → 2) and versionName
(0.1.0 → 0.1.1). The release APK differs from the debug APK only by `debuggable` and is not minified. Different:
signing certificate (new `CN=Planner`), the launcher icon path (`mipmap-anydpi-v26` instead of `-v21`, release
`res/BW.xml` from resource-path shortening), sizes (old 13.4 MB, new debug 13.4 MB, release 9.5 MB).

### Source spot-check (18 ported entries read side by side with jadx, all 152 checked by script; 6 methods checked with bytecode)
`Commands.quickAdd`, `copyTo`, `setRepeat` (compared with `dexdump -d`, see next paragraph); `Cascade`, `Stats`,
`Recurrences` (+ week helpers), `SortKeys`, `LogicalDay`, `Hlc`, `Merge`, `DayEdits.move/status`, `Timeline.place` and `moveTimedAlone`
(jadx only), `Backlog.groups`, `TimeLogService`, `RepeatDraft`, `ItemDetailSections.setDone`, `Item` (copy masks). Besides these,
a script compared, for all 152 ported files, the public method names (790 names, only compiler artefacts such as
`invokeSuspend` and `getEntries` missing) and the string and number literals of jadx against the Kotlin target
(only Hlc.toString, expected 0.1.0→0.1.1 and formatting differences came out). Logic is equal in all of them.

**jadx corrections confirmed against bytecode.**
- `quickAdd`: bytecode `if-nez rule → skip; if placeOnDay == 0 → skip; addToDay$default(mask 16)` = place on day only when there is no repeat rule and `placeOnDay`. Kotlin matches.
- `copyTo` task path: `copy$default` mask 0x37FE = bits 0 (id) and 11 (sortKey) not defaulted; every other field (including `archived`, `deleted`) copied. Kotlin `copy(id = …, sortKey = …)` matches.
- `setRepeat`: filter `endDate == null || endDate.compareTo(from) >= 0`; `startDate.compareTo(from) >= 0` → delete else update `endDate = from − 1 day` (copy$default mask 47); new `Schedule(id, itemId, rule, from)`. Kotlin matches.
- Extra: `Stats.completion` ("Code duplicated" warning): bytecode excludes quota lines (`quotaTarget != null` → not counted) and counts `isTopLevel`; `ItemDetailSections.setDone` filter is `status == DONE && (kind == TASK || date == date)`. Both match the Kotlin.

## Rules and CP1 steps probed (all pass unless listed in Failures/Findings)
`shared/src/desktopTest/kotlin/com/kyle/planner/planning/TesterBehaviourTest.kt` (41 tests, 1 `@Ignore` for F-1):

| Rule | Test |
|---|---|
| §1 02:00 day start, Berlin boundary | `s1_logicalDayAt0200…` |
| §1 DST gap: 02:30 → 03:30 (PD-12); 23-hour day | `s1_dayStartInsideSpringForwardGap…` |
| §1 DST overlap: 25-hour day, ambiguous start self-consistent | `s1_fallBackOverlapDay…` |
| §1 week Monday–Sunday | `s1_weeksRunMondayToSunday`, `s6_copyWeekLandsOnSameWeekdays_A19` |
| §1/B9 day-start setting moves "today" | `s1_dayStartSettingMovesToday_B9` |
| §2 occurrence id, habit once per day (also after double copy) | `s2_occurrenceIdIs…` |
| §2 tick = status + completed_at, untick clears both (A8) | `s2_tickWritesStatusAndCompletedAt…` |
| §2 Missed + "Move to today", nothing rolls over (A28) | `s2_unfinishedTaskStaysOnItsDayAsMissed…` |
| §2/D12 subtasks manual, parent k/n, never auto-completes (A10) | `s2_subTasksAreTickedManually…` |
| §2 recurrence: weekdays Mo/We/Fr (A6), every N days | `s2_recurrenceRules_A6…` |
| §3 one timer at a time (A12) | `s3_oneTimerAtATime_A12` |
| §3 pause/resume 1+1 = 2 min (A13) | `s3_pauseThenResume…` |
| §3 timer survives restart (A14/A27) | `s3_runningTimerSurvivesRestart…` (new Planner over the same database) |
| §3 manual log 1–1440, 0 rejected with "Enter 1 to 1440 minutes", target reached ≠ tick (A15) | `s3_manualLogTakes1To1440…` |
| §3 move stops the timer at the move instant | `s3_movingALineWithARunningTimer…` |
| §3 timer across midnight attributed to the occurrence day (PD-4) | `s3_timerRunningAcrossMidnight…` |
| §3 delete stops timers of the subtree | `deletingAParentDeletesItsSubtasksAndStopsTheirTimer` |
| §4 B1 order and times; cascade default on | `s4_B1_scheduleLists…` |
| §4 B2 resize + cascade repack, B3 drag reorder, B4 cascade off | `s4_B2_resize…` (exact times from the script) |
| §4 timed line without duration = 1 min, never overlaps | `s4_timedLineWithNoDuration…` |
| §4 cascade off: add never shifts another line | `s4_cascadeOffAdd…` |
| §4 "+1 day", no wrap, also on copy | `s4_linesPushedPastMidnight…` |
| §5 snooze: MOVED + `moved_to`, read-only; status, timer, add-to-day, resize, log time all refused; only Undo works | `s5_snoozeMakesMovedLineReadOnly…` |
| §5 B8 Undo restores Lunch at its old time, no overlap | `s5_B8_undoMove…` |
| §5 Undo settles pushed lines | `s5_undoSettlesPushedLines…` |
| §5 Undo refused after tick on the new day; moving back = Undo while untouched | `s5_undoMoveIsRefused…` |
| §6 copy day: unticked, no logged time, Stretch once; copy edit leaves the original (A16–A18) | `s6_copyDayIsUnticked…` |
| §6 copies skip items MOVED away on the target | `s6_copiesSkipItemsMovedAway…` |
| §8 completion ignores today, skipped excluded, percent half-up (A22/A23) | `s8_completionIgnoresToday…` |
| §8 streak: skipped day does not break it, open past day does; quota habits in weeks | `s8_streak…`, `s8_quotaHabits…` |
| §9 HLC never backwards after the clock is set back | `s9_hlcNeverMovesBackwards…` |
| §9 > 24 h ahead quarantined, accepted once the clock catches up | `s9_remoteChangesMoreThan24h…` |
| Tombstones / empty day / A9 drag order persists across restart | `deletedItemDisappears…`, `committedPersistedSortKey…` |

Schema and data safety (`TesterSchemaMigrationTest`, 6 tests): see criterion 3, plus
`v2DatabaseOpensWithoutChangingAnyRowOrMakingABackup` (populated v2 fixture incl. non-empty `pushed` JSON opened through the
driver factory: every row of every table equal, no `.bak`, file bytes unchanged) and `newDatabaseGetsSchemaV2AndNoBackup`.

### Known items confirmed (not failures)
- Copy keeps the planned time frame, rule text says "no time copied": `known_copyKeepsThePlannedTimeFrame…` (09:00–09:30 kept).
- MOVED-skip happens in `Timeline.place`, same outcome through `copyDay` and `copyOccurrence`: `s6_copiesSkipItemsMovedAway…`.
- Remote changes are not entity-validated (priority 7, parent cycle, unknown zone are applied, normalised on read; D32): `known_remoteEntityRulesAreNotValidated…`.
- R3-1 (`descendantCount` follows the stored tree through a deleted intermediate) and D18 (subtask keeps `parentId` of a deleted parent): `known_R31_…`.
- R3-2 (remote tombstone stops the timer at its own HLC time, here 10 minutes after local now): `known_R32_…`.
- Clock warning wording: not separately probed; code read only (`Writer.clockWarning` 24 h rule).

## Edge cases run
- [x] Midnight and DST boundary (02:00 start, spring gap, fall overlap, 23 h and 25 h days)
- [x] Week-start (Monday) via `isoWeekStart` and copy week
- [x] Empty day / empty week (`isEmpty`; percent null when nothing is judged)
- [x] Duplicate then edit original (copy then edit copy, original title/ticks unchanged)
- [x] Timer running across midnight (attributed to the occurrence day)
- [x] Tombstoned item does not reappear (day plan, deleted parent/subtree)
- [ ] Sync properties (commutative/associative/idempotent/convergent): not in T-019's scope, T-020. The Developer's `WriterTest` shuffled-replay test (fixed `Random(19)`) and the other property tests ran green in all 3 reruns; nothing flaky, no seed to report

## UI (criterion list item 8)
- Screenshots reviewed: Today, Plan, Stats, Settings (seeded) and the desktop jar's first launch. Layout matches the script
  (Cascade times switch, Schedule/Checklist sections, drag handle, ▶/■, →, ⋮, FAB, Plan with New project, + Task, Today, High badge, k/n badge, Habits; Stats Today card "1 of 4 done", week %, minutes, streaks, Monday-first calendar; Settings with Day starts at, cascade default, time zone, Version "Planner 0.1.1"). Not checked pixel for pixel; no emulator.
- Every bold label in the CP1 script was searched in the new sources: Add, Save, Habit, Daily, Days of week, Mo/We/Fr, Timer target, Time (optional), Duration (minutes), Cascade times, Missed, Move to today, Undo move, Skip, Log time…, Edit time…, Copy to…, Copy day to…, Copy week to…, Move to date…, Add to date…, Add subtask…, + Subtask, New project, New task, Show subtasks, Day starts at, Checklist, Schedule, Add your first habit, Enter 1 to 1440 minutes: all present. The glyph controls (‹ › → ≡ ⋮ ▶ ■ ←) are vector icons in both APKs (no string in either dex). Data values in the script (Test A, Gym…) are user input.
- Stronger check: every user-visible string literal in the 0.1.0 `ui` package (jadx) was looked up in the new `ui` sources: all present except three (F-3, F-4 and the expected version string).
- Test tags: all `UiTags` constants and `RowTags` helpers used by 0.1.0 exist; one tag pattern is missing (F-3).

## Failures
None that fail a criterion.

## Findings (non-blocking, for the Orchestrator and the next task)
- **F-1 (low, cosmetic).** `Hlc.toString()`: 0.1.0 returned `encode()` (jadx: `toString() { return encode(); }`); the recovered `data class Hlc` has the default `Hlc(wallMs=…, counter=…, deviceId=…)`. No production use found (grep of sources and of jadx string concatenations), so only logs/messages differ. Test `TesterBehaviourTest.hlcToStringIsTheEncodedForm` is `@Ignore`d with this reason; remove the ignore when fixed.
- **F-2 (medium, D24 gap; does not affect 0.1.1 because the schema stays v2).** Only the desktop driver (`JvmDriverFactory`) makes the pre-migration backup (`planner.db.bak-v<old>`). The Android path (`AndroidDriverFactory` → `AndroidSqliteDriver(Schema, context, "planner.db")`) is identical to 0.1.0 and makes no backup. Neither platform restores the backup if the migration fails (`.claude/agents/developer.md` says the app should). README "Installing updates on the phone" states the app "copies its database to a backup file and restores it if the upgrade fails": that is not true yet on Android, and not for failures on desktop. Must be implemented before the first schema change (T-016/T-022 area) or the README and rule softened. Same-schema upgrade (v2 file opened by the current driver) changes no row, shown on the JVM driver; the Android driver cannot be run here (manual check below).
- **F-3 (low).** The Missed row's "Move to today" button lost its test tag: 0.1.0 had `option_missed_<itemId>` (`TodayScreenKt`); `MissedRow` in `TodayScreen.kt` has no `testTag`. T-020's UI automation would need it.
- **F-4 (cosmetic).** Stats empty state text is "—  Repeating items show their streaks here." (two spaces) in 0.1.0 and "— Repeating items…" (one space) in the rewrite.
- **F-5 (note).** `ktlint = "1.5.0"` engine pin is not in D8 (D8 names ktlint-gradle 14.2.0 only). Disclosed by the Developer; harmless, but a deviation from "exact D8 versions" if read strictly.
- **F-6 (note).** API drift versus 0.1.0 bytecode, none behavioural: private members made public/internal (`Writer.now/retry/transact`, `CopyService.create`, `TimelineService.edit`, `Timeline.changed/occupancy`, `untouched`, `frame`, `plan`, `copiedMessage`, `Commands.nextSortKey`, `FormatKt` helpers, `DbApplierKt.bindAny`); `StatsService` has an extra private `streaks(PlanningData)` and `summary(PlanningData, …)` is public; icon property names differ in case (`PlannerIcons.Add` vs `add`); `StatsScreen.CalendarCell` takes `Integer` instead of `Completion`.
- Not independently verified: `Timeline.moveTimedAlone` (drag with cascade off) beyond the B4 flow, `Backlog.groups` ordering, the long-press drag gesture itself (needs a device).

## Manual checks for Kyle (no emulator in the cloud)
1. Uninstall 0.1.0, install `androidApp-debug.apk` or `-release.apk` (same key, `2029dbde…52acae74`), run CP1 Script A (A1–A28) and Part B (B1–B9). In particular what no automated test covers: drag-reorder by the ≡ handle (A9, B3), dialogs, back gesture, rotation, dark mode, large font, airplane mode, restart persistence on a real phone.
2. After a few days of use: install a rebuilt APK (same versionCode+1) over it and confirm that nothing is lost (Android driver path, same schema).
3. Desktop: run the uber jar on Windows (`java -jar Planner-linux-x64-0.1.1.jar` from this build bundles the Windows runtime); check the first launch and that `%APPDATA%\Planner\planner.db` appears.

## Tester commits
`TesterSchemaMigrationTest.kt` and `TesterBehaviourTest.kt` under `shared/src/desktopTest`, this report. Both test files carry a file-level
`@Suppress` for detekt style rules (long lines, large class, function-name underscores such as `s2_…` used as rule/step references).

## OPEN QUESTIONS (spec ambiguity)
- Copy "no time copied" (A16/A18): keep planned time (0.1.0) or drop it? (Developer's question, still open; confirmed by `known_copyKeepsThePlannedTimeFrame…`.)
- Should the Android app make the D24 backup itself (and restore on failure) before the first schema change, and on both platforms? Until then the README sentence is inaccurate.
- Is T-020 allowed a UI-test library? F-3 matters only if yes.
