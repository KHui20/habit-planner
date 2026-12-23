# T-017 — Test report (round 1)

Verdict: **PASS** · Gate: **green** · Criteria passed: 7/7 · Branch `t-017-import`

Runs: `bash scripts/gate.sh` green; then `./gradlew check --rerun-tasks` twice, both green
(desktop 433 tests, 0 failed, 4 skipped; Android host 160/160). No flaky result seen.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Settings → Import projects; `planner-import` v1; whole file validated; errors import nothing and show JSON paths | `TesterImportTest.brokenFiles…`, `deepAndHuge…`; `TesterImportUiTest` | pass | Every truncation of a good file, trailing data, wrong types per field, duplicates, bad UTF-8/UTF-16, million-deep nesting, size and row limits. See N2 |
| Preview counts; nothing written until confirmed; one atomic write | `TesterImportTest.randomHistories…` (preview == written == counted row differences), `aFailureAtAnyWriteStatement…`; `TesterImportUiTest` | pass | Each of the 213 write statements of one import failed in turn: database unchanged every time |
| Re-import matches `externalId`: updates title, notes, due date, done; adds; never deletes; no times, schedules, timers; occurrences only to tick / untick | `randomHistories…` (second apply writes no change row) | pass | |
| Schema v3 part 1; `externalId` unique per type; backup; golden v2→v3 | `TesterV3MigrationTest`, `TesterGoldenDatabaseTest` (now covers v1, v2, v3), `TesterSchemaMigrationTest`, developer `GoldenV3MigrationTest` | pass | Killed at 5 points of 2→3; every old column equal, backup byte-identical, running timer and pending change-log row intact. Desktop SQLite only |
| D47 | `randomHistories…` (every line checked), UI test | pass | Only OPEN↔DONE and `completed_at`; moved, skipped, repeating, habit lines untouched; counts exact. A running timer on a ticked line keeps running |
| D48 | `randomHistories…`, `replicas…`, UI test | pass | Restored only what the file needs; Stats time equals the time before plus that of restored rows that had been deleted on their own |
| Asana export | `theAsanaExportArrives…`, `theRealAsanaFile…` | pass | 25 projects, 103 tasks (37 subtasks, 6 done): title, notes, date, priority, parent and order equal the file row for row |

### Other checks asked for
- **Kept time (`selectOfTrashedProjects`)**: after every step of the random histories (delete project, import restore, delete again,
  single deletes) Stats counts exactly the entries of live items plus items that left with their project. See N3 for purged rows.
- **Replicas**: 30 property runs (seed 17017; 120 also passed) with concurrent edits, shuffled and duplicated delivery: all data
  tables and `field_clock` converge. The released v2 change log rebuilds the v2 rows on a fresh v3 database.
- **New vs migrated schema**: identical from v2, column order included. From v1 only `occurrence.pushed` sits in another place;
  SQLDelight writes all column names out in the generated queries, and the migrated v1 file reads back through the app.
- **Release**: `assembleRelease` + `check_release_dex.py` pass (0 missing); `release-mappings/0.1.1-mapping.txt` byte-identical to
  `main`; APK certificate SHA-256 `2029dbde…acae74` equals the README's.

## Edge cases run
- [ ] Midnight and DST boundary — not touched by this task (existing suite green)
- [ ] Week-start setting — not touched
- [x] Empty file / empty project list
- [x] Duplicate then edit original — a copy gets no `externalId` (developer test; code checked)
- [x] Timer running during migration and during import
- [x] Tombstoned item reappears only when the file names it, or as its needed parent
- [x] Sync: convergent and idempotent under shuffled, repeated delivery (seed 17017)

## Tester files changed for schema v3 (D46), commit `c04fbd3`
No check removed, skipped or ignored.

| Test | Old → new |
|---|---|
| `TesterRecoveryAttackTest.assertLaunchesCorrectlyAndKeepsLaterData` | `user_version` 2 → 3 |
| `…aFreshInstallInAFolderThatDoesNotExistYet…` | `user_version` 2 → 3 |
| `TesterSchemaMigrationTest.generatedDatabaseEquals…` | reference and expected SQL: spec v2 text → spec v2 text plus `external_id TEXT` (project), `external_id TEXT, done_override INTEGER` (item); 19 statements unchanged |
| `schemaVersionIsTwo…` → `schemaVersionIsThree…` | version 2 → 3; 1→2 assertion unchanged; added: 2→3 is exactly the three ALTERs; migrated columns compared after 1→3 |
| `v1DatabaseMigratesToV2KeepsEveryRow…` (name kept) | rows read through their v1 columns (plus `pushed`); added: new columns NULL; `"2"` → `"3"`; backup hash unchanged |
| `v2DatabaseOpensWithoutChangingAnyRowOrMakingABackup` | split. `v2DatabaseMigratesToV3…`: all old columns equal, new NULL, `bak-v2` must exist and equal the v2 file (was: must not exist; file hash unchanged). `v3DatabaseOpensWithoutChanging…`: all the old assertions on a v3 file, plus no `bak-v3` |
| `newDatabaseGetsSchemaV2…` → `…V3…` | `"2"` → `"3"` |
| `TesterProjectListTest.aPopulated011Database…` | still `golden/v2`; added upgrade step (backup equals the fixture, old columns equal, new NULL); "no byte changes" now applies to the upgraded file; file list `[planner.db]` → `[planner.db, planner.db.bak-v2]`; added: backup not rewritten |

The rest of each of these tests had not run against v3; all of it passed once the above was changed.
`golden/v3` holds the same rows the Tester's own generator writes (`theGeneratorIsDeterministic…`).

## Failures
None.

## Findings that do not fail a criterion
- **N1 (small defect).** Skip then Unskip reopens a task an import marked done. Steps: import a task with `done: true`; add it to a
  day; Skip; Unskip. Expected: still done. Actual: `doneOverride` false, task not done. `planning/DayService.kt:71` treats the
  `OPEN` of an unskip as an untick. Fix: change the override only when the new status is DONE or the line was DONE.
- **N2.** A repeated JSON key is accepted and the last one wins: a file with two `"projects"` keys imports only the second.
- **N3 (for T-022).** The kept-time query needs the project's `deleted` change-log rows. With them removed, the trashed project's
  time leaves Stats (checked: 1 entry → 0). Nothing removes them today; the 30-day purge must keep them.
- **N4.** The largest allowed file (10 000 rows) takes about 14 s to apply on desktop with no progress shown. Kyle's file is 128 rows.
- **N5.** This build is still `versionCode` 2 / 0.1.1, the same as Kyle's installed one. Raise it before handing out an APK.
- **N6.** Not run on a device: the Android file picker and the migration on Android's SQLite. Also unchecked there: the 5 MB file
  limit lets one notes field exceed Android's usual 2 MB row window.
- **For T-012 (from the design, not tested).** Two devices that each import the same file will hold duplicate rows after sync.

## OPEN QUESTIONS (spec ambiguity)
- The Asana converter leaves out empty notes and due dates, and an absent field keeps the app's value. So notes or a due date
  removed in Asana stay in the app. Is that what "the file wins" (D40) should mean?
- Project notes are not stored (no column); the preview says so. The white paper says notes are copied. Acceptable?
