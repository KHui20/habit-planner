# T-017 — Dev handoff (round 1)

Branch: `t-017-import` · Gate: **red**, only because 15 Tester-owned tests expect schema version 2 (listed below).

**Round 2 (D47, D48) is at the end. It replaces what round 1 says about occurrences, trashed rows and the open questions.**

Paths are under `shared/src/`; `…` stands for `kotlin/com/kyle/planner`.

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test |
|---|---|---|
| Settings → Import projects; white-paper JSON format (`planner-import`, version 1) | `commonMain/…/ui/SettingsScreen.kt:109-112`, `ui/ImportSection.kt:42`; pickers `androidMain/…/ui/ImportPicker.android.kt`, `desktopMain/…/ui/ImportPicker.desktop.kt`; format `importing/ImportParser.kt:35` | `ImportUiTest.aPickedFileIsPreviewedAndWrittenOnlyAfterConfirming`, `ImportParserTest.theWhitePaperExampleIsRead`, `formatAndVersionMustMatch` |
| Whole file validated first; any error imports nothing and lists the first errors with JSON paths | `importing/ImportParser.kt:35` (5 MB, UTF-8, nesting), `:94` (10 000 rows), `:141-148` (duplicate externalId), `:159-164` (first 10 errors, all counted); dialog `ui/ImportSection.kt:85` | `ImportParserTest.everyErrorNamesItsJsonPath`, `externalIdsMustBeUniquePerTypeAcrossTheWholeFile`, `onlyTheFirstErrorsAreListedButAllAreCounted`, `brokenHugeAndHostileFilesAreRefused`; `ImportUiTest.aFileWithAnErrorShowsItsPathAndImportsNothing` |
| Preview shows counts to add and update; nothing written until confirmed | `importing/ImportService.kt:25`; `ui/ImportSection.kt:98`; texts `ui/model/Messages.kt:41` | `ImportServiceTest.thePreviewCountsAndWritesNothing`, `ImportUiTest` (preview, Cancel) |
| One atomic write | `importing/ImportService.kt:28-29` (one `writer.write`, planned inside it) | `ImportServiceTest.anImportThatFailsHalfWayLeavesNothing` |
| Re-import matches on `externalId`: updates title, notes, due date, done; adds new rows | `importing/ImportService.kt:36`, `:121`, `:149`, `:196` | `aReImportUpdatesNameTitleNotesDueDateAndDoneAddsNewRowsAndDeletesNothing`, `importingTheSameFileAgainChangesNothing`, `notMentionedKeepsNotesAndDueDateWhileNullAndEmptyClearThem` |
| Never deletes; never touches times, schedules, timers or occurrences | `importing/ImportService.kt:70` (only project/item creates and updates) | `timesSchedulesTimersAndOccurrencesAreNotTouchedInEitherDirectionOfDone`, `rowsInTheTrashStayThereAndNothingNewGoesUnderThem` |
| D40: the file wins on done, both directions | `planning/DoneState.kt:6-16`; `importing/ImportService.kt:189`, `:206`; later ticks `planning/DayService.kt:71-72`, `ui/ItemDetailSections.kt:168` | `theNextTickOrUntickReplacesWhatTheImportStated`, `aTaskThatWasNeverImportedGetsNoOverrideFromTicks` |
| Schema v3 part 1: `externalId` on project and item, unique per type | `commonMain/sqldelight/com/kyle/planner/db/2.sqm:2-3`; synced fields `data/EntitySpec.kt`, `data/FieldMappers.kt:24,43`; uniqueness `data/ItemWrites.kt:47-54`, `data/ProjectWrites.kt:33-40` | `externalIdsStayUniquePerTypeAndACopyHasNone`, `theImportReplicatesAsOrdinaryChanges` |
| Migration backs up first; golden-db v2→v3 green | existing `MigrationGuard` path on both platforms (no change needed) | `GoldenV3MigrationTest` (v2→v3 and v1→v3 keep every old column, backup byte-identical, restore on failure, process killed mid-migration) |
| Test with the converted Asana export | — | `ImportServiceTest.theAsanaExportImportsAndReImportsWithoutDuplicates` (25 projects, 103 tasks, 6 done; re-import changes nothing) |

