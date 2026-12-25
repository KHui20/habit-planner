# T-022 — Test report (round 1)

Verdict: PASS · Gate: green twice at `e0ec8c0` (`bash scripts/gate.sh`, all tasks rerun; desktop 585 tests with 4 skipped, Android host 168, 0 failures) · Criteria passed: 5/5

Branch `t-022-trash`, production code as handed over (no production file or script changed by the Tester).

Tests: `P` = `shared/src/desktopTest/kotlin/com/kyle/planner/data/TesterTrashPurgeTest.kt`,
`U` = `.../ui/TesterTrashUiTest.kt`, `D` = the developer's `TrashTest` / `TrashUiTest` / `GoldenTrashPurgeTest`.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Soft delete of the whole subtree; Plan, Today, Calendar hide deleted rows unless "Show deleted"; greyed with Restore of exactly the same subtree | P `randomHistories…` (615 restores, 22 blocked, checked against the test's own record of each delete); U `withTheSwitchesOff…`, `aRowUnderADeletedProject…`; D | pass | Partial cases (import restore, earlier single deletes, deleted parent or project) included |
| "Moved to …" hidden by default, "Show moved" reveals with Undo move; both default off | U `theSwitches…`, `withTheSwitchesOff…` (Today, tomorrow, item page, Plan, Stats, month, week, day); Script A/B tests | pass | Kept over a restart; a switch writes nothing to the change log. Android prefs: code review only |
| 30-day purge at app start; minutes kept; change-log rows of erased rows dropped | P (all), U `anUpgradedSingleDevice…`, D | pass | See "The purge" and the clock limits |
| D45: a single delete keeps its minutes | P `checkMinutes` (per day, per item, total, from raw `time_entry` rows), `TesterImportTest`, D | pass | Past deletions count again |
| No schema change; golden-db green | diff of `*.sq` (queries only, no `.sqm`); golden tests in the gate | pass | |

## The purge
- **Oracle** (60 histories of 160 operations, 1125 rows erased): erased set equals the test's own computation; every
  table afterwards equals the one before minus exactly the erased rows (item, project, line, rule, change log, field
  clock); what the screens show is unchanged; raw minutes unchanged; no broken reference; a second purge writes nothing.
- **Twins** (31 histories, 340 items erased): a copy that purges and one that never does stay indistinguishable
  through later use (ticks, moves, Undo move, cascades, copies, restores).
- **Boundaries:** 29d23h59m and 30d − 1 ms kept, 30d erased, around DST dates and midnight. Elapsed time, not dates.
- **Broken clocks:** missing, empty, garbage, pre-2026 and far-future delete times, or a clock saying "false": kept.
- **Failures:** an injected error at write statements all through the purge leaves the database unchanged; the app
  keeps writing and the next purge does the whole job. **Kill:** 8 child processes halted mid-purge (6 with a
  half-written file) all reopen identical to before, `integrity_check` ok.
- **Import after purge:** the same `externalId` is added afresh, once; no old log rows left.
- **D55 on a database made by the shipped 0.1.1 code** (scratch run, not in the suite: default ids and device id,
  several restarts, deletes 14 to 60 days old): one device id, migrated to v3, `planner.db.bak-v2` holds all 8 items,
  the 4 old ones are erased at first start, the 14-day one stays, `time_entry` identical, Undo move still works.
  A single device stays "single" across restarts (P), so the peer guard does not block Kyle's phone.
- **Cost** (desktop JVM): 3000 items, 15000 lines, 177000 log rows: 2.2 s once at start; nothing to erase: 1 ms.
- **Logs:** no print or log call in the app's sources; the purge error is swallowed without logging.

## Tester tests changed (superseded by decisions, not regressions)
Before the edit exactly these five failed, at the lines the handoff names.

