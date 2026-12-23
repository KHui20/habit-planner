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

---

# Round 2 — D49 (project notes), D50, round-1 findings N1 and N2

Verdict: **PASS** · Gate: **green** · Criteria passed: 9/9

Runs: `bash scripts/gate.sh` green; then `./gradlew check --rerun-tasks` twice, both green
(desktop 447 tests, 0 failed, 4 skipped; Android host 161/161). The answers to round 1's open questions are D49 and D50.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Round-1 criteria 1–7 | all round-1 tests, re-run | pass | `externalId` storage, D47, D48, Asana file unchanged in behaviour |
| D49: notes stored (still `2.sqm`), updated on re-import, shown and editable in Edit project; D50: absent keeps | `TesterImportTest.projectNotesFollowTheFile…`, `randomHistories…`, `replicas…`; `TesterProjectNotesUiTest`; `TesterV3MigrationTest` | pass | see below |
| Skip then unskip does not change a done state set by an import | `skipAndUnskipLeaveAnImportedState…` | pass | the round-1 case is fixed; see N7 for a day the user had ticked |

- **Migration:** v1→v3 and v2→v3: `project.notes` NULL on every old row, every old column equal, backup byte-identical, also
  when killed at each of the five points. New install equals migrated v2 column for column.
- **`golden/v3`:** regenerated by the Tester in a separate worktree with the documented command: byte-identical to the
  checked-in file (SHA-256 `d8f9c97a…1ab0`). It holds v2's rows with the new columns NULL. `v1`/`v2` are the same as on `main`.
- **Notes values:** every combination of before (none, `""`, text, unicode) and file (absent, `null`, `""`, text, unicode,
  blanks): absent keeps, `null`/`""` clears, text is stored as is. No `notes` change is logged for a project that never had any;
  preview "to update" counts exact; a second import changes nothing. Wrong types are refused at `$.projects[i].notes`.
- **Sync:** replicas converge with notes written by imports and in the app (150 random histories and 120 replica runs passed
  once at full size; the suite keeps 40 and 30).
- **Edit project:** imported notes shown; renaming keeps them; clearing stores `""`; Cancel and a blank name write nothing;
  saving an untouched project writes nothing; 200 lines of unicode at font scale 2 stay saveable and survive a restart.
- **Repeated keys (N2, fixed):** 6,000 random documents (escaped spellings, keys made of `{ } [ , : " \`): refused exactly when
  one object has a key twice, with the first one's path; equal keys in different objects and the Asana file pass.
  30,000 damaged files: the parser never throws.
- **Release:** `assembleRelease` + `check_release_dex.py` pass (0 missing); shipped mapping byte-identical to `main`;
  certificate `2029dbde…acae74`.

## Tester expectations changed (D46), commit `906381e`
| File | Old → new |
|---|---|
| `TesterSchemaMigrationTest.v3Columns["project"]` | `external_id TEXT` → `external_id TEXT`, `notes TEXT` |
| `TesterV3MigrationTest.added["project"]` | `{external_id}` → `{external_id, notes}` |
| `TesterProjectListTest.V3_COLUMNS["project"]` | `{external_id}` → `{external_id, notes}` |

All 8 failing tests then passed to the end. In `TesterImportTest` (commit after it) a file-matched project may now change
`notes` as well as `name`, with the exact value asserted, and a notes change counts as an update.

## Findings that do not fail a criterion
- **N1: fixed** for the reported case. **N2: fixed.**
- **N7 (small defect, very unlikely).** A task whose done state is a stored override, ticked by the user on **two** days: Skip
  then Unskip one of them and it shows as not done, although the other day is still ticked (a task never imported stays done).
  `planning/DayService.kt:71-73` writes `doneOverride = false` when a ticked line is skipped. This follows the fix the Tester
  suggested in round 1, which was too broad. Better: `status == DONE || (status == OPEN && wasDone)`.
  With one ticked day, Skip + Unskip leaves the line unticked and the task not done, as for any ticked line in the app.
- N3 (purge must keep the project's `deleted` log rows, T-022), N4 (large import takes seconds with no progress), N5 (raise
  `versionCode` before handing out an APK), N6 (not run on a device) and the T-012 duplicate note from round 1 still stand.

## OPEN QUESTIONS
- None.