Safety: `2.sqm` only adds three nullable columns. `externalId` and `doneOverride` go into the change log only when non-null, so
rows that were never imported are logged as before. A copy of a task gets neither (`ui/model/Commands.kt:51`).

## Files changed
- `sqldelight/…/db/2.sqm`, `Item.sq`, `Project.sq` — schema v3 and the `selectAll` / `selectByExternalId` queries.
- `commonMain/…/domain/`, `data/`, `planning/` — the two new fields, uniqueness check, derived done state.
- `commonMain/…/importing/` (new) — parser, summary, service.
- `ui/ImportPicker*.kt`, `ui/PickedFile.kt`, `ui/ImportSection.kt`, `ui/SettingsScreen.kt`, `ui/model/Messages.kt`, `ui/Tags.kt`,
  `jvmShared/…/ui/ReadUpTo.kt` — the Settings flow.
- `shared/build.gradle.kts` — `docs/import` is a desktop test input. No new dependency.
- Tests (new): `ImportParserTest`, `ImportServiceTest`, `GoldenV3MigrationTest`, `ImportUiTest`.
- Developer tests updated for v3: `SchemaFromApkTest` (v2 still checked against the APK schema), `QueriesFromApkTest`,
  `MigrationTest`, `JvmDriverFactoryBackupTest`, `MigrationRecoveryTest`, `HotJournalVersionReadTest`.
- `commonTest/resources/golden/v3/planner.db` (new) and `golden/README.md` — how it is generated. v1 and v2 are unchanged.

## How to run
```
bash scripts/gate.sh
./gradlew check --continue        # shows that only the Tester tests below fail
./gradlew :desktopApp:run
./gradlew :androidApp:assembleRelease && python3 tools/check_release_dex.py \
  androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/mapping/release/mapping.txt
```

## Check results
- `./gradlew check --continue`: ktlint and detekt clean; Android host tests 160/160; desktop tests 409, 15 failed, 4 skipped.
- `bash scripts/gate.sh`: red (the same 15).
- Release build and `check_release_dex.py`: pass, 0 required items missing.

## Tester-owned tests that now fail (not edited)
- `TesterRecoveryAttackTest` (9): `aMissingDatabaseWithAMarkerIsRestored`, `killedAfterTheMarkerBeforeTheMigration`,
  `killedAfterTheBackupBeforeTheMarker`, `staleWalAndJournalOfTheDamagedDatabaseAreNotAppliedToTheRestoredOne`,
  `killedDuringRestoreAfterTheStaleFilesWereDeleted`, `aFreshInstallInAFolderThatDoesNotExistYetOpensAndReopens`,
  `killedInTheMiddleOfTheMigrationWithAHotJournal`, `killedAfterTheCommitBeforeTheMarkerIsRemoved`,
  `killedInTheMiddleOfTheMigrationInWalMode` — "expected:<2> but was:<3>" for `user_version`.
- `TesterSchemaMigrationTest` (5): `newDatabaseGetsSchemaV2AndNoBackup` and `schemaVersionIsTwoAndOneToTwoIsOnlyTheAlterFromTheSpec`
  (version 2 hard-coded); `generatedDatabaseEqualsReferenceBuiltFromTheSpecFile` (the new columns);
  `v1DatabaseMigratesToV2KeepsEveryRowAndIsBackedUp` (the dump has the new columns);
  `v2DatabaseOpensWithoutChangingAnyRowOrMakingABackup` (v2 now migrates).
- `TesterProjectListTest.aPopulated011DatabaseIsOpenedAndReadWithoutASingleByteChanging` — opens `golden/v2`, which is now
  migrated, so the bytes change. `golden/v3` is the fixture for this guarantee now.

Each stops at its first such assertion; what follows it in those tests has not been run against v3.

## Addressed from previous test report
- None (first round).

## Known limits / follow-ups
- On re-import, absent `notes` / `dueDate` keep the local value; `null` (or `""` for notes) clears it. The Asana converter leaves
  empty ones out, so notes or a due date removed in Asana stay in the app.
- Absent `done` means false (white paper), so re-importing an old export reopens tasks ticked since; the preview shows the count.
- Priority is set on new tasks only. A matched task is never moved to another project or parent.
- Project notes are not stored (there is no column); the preview says so.
- Unknown JSON keys are rejected.
- `externalId` uniqueness is enforced by the write layer, not by a database constraint, so that merging two devices that imported
  the same file cannot fail (relevant for T-012).
