# T-018 — Dev handoff (round 1)

Branch: `t-018-project-list` · Gate: green (`bash scripts/gate.sh`; desktop 344 tests, 0 failures, 5 skipped = the
tests that were already `@Ignore`d; Android host 152 tests, 0 failures).

Paths below are under `shared/src/commonMain/kotlin/com/kyle/planner/` unless they start with another folder.
Tests: `PC` = `shared/src/desktopTest/.../planning/ProjectCommandsTest.kt`,
`UI` = `shared/src/desktopTest/.../ui/ProjectListUiTest.kt` (real `App`, real database file).

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test |
|---|---|---|
| Plan tab: drag projects to reorder | handle + drag `ui/ProjectSection.kt:93`, `ui/Reorderable.kt:99` (auto-scroll `:164`), list `ui/PlanScreen.kt:154`, drop `:176`. Long press on the handle, like Today; also "Move up"/"Move down" accessibility actions | UI `draggingAProjectReordersIt…`, `aShortDrag…ChangesNothing`, `draggingToTheBottomEdgeScrolls…` |
| Order persists and is a synced change on `project.sort_key` | `ui/model/Commands.kt:105` `moveProject` (writes one `sortKey`; re-spaces all only if no key fits between neighbours) | PC `movingAProjectChangesOnlyItsSortKey`, `movingBetweenEqualSortKeys…` |
| Arrow hides/shows a project's tasks (down = shown, left = hidden) | `ui/ProjectSection.kt:108`, `ui/model/PlanRow.kt:71-73`, `ui/PlanScreen.kt:89,134` | UI `theArrowHidesAndShows…` |
| State kept per device and not in the change log | `ui/model/DevicePrefs.kt` (interface), `shared/src/androidMain/.../ui/model/SharedDevicePrefs.kt` (SharedPreferences `device_prefs`), `shared/src/desktopMain/.../ui/model/FileDevicePrefs.kt` (`hidden-projects.txt` beside the database); wired in `androidApp/.../Env.kt`, `desktopApp/.../Main.kt`, `ui/model/AppEnv.kt:12` | UI same test: change log unchanged, state survives a restart |
| Edit project: rename, change colour | ⋮ on the project header → "Edit project…": `ui/ProjectSection.kt:175`, colours `:51`, `ui/model/Commands.kt:91` | PC `renameAndRecolour…`; UI `editRenamesAndRecolours…` |
| Delete project: confirmation shows the number of tasks | `ui/ProjectSection.kt:246`, text `ui/model/Messages.kt:31`, count `data/repo/ProjectRepo.kt:48` | UI `deleteAsksWithTheTaskCount…` |
| Project and all its tasks/subtasks go to the trash together (D29) | `data/ProjectWrites.kt:28`, `data/Writes.kt:30`; `ProjectRepo.delete` (`:63`) is the same path, so there is no way to delete a project alone | PC `deletingAProjectTrashes…`, `aProjectDeleteReplaysOnAnotherDevice` |
| Logged time stays in stats | `shared/src/commonMain/sqldelight/.../TimeEntry.sq:48`, `planning/PlanningStore.kt:56` | PC `theTaskOnADayDisappears…TheMinutesStay`, `timeOfATaskDeletedBefore…` |
| No schema change. Golden-db test green | no table, column or `.sqm` touched (one SELECT added to `TimeEntry.sq`); `TesterGoldenDatabaseTest`, `SchemaFromApkTest` pass in the gate | — |

## What a project delete does (defined here)
- Writes, in one transaction: the project tombstone **first**, then every live item with that `project_id` and all
  their live descendants, through the existing `ItemWrites.delete`. Nothing is removed from any table; occurrences,
  schedules and time entries are untouched.
- **Days:** the items' lines leave Today, Missed and every other day, including "Moved to …" lines and their
  moved-to copies. Lines of other items keep their times (deleting never re-packs a day, as for a task delete).
  Undo move of another item that had pushed a deleted line still works.
- **Running timer:** stops at the delete instant (existing item-delete rule).
- **Habits** that belong to the project go with it (they are items of the project; the confirmation counts them
  separately: "It has 3 tasks and 1 habit …"). Their streaks leave the Stats tab.
