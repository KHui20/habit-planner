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