- Not run on a device: the Android file picker and the migration on Android's SQLite.
- `docs/spec/behaviour-rules.md` §10 still says "Schema v2" (orchestrator's file).

## OPEN QUESTIONS
- **Done state.** "Done" was derived only from day ticks (occurrences), which the import must not touch. I added a nullable
  `item.done_override` (more than the `externalId` storage the criteria name). The file's value changes whether the task counts as
  done (backlog, item page). Day lines, history, Stats and Missed lines are not changed: a task the file marks done keeps an
  unticked line on a day it was planned, and a reopened one keeps its old ticked line. The next tick or untick replaces the file's
  value. Is that right, or should the import also tick / untick days?
- **Trash.** A matched row that is in the trash stays there and is not updated or duplicated; new rows under a trashed project or
  task are skipped. The preview counts all three. Is that right, or should import restore them?

---

# Round 2 — D46, D47, D48

Both round-1 questions are answered. Gate: **red** for the same 15 Tester-owned tests only (D46: the Tester updates them).
No Tester file is edited. No schema change since round 1.

## Criteria → implementation
| Criterion | Where (file:line) | Unit test (`ImportDaysAndTrashTest`) |
|---|---|---|
| D47: a differing done state ticks / unticks existing day lines; only completion changes | `importing/ImportPlan.kt:147` (which lines), `importing/ImportService.kt:103` (status and completedAt only) | `aTaskTheFileMarksDoneHasItsOpenDaysTickedAndNothingElseChanged`, `aTaskTheFileReopensHasItsDoneDaysUntickedAndTheSecondImportChangesNothing` |
| D47: moved-away, skipped and repeating tasks' days untouched | `importing/ImportPlan.kt:147`, `importing/ImportService.kt:61` | the same two; `aHabitMadeFromAnImportedTaskKeepsItsDays` |
| D47: preview shows day ticks and unticks | `importing/ImportPlan.kt:49`, `ui/model/Messages.kt:56` | the same two |
| Re-importing the same file changes nothing | | `aTaskTheFileReopens…`, `aTrashedProjectIsRestored…` |
| D48: matched trashed rows restored with the parents they need, and updated; others stay deleted | `importing/ImportPlan.kt:128` | `aTrashedProjectIsRestoredWithTheFileRowsAndTheRestStaysDeletedButKeepsItsTime`, `aRestoredRowGetsTheParentsItNeedsAndTheFilesValues` |
| D48: preview shows how many are restored | `importing/ImportPlan.kt:47`, `ui/model/Messages.kt:62` | `aTrashedProjectIsRestored…` |
| One atomic write | `importing/ImportService.kt:29`, `:76` | `aFailureAtAnyPointOfAReImportLeavesNothing` (fails each id in turn) |

## How it reads D47
- "Differs" compares the file with what the app counts as done (any done day, or the stored override).
- File done: every **open** line of the task is ticked, past and future ones included. File not done: every **done** line is
  unticked; a past one then shows as Missed.
- "Repeating" means the task has a repeat rule that is not deleted, **ended or not** (the backlog's definition). None of its
  days change; only the item's status does. Habits are done per day, so `done` is ignored for them.
- `doneOverride` is written only where the lines cannot say what the file says, or where an override already exists.

## D29 fix that D48 needs
`selectOfTrashedProjects` (`sqldelight/…/db/TimeEntry.sq:50`) kept the time of rows trashed with a project only while the project
was deleted. Restoring a project would have dropped the time of the rows left in the trash. It now reads, from the change log,
whether the project was deleted at the moment each item was tombstoned. A query change only.

## What this means for T-022
- After an import restore, the project's `deleted` clock is the restore time, so "tombstoned after the project's current
  delete clock" no longer finds the rows left behind. Read the delete window from `change_log`, as the query above does.
  The `ProjectWrites.delete` comment says so.
- A restored project or parent can hold rows that stay deleted. "Restore restores exactly the same subtree" needs to cover a
  subtree that an import has already partly restored.
- T-022 drops change-log rows of erased entities; it must keep a project's delete rows while time of its items relies on them.

## Files changed
- `importing/ImportPlan.kt` (new, split from `ImportService.kt`), `ImportService.kt`, `ImportSummary.kt`, `ui/model/Messages.kt`
- `sqldelight/…/db/TimeEntry.sq`, `data/ProjectWrites.kt` (comment), `planning/DoneState.kt` (comment)
- `importing/ImportDaysAndTrashTest.kt` (new); `ImportServiceTest.kt` — two round-1 tests replaced by it

## Check results
- `./gradlew check --continue`: ktlint and detekt clean; Android host tests 160/160; desktop tests 414, 15 failed, 4 skipped.
- Release build and `check_release_dex.py`: pass, 0 required items missing.

## Known limits
- The white paper "Project import" and the third T-017 criterion still say occurrences are never touched; D47 supersedes that for
  completion (orchestrator's files).
- Rows left in the trash of a restored project cannot be restored until T-022.
- Not run on a device (as in round 1).

## OPEN QUESTIONS
- None.

---

# Round 3 — D49, D50, tester findings N1 and N2

Schema v3 is still unreleased, so `project.notes` joins `2.sqm`; the version stays 3. Gate: **red**, only for 8 Tester
expectations that list the v3 columns without `project.notes` (below). No Tester file is edited.

## Criteria → implementation
| Criterion | Where (file:line) | Unit test |
|---|---|---|
| D49: project notes stored, synced | `sqldelight/…/db/2.sqm:3`, `Project.sq`, `data/ProjectSpec.kt`, `FieldMappers.kt` | `ImportProjectNotesTest.notesEditedInTheAppAreSynced…`, `SchemaFromApkTest.twoToThreeOnlyAddsNullableColumns` |
| D49: imported and updated on re-import; counted in the preview; "not stored" message removed | `importing/ImportPlan.kt:63-64,79-82` | `projectNotesAreStoredUpdatedKeptWhenAbsentAndCleared` |
| D50: absent keeps the app's value (`null` or `""` clears) | `importing/ImportPlan.kt:80` | the same; `aProjectWithoutNotesLogsNone` |
| D49: shown and editable in Edit project | `ui/ProjectSection.kt:202,211`, `ui/model/Commands.kt:92` | `ProjectListUiTest.editShowsAndSavesTheProjectNotes` |
| Skip then unskip keeps an imported done state (N1) | `planning/DayService.kt:71-72` | `skippingAndUnskippingADayKeepsWhatTheImportStated` |
| N2: a key repeated in one object is refused | `importing/JsonKeys.kt`, `ImportParser.kt:58` | `ImportParserTest.aKeyRepeatedInOneObjectIsRefused` |

`golden/v3/planner.db` is regenerated with the documented command; `v1` and `v2` are unchanged. A project with no notes
logs no `notes` change. `SchemaFromApkTest` still compares the v2 CREATE statements with the APK's.

## Tester expectations to update (D46): add `notes` to `project`
- `TesterV3MigrationTest` (the `added` map): `killedAfterTheBackup`, `killedAfterTheMarker`, `killedAfterTheFirstNewColumn`,
  `killedAfterAllColumnsBeforeTheCommit`, `killedAfterTheCommit`.
- `TesterSchemaMigrationTest` (`v3Columns`: `"notes TEXT"` after `external_id TEXT`):
  `generatedDatabaseEqualsReferenceBuiltFromTheSpecFile`, `schemaVersionIsThreeAndOneToTwoIsOnlyTheAlterFromTheSpec`.
- `TesterProjectListTest` (`V3_COLUMNS`): `aPopulated011DatabaseIsOpenedAndReadWithoutASingleByteChanging`.

Assertions after the first failing one in these tests have not run against the new column.

## Check results
- `./gradlew check --continue`: ktlint and detekt clean; Android host tests pass; desktop tests 439, 8 failed, 4 skipped.
- Release build and `check_release_dex.py`: pass, 0 required items missing.

## Known limits
- Following the fix for N1, skipping a ticked line clears an imported done state (the line is no longer done).
- "Remove from day" on a ticked line does not go through that path: a task with a stored override stays done (as in round 2).
- Not run on a device.

## OPEN QUESTIONS
- None.
