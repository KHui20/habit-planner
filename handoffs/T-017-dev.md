# T-017 — Dev handoff (round 1)

Branch: `t-017-import` · Gate: **red**, only because 15 Tester-owned tests expect schema version 2 (listed below).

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