| Test | Old | New |
|---|---|---|
| `TesterScriptAUiTest.a20_a21_a27…` | after "→", waits for "Moved to Sat, Dec 26" | D25: first the row and "Undo move" are absent; turns "Show moved" on; same waits. Prefs kept in files, so the two later restarts also check the switch is remembered |
| `TesterScriptAUiTest.a28…` | previous day shows "Moved to" | the row is absent ("Nothing planned"), then switch on, same wait |
| `TesterScriptBUiTest.b8…` | waits for "Moved to Fri, Dec 25", "Undo move" | both absent first, then switch on, same waits and the rest unchanged |
| `TesterScriptBUiTest.section3_aRunningTimerStops…` | waits for "Moved to" | row absent, switch on, same wait |
| `TesterImportTest.checkKeptTime` | counts entries of live items, and of items deleted with their project | D45: of live items, and every finished entry of any deleted item (`keptByProject` removed) |
| `TesterImportTest.importAndCheck` | counted entries = before + restored items' entries | counted entries = before, exactly (stricter) |

`TesterUiHarness`: added `keepPrefs` (default off, behaviour as before) and `toggle()`. No other test loosened.

**Developer's changed tests:** `ProjectCommandsTest` (27 minutes and both items, was 20 and one) and
`ImportDaysAndTrashTest` (17 and 10, was 7 and none) follow D45 with exact values. The `selectForTotals` swap in the
other `ProjectCommandsTest` case is as strict: that test has exactly the two entries it counts.

## Release build
`assembleRelease` passes; `tools/check_release_dex.py`: 0 required items missing. `release-mappings/` (0.1.1) and
`keystore/` have no diff against `main`. Signer SHA-256 `2029dbde…acae74`, the README value and that of
`releases/Planner-0.1.1.apk`. versionCode is still 2 (raised at T-026).

## Edge cases run
- [x] Midnight and DST boundary
- [ ] Week-start setting (not touched by this task)
- [x] Empty day
- [x] Duplicate then edit original (copy day in the random histories)
- [x] Running timers (stopped by delete; a row with one is never erased — D)
- [x] Tombstoned item reappears? (no)
- [ ] Sync properties (no sync change; existing property tests run in the gate)

## Limits and observations (not failures)
1. **The purge trusts the phone's clock.** Confirmed by probe: with the date set 31 to 365 days ahead when the app
   starts, something deleted minutes ago is erased. And a delete made while the clock is far behind, after 30+ idle
   days, is stamped with the last write's time and erased at the next start.
2. After the purge the minutes show as "Deleted item"; kind, title, project and parent are gone, so T-024's export
   rows for them can only be blank there. (No per-project total exists in the app today.)
3. "Restore" on a Today line that went with its project brings back the whole project; the row does not say so
   before the tap (the message afterwards does).
4. With a known peer nothing at all is erased, so the "once every peer has synced" half of the criterion waits for
   T-012, which must also stop `DbApplier` recreating erased ids.
5. Not run on a device or emulator. Kill test and timings are desktop JVM with sqlite-jdbc.

## Failures
None.

## OPEN QUESTIONS (spec ambiguity)
- Is it acceptable that a wrong phone date (a month or more ahead) empties the trash early? The alternative is a
  cautious rule, for example erasing only what two starts on different days both find expired.
- Should purged time keep its item and project name for the export (T-024), which would mean keeping a small stub?

## Round 2 (D57 stubs, D56)

Verdict: PASS · Gate: green twice at `cfc5dfe` (`bash scripts/gate.sh`, all 101 tasks rerun; desktop 596 tests with 4 skipped, Android host 168, 0 failures) · Criteria passed: 5/5, with D57 and D56

Production code at `f0a119f`, unchanged by the Tester. `S` = `.../data/TesterStubTest.kt`; `P` and `U` as above.
This round replaces limits 1 and 2 and both open questions of round 1: D56 accepts the clock risk, D57 keeps names.

### Tester tests changed (superseded by D57, not regressions)
Run first on the new code, unedited: exactly these five failed (33 of 38 in those three classes passed).

