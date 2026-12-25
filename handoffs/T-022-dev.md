# T-022 — Dev handoff (round 1)

Branch: `t-022-trash` · Gate: **red**, only from 5 Tester tests that assert behaviour D25 and D45 change (listed below).
`check --rerun-tasks --continue`: desktop 569 tests, 5 failures, 4 skipped; Android host 168, 0 failures; ktlint, detekt
and lint pass. Release APK builds and `tools/check_release_dex.py` passes (0 missing).

Paths are under `shared/src/commonMain/kotlin/com/kyle/planner/` unless they start with another folder.
Tests: `TT` = `shared/src/desktopTest/.../data/TrashTest.kt`, `GP` = `.../data/GoldenTrashPurgeTest.kt`,
`UI` = `.../ui/TrashUiTest.kt` (real `App`, real database file).

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test |
|---|---|---|
| Delete of task/subtask/habit/project is a soft delete of the whole subtree, reachable from the UI | `data/ItemWrites.kt:43`, `data/ProjectWrites.kt` (`delete`, parents first); UI: item page "Delete…" `ui/DetailDialogs.kt:40`, project menu `ui/ProjectSection.kt:261` | TT `restoreBringsBackTheIdenticalTree`; UI `aDeletedTaskIsHidden…` |
| Plan hides deleted rows unless "Show deleted"; greyed with Restore | `ui/PlanScreen.kt:84,203`, `ui/TrashRows.kt:135` (`rememberTrash`), `:154` (`PlanTrash`) | UI `thePlanListsADeletedSubtree…` |
| Today (and the calendar's Day view, which is the same list) | `ui/TodayScreen.kt:153,195`, `ui/TrashRows.kt:66` (`DeletedSection`), `planning/PlanningStore.kt:93` (`loadDeleted`) | UI `aDeletedTaskIsHidden…` |
| Calendar month and week | `planning/CalendarRange.kt:99,107`, `planning/CalendarService.kt:46`, `ui/CalendarScreen.kt:264`, `ui/MonthView.kt:136`, `ui/WeekView.kt:304` (greyed chips, not draggable), `ui/TrashRows.kt:109` (dialog: Restore / Undo move) | UI `theCalendarShows…` |
| Restore restores exactly the subtree deleted together | `data/TrashIndex.kt:119` (`findRoot`), `data/repo/TrashRepo.kt:54` | TT `restore…`, `aSubtaskDeletedEarlier…`, `restoringAProject…`, `aPartlyRestoredSubtree…`, `aSubtaskWithItsOwnProject…` |
| "Moved to …" hidden by default; "Show moved" reveals them with Undo move | `ui/TodayScreen.kt:175,347`, `ui/CalendarScreen.kt:264`; Undo move is the existing one | UI `movedLinesAreHidden…`, `theCalendarShows…` |
| Both toggles default off, device-only | `ui/model/DevicePrefs.kt:12-22`, `shared/src/androidMain/.../SharedDevicePrefs.kt:27`, `shared/src/desktopMain/.../FileDevicePrefs.kt:26` (`view-options.txt`), `ui/ViewOptions.kt`, Settings "Hidden rows" `ui/SettingsScreen.kt:120` | UI `aDeletedTask…` (both off), `theSwitchesAreOff…` |
| On start, rows deleted ≥ 30 days ago are erased (D55: older ones too) | `ui/App.kt:60,77`, `data/repo/TrashRepo.kt:75`, `data/TrashPurge.kt:48` | TT `aRowGoesExactly…`, UI `whatWasDeletedThirtyDaysAgo…`, GP |
| …logged minutes stay in Stats and export (also D45) | `shared/src/commonMain/sqldelight/.../TimeEntry.sq:49` (`selectForTotals`), `planning/PlanningStore.kt:58` | TT `loggedMinutesAreTheSame…`, GP `aDeletedProject…`, `planning/ProjectCommandsTest` |
| …change-log rows dropped once every known peer has synced past the delete | `data/TrashPurge.kt:76` (`erase`), `:107` (`hasPeers`) | TT `theSubtreeGoes…`, `nothingIsErasedWhileAnotherDevice…` |
| No schema change. Golden-db test green | only queries added to `.sq` files; no table, column or `.sqm` | gate; GP runs the purge over golden v1, v2, v3 |

## The purge, in detail
**A project or item row is erased only if all of these hold** (anything unknown keeps it):
- `deleted` is set, and the `field_clock` of `deleted` says `"true"` with a readable time that is at least 30 × 24 h old.
  Missing, unreadable, pre-2026 or future times keep the row. A restore writes a new `false` clock and a later delete a
  new `true` one, so only the latest delete counts. Deleting an already-deleted item no longer re-stamps it.
- No kept row points to it: an item stays while any child stays (to any depth), a project while any item of it stays.
- No timer is running on it.

**Nothing at all is erased** when another device is known (any `peer_cursor` row, or a change-log row of another
device), or when now is more than 365 days after the last write (`meta.last_hlc`).

**With an erased item** go its occurrences, schedules, and the change log and clocks of all erased rows. One writer
transaction; a failure rolls all of it back, is swallowed at start (nothing logged) and tried again next start.

**Logged time:** `time_entry` rows (and their log) are never erased. There is no foreign key: `occurrence_id` is the
text `itemId:yyyy-MM-dd`, which carries the day. Totals now read `selectForTotals` (every entry not deleted on its
own; a running one only if its item is live), with a `LEFT JOIN` that also matches a missing item. So neither delete
nor purge changes a total, and nothing depends on change-log rows any more (`selectOfTrashedProjects` is removed).

**Golden databases** (GP): as they are (they contain a second device) nothing is erased. With that device removed,
exactly the item `binned` goes at day 30. After also deleting project `home`, task `report` and habit `stretch`:
items `binned, move, boxes, tape, report, stretch`, project `home`, schedule `s-stretch`; time entries and totals
unchanged.

## What "deleted together" means
A delete tombstones the root first, then what is under it. A deleted row belongs to its deleted parent (or project)
when its own delete clock is later; an earlier one was a delete of its own and stays deleted on Restore. A row whose
parent or project was deleted later shows "Restore “X” first", so Restore never makes a live child of a deleted
parent. After an import restores part of a subtree (D48) the rest are groups of their own.

## Behaviour changes to check
- D45: minutes of tasks and habits deleted on their own now count in Stats, including ones deleted before 0.2.0.
- The delete dialogs no longer say the history and logged time are removed, or that there is no Restore.
- Drag reorder on Today now counts places without the moved-away lines, as the timeline does.
- Developer tests changed: `ProjectCommandsTest` and `ImportDaysAndTrashTest` (D45: one test in each asserted that a
  task deleted before its project loses its minutes).

## Tester tests that now fail (not edited)
Checked with temporary edits, reverted: with "Show moved" defaulting on, and the D45 line in the oracle, all of
`com.kyle.planner.importing.*`, `TesterScriptAUiTest` and `TesterScriptBUiTest` pass.

| Test | Why |
|---|---|
| `TesterScriptAUiTest.a20_a21_a27_skipMoveToTomorrowAndForceStop` (line 322) | waits for "Moved to …"; hidden by default (D25) |
| `TesterScriptAUiTest.a28_yesterdaysUntickedTaskIsMissed…` (line 388) | same |
| `TesterScriptBUiTest.b8_moveToDateShowsMovedToAndUndo…` (line 148) | same |
| `TesterScriptBUiTest.section3_aRunningTimerStopsWhenTheLineMoves…` (line 369) | same |
| `TesterImportTest.randomHistoriesAndFilesKeepEveryImportRuleAndTheKeptTime` | `checkKeptTime` counts deleted items only if they left with their project; D45 counts all |

## Files changed
- `data/TrashPurge.kt`, `data/TrashIndex.kt`, `data/repo/TrashRepo.kt`, `data/Planner.kt` — purge, grouping, restore
- `data/ItemWrites.kt`, `data/ProjectWrites.kt` — delete order; no re-stamp
- `.sq` files: `TimeEntry` (totals query), `Item`, `Project`, `Occurrence`, `Schedule`, `ChangeLog`, `FieldClock`, `Meta`
- `planning/PlanningStore.kt`, `CalendarRange.kt`, `CalendarService.kt`
- `ui/App.kt`, `TrashRows.kt`, `ViewOptions.kt`, `TodayScreen.kt`, `PlanScreen.kt`, `CalendarScreen.kt`, `MonthView.kt`,
  `WeekView.kt`, `SettingsScreen.kt`, `ScreenModels.kt`, `DetailDialogs.kt`, `Tags.kt`, `CalendarTags.kt`,
  `model/Messages.kt`, `model/TrashMessages.kt`, `model/DevicePrefs.kt` + Android and desktop implementations
- Tests: `TrashTest.kt`, `GoldenTrashPurgeTest.kt`, `TrashUiTest.kt`

## How to run
```
bash scripts/gate.sh
./gradlew :desktopApp:run
./gradlew :androidApp:assembleRelease && python3 tools/check_release_dex.py \
  androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/mapping/release/mapping.txt
```

## Known limits / follow-ups
- **T-012 (sync):** the purge stops for good as soon as a peer is known. Before enabling it with peers: require every
  peer to have acknowledged past the delete clock (`peer_cursor` has no defined meaning yet), and refuse changes for
  purged ids: `DbApplier.ensureRow` would recreate an erased row as a live, nearly empty one. A peer's time entries
  may point at purged items (they count, shown as "Deleted item").
- **T-024 (export):** use `selectForTotals`. A purged item has no title, kind, project or parent left, so its rows can
  only say "Deleted item"; a deleted, not yet purged item still has them.
- Not part of the trash, never erased: single lines removed from a day, deleted log entries, replaced schedules of
  items that stay. No `VACUUM`: the file does not shrink, but the space is reused.
- The pre-upgrade backup (`planner.db.bak-v<n>`) still holds what D55 erases at first start.
- The clock guard only catches jumps over a year. A device clock set, say, two months ahead at app start erases rows
  early; the phone has no trusted time to check against. A clock set far back at the moment of a delete stamps it
  with the last write's time, which can be older than the real delete.
- A 30-day-old deletion is erased at app start only, so it can stay a little longer in a process that is not restarted.
- Restore does not restart a timer that the delete stopped. Moved and deleted chips show in the week's all-day row,
  timed ones with their time, not on the grid.

## OPEN QUESTIONS
- None blocking.

# Round 2 (D57: an erased item with logged time keeps its name, project and type)

Gate: **red**, only from 5 Tester tests that assert the behaviour D57 changes (below).
Run on commit ae1799a: `./gradlew check --rerun-tasks --continue`: desktop 589 tests, 5 failures, 4 skipped; Android host
168, 0 failures; ktlint, detekt and lint pass. (`bash scripts/gate.sh` was run first and stopped at a detekt complexity
finding, fixed in ae1799a; the same checks were then run with `--continue` so that every task reports.) Release APK
builds and `tools/check_release_dex.py` passes (0 missing).

Where round 1 above says a purged item loses its title (purge details, golden results, "Known limits" for T-012 and
T-024), this section replaces it. D56: no clock safeguard was added.

## What the purge does now
A row is **due** under the same rules as before. A due item is then:
- **kept as a stub** if it has a time entry that is not itself deleted, or if it is the parent (at any depth) of a stub;
- **erased** otherwise, as before.

A due project is kept as a stub if a stub item belongs to it, erased if nothing does. A live or not-yet-due parent or
project is left whole; it becomes a stub later, when it is itself deleted and due, if a stub still points to it.

| | Kept in a stub | Scrubbed / erased |
|---|---|---|
| item | id, kind, title, project_id, parent_id, deleted | notes, priority, due date, default time and length, target, sort key, archived, external_id, done_override; its occurrences, schedules |
| project | id, name, deleted | colour, sort key, archived, external_id, notes |
| both | the `field_clock` row of `deleted`, and the mark | all other clocks and **all change-log rows** (they hold the old values, titles included) |

**The mark** is a `field_clock` row with field `erased`. It is no field of any entity, so no change can carry it and
nothing applies it to a column. No schema change: 2.sqm, golden v1/v2/v3 and the schema tests are untouched.

A stub is left alone by every later start. It is not in the trash, "Show deleted" (Plan, Today, Calendar) or any
picker, `restore` answers `Gone`, and the import does not see it. Stats names its minutes by its title.
Time entries are never touched, and it is all one transaction, so totals are unchanged.

**Importing the same external_id later** adds a new project or task (the preview counts it as added, not restored).
The stub and its old minutes stay as they are, so Stats can show two rows with the same name. That is the same as for a
row that was erased outright.

## Criteria → code
| Requirement | Where | Test |
|---|---|---|
| Stub for items with time, and their parents; project stubs | `data/TrashPurge.kt:73` (`run`), `:154` (`markStub`); `sqldelight/.../Item.sq:49`, `Project.sq:34` (`scrub`), `TimeEntry.sq:46` | TT `anItemWithLoggedTimeKeeps…`, `aLiveParentOfAStub…`; GP `aDeletedProjectGoesBut…` |
| Not in trash, Show deleted, import; no restore | `data/TrashPurge.kt:32` (`stubs`), `data/repo/TrashRepo.kt:89`, `planning/PlanningStore.kt:99`, `importing/ImportService.kt:45`; pickers, Plan and Today list live rows only | TT `aStubIsNotInTheTrash…`, `anImportWithTheExternalId…` |
| Minutes under the item's name | `data/repo/ItemRepo.kt:34` (`observeTitles`), `ui/StatsScreen.kt:164` | UI `whatWasDeletedThirtyDaysAgo…` |
| Idempotent, atomic, totals unchanged | one `writer.transact` (unchanged) | TT `anItemWithLoggedTime…` (second run writes nothing), `loggedMinutes…`, `aFailureRollsTheWholePurgeBack` |

**Behaviour change:** Stats now names deleted items from the day they are deleted, not only once they are stubs.
Otherwise a name would read "Deleted item" for 30 days and then come back.

**Golden databases** with the second device removed, after adding 5 minutes to `tape` and deleting project `home`, task
`report` and habit `stretch`: `binned` and `report` are erased; `move, boxes, tape, stretch` and project `home` are
stubs.

## For later tasks
- **T-012 (sync):** still no purge once a peer is known. A stub has no change-log rows, so a change-log based first sync
  would send its time entries but not its name: send stub rows and their marks as state. A change arriving for a stub
  must be ignored, or must drop the mark if it brings the row back; today it would write the column and leave the mark.
- **T-024 (export):** for the time log, take titles from **all** item and project rows, stubs included (parent name via
  `parent_id`, project via `project_id` of the item or an ancestor), with `selectForTotals`. Any export of tasks and
  projects themselves must leave out `db.stubs()`.

## Tester tests after round 2
Not edited.

| Test | Why it fails |
|---|---|
| `TesterTrashPurgeTest.randomHistoriesEraseExactlyWhatTheOracleSaysAndNothingElseChanges` | oracle expects items with logged time to be erased; they are stubs now |
| `TesterTrashPurgeTest.aPurgedAndAnUnpurgedTwinStayIndistinguishableThroughLaterUse` | the test forgets only rows that disappeared, so it then tries to restore a stub (`Gone`) |
| `TesterTrashPurgeTest.aFailureAtAnyWriteStatementErasesNothingAndTheAppGoesOnWorking` | counts 36 erased items; now 12 erased and 24 stubbed |
| `TesterTrashPurgeTest.aProcessKilledInTheMiddleOfAPurgeLeavesTheDatabaseAsItWas` | same count |
| `TesterProjectListUiTest.cancellingTheDeleteWritesNothingAndTheCountNamesHabits` (line 804) | waits for "Deleted item"; Stats now shows the task's name, "Paper" |

Checked with a temporary copy of `TesterTrashPurgeTest` whose oracle was taught the stub rules on its own (then
restored): all 12 tests pass. Random histories: 866 rows erased and 259 stubbed, every table compared row by row, the
screens and totals the same before and after each purge; the kill and failed-statement tests leave the database as it
was.