- **Stats:** minutes per day and per item do not change. A deleted item shows as "Deleted item" in "Minutes by item"
  (as before). Completion % and "k of n done" no longer count the deleted items (as for a task delete).
- **Inbox and Habits sections** are not projects: no handle, arrow or menu, and nothing can be dragged above the
  Inbox or below Habits. Breadcrumb project names are still plain text.

### For T-022 (restoring exactly this subtree)
No new column is needed. The restore set of a deleted project P is: P, plus the items under P (`project_id = P` or a
descendant of one) that are deleted and whose `field_clock` HLC for `deleted` is **greater** than P's. Items that were
already in the trash have a smaller one (the HLC never goes back, even if the wall clock does). Deleting an already
deleted project is a no-op so P's clock cannot move past its items'. Pinned by PC
`whatWasAlreadyInTheTrashKeepsAnOlderDeleteClock…`. `selectOfTrashedProjects` uses the same rule.
Watch in T-022: (a) after a purge erases item rows, their time entries pass `selectLive` again (LEFT JOIN, no item
row), so individually deleted items' minutes would reappear in stats; (b) restoring P leaves its hidden/shown choice
as it was.

## Files changed
- `data/`: `ProjectWrites.kt` (new), `Writes.kt` (`liveProjectItemIds`), `Tx.kt`, `repo/ProjectRepo.kt` (`contents`).
- `domain/ProjectContents.kt` (new); `planning/PlanningStore.kt` (trashed projects' time).
- `sqldelight/.../TimeEntry.sq` — query `selectOfTrashedProjects` (not one of the 0.1.0 statements).
- `ui/`: `PlanScreen.kt` (LazyColumn replaced by a scrolling Column so a whole project can be dragged),
  `ProjectSection.kt` (new: header, menu, edit and delete dialogs), `Reorderable.kt`, `ScreenModels.kt`, `Tags.kt`,
  `model/{Commands,Messages,PlanRow,AppEnv,DevicePrefs}.kt`.
- `ui/Reorderable.kt` is shared with Today: row heights are now keyed by item instead of position (they could go
  stale after a reorder of unequal rows) and the optional auto-scroll is only passed by Plan.
- `androidApp/build.gradle.kts`, `README.md`: `release-mappings/` is written only by
  `assembleRelease -PsaveReleaseMapping`, which refuses to replace a different mapping for the same version
  (run it here: refused, shipped 0.1.1 file byte-identical). **T-026 must use that flag** for the APK handed out.
- Tests: `PC`, `UI` (new). No `Tester*` file changed.

## How to run
```
bash scripts/gate.sh
./gradlew :shared:desktopTest --tests '*ProjectCommandsTest' --tests '*ProjectListUiTest'
./gradlew :androidApp:assembleRelease
python3 -I tools/check_release_dex.py androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/mapping/release/mapping.txt
```
Release APK 1,828,480 bytes (R8), check_release_dex 0 missing, signed with `planner.jks` (SHA-256 `2029dbde…`).
`versionName` 0.1.1 and `versionCode` 2 unchanged.

## Addressed from previous test report
- n/a (first round).

## Known limits / follow-ups
- Not run on a phone or emulator. Check on the device: long-press drag of a project (including to the screen edge),
  the arrow after killing the app, and Today's drag reorder (shared code).
- A project is dragged with its task list; folding lists first makes long moves quicker.
- Plan is no longer a lazy list. Fine for the size of the Asana import (25 projects, about 100 rows); a list many
  times larger would compose more slowly.
- At font scale above 1.3 a project's "+ Task" becomes a "+" icon so the name keeps its width.
- The device preference is in the app's SharedPreferences, so Android's auto-backup carries it to a new phone.
- With no trash screen until T-022 (D38), a deleted project cannot be restored in the app; the dialog says so.
- The existing **task** delete is unchanged: it still drops that task's minutes from stats, and its dialog says so.

## OPEN QUESTIONS
- Habits in a deleted project are trashed with it (and counted in the confirmation). Right, or should they stay as
  habits without a project?
- Logged time of a deleted single task or habit leaves the stats (0.1.x behaviour, kept); only project deletes keep
  it (D29). Should single deletes keep it too? The white paper's trash row can be read that way.