| Test | Old | New |
|---|---|---|
| `P randomHistories…` | every due row is erased, its history gone; tables = before minus those rows | the oracle (its own rules, from D57) splits due rows into erased and stubs; all four result sets, schedules and lines must match; every table = before minus the erased rows, with each stub equal to its old row in name, kind, project, parent and `deleted`, every other column at its empty value (an unknown column fails), no history but the `deleted` clock and the mark. Added: names with logged time survive; no stub is listed, shown or restorable; no later operation changes a stub |
| `P aPurgedAndAnUnpurgedTwin…` | restore draws from rows still present | also drops stubs from the draw; needs over 30 stubs besides the over 100 erased rows |
| `P aFailureAtAnyWriteStatement…` | the retry erases 36 | the retry erases the 12 habits, stubs the 24 tasks and the project, and every table is compared row by row |
| `P aProcessKilled…` | the retry erases 36 (9 kill points) | the same full comparison; 12 kill points, up to statement 330 |
| `TesterProjectListUiTest.cancellingTheDelete…` | Stats says "Deleted item", "42 min" | Stats says "Paper", "42 min", and no "Deleted item" |

Nothing else was loosened. The old thresholds (over 200 erased, 100 restores, 5 blocked, 100 kills or failures reached)
stand.

### Attacks on the stubs
| Attack | Test(s) | Result |
|---|---|---|
| Exactly what is kept and scrubbed, history included; parent and project chains; no broken reference; totals by day, item and in all unchanged | P (60 histories: 866 rows erased, 259 stubbed, 615 restores, 22 blocked; twins: 238 and 102) | pass |
| Idempotent; never touched by any later operation (ticks, moves, copies, timers, deletes, restores, imports) | P, S, and a second app start in the upgrade probe | pass |
| Atomic under injected errors and a killed process (12 kills, 10 with a half-written file) | P | pass |
| Not in the trash, Show deleted or Show moved data; Restore says gone and writes nothing | P, S | pass |
| On screen with both switches on: Today, quick add, Plan, month, week, day, the past days of the erased lines; named in Stats only, and only what has time (parent and project names nowhere) | `U whatIsErasedWithLoggedTime…` (with a control: the same look finds the rows before the purge) | pass |
| Undo move, copy day, copy week, add to day on a stub | S | nothing written |
| Import preview and apply: the same file counts as on a phone that never had it; partial re-import; D48 restore of a trashed project that holds a stub | S | pass |
| Rename, delete and restore of the project around a stub; project later stubbed; parent deleted later, restored, deleted again | S | pass, the stub is not resurrected or lost |
| Time entry deleted on its own: the row is erased, no name kept | S | pass |

- **Upgrade from 0.1.1** (scratch run on the database made by the shipped code): first start migrates to v3, the backup
  holds all 8 items, the three old ones with time become stubs, the old one without time is erased, the recent one stays
  in the trash, `time_entry` identical, total 80 min and every item named, `integrity_check` ok; a second start changes
  no item or clock row.
- **Release:** `assembleRelease --rerun-tasks` passes; `tools/check_release_dex.py`: 0 required items missing. `release-mappings/` and
  `keystore/` have no diff against `main`; signer SHA-256 `2029dbde…acae74` as in the README; versionCode still 2.

### Observations (not failures)
1. Stats names a deleted item from the day it is deleted, also with "Show deleted" off (developer's choice, so the name
   does not vanish for 30 days and come back).
2. A parent or project without time of its own keeps its name when something under it has time. Stats and the screens do
   not show it; the export (T-024) could.
3. By code: any time entry that is not deleted counts, so a timer stopped within seconds keeps the name for good,
   although Stats shows nothing for it.
4. After an import of the same file, Stats can list the same name twice (the old stub and the new row).
5. For T-012 and T-024, as the developer's handoff says: a synced change must not rebuild a stub unnoticed; the export
   must leave stubs out of tasks and projects and still take titles from them. Not testable yet.
6. Not run on a device or emulator. There are no reminders in this version to check.

### Failures
None.

### OPEN QUESTIONS (spec ambiguity)
- With "Show deleted" off, Stats now shows the name of a task or habit as soon as it is deleted (before: "Deleted
  item"). Is that wanted?
