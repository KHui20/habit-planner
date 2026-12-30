# T-029, T-030, T-031, T-032 — Dev handoff (round 1), update 0.2.1

Branch: `t-029-update-0.2.1` · Gate: red.
`scripts/gate.sh` stops at its first step: `coordination/BOARD.md` lists T-034 without a `### T-034` section (not mine to
edit). Its second step, `./gradlew check --rerun-tasks`, run directly: 792 tests, 3 failed, 4 skipped, no other failure.
The 3 are Tester tests that still expect list rows in Day view (below).

Paths below are under `shared/src/commonMain/kotlin/com/kyle/planner/` unless they start with another folder.
Version is 0.2.1, versionCode 4. No schema change, no new library.

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test |
|---|---|---|
| T-029: hidden project and collapsed task arrows point right, shown ones down; labels unchanged | `ui/PlannerIcons.kt:66`, `ui/ProjectSection.kt:108`, `ui/PlanScreen.kt:278` | `FoldArrowTest` |
| T-030: restore then Undo, and delete then Undo then Redo, keep the original date (trash order, 30-day purge) | `data/RowStates.kt:29-45,117`, `data/Replay.kt:159`, `data/TrashIndex.kt`, `data/TrashPurge.kt:76`, `data/repo/TrashRepo.kt:89`, `planning/PlanningStore.kt:129` | `DeletedSinceTest` (first two tests) |
| T-030: same for projects and everything deleted with them | same | `aProjectKeepsItsDateWithEverythingDeletedWithIt` |
| T-030: a later delete made by hand starts a new date | the mark counts only while it is newer than the `deleted` clock | `aDeleteMadeByHandAfterwardsStartsANewDate` |
| T-030: no schema change | none made | existing golden tests |
| T-031: a tap on a Missed row shows its date in List view; Back returns to today's list | `ui/Missed.kt:33,105`, `ui/TodayScreen.kt:102` | `CalendarUiTest.aTapOnAMissedTaskShowsItsDayWhereItCanBeTicked` (Back itself is not testable on desktop) |
| T-031: "Move to today" unchanged | `ui/Missed.kt:82` | `moveToTodayOnAMissedRowStillMovesTheTaskAndStaysOnToday` |
| T-032: one-column grid, hour lines from day start, all-day row, tap to add, long-press to move, bottom edge to resize, tap to open | `ui/DayGridView.kt:32`, `ui/WeekView.kt` (one-day mode of the same grid) | `DayViewUiTest`: `itIsOneColumn…`, `theHoursStartAtTheDayStart`, `aTapAddsALongPressMoves…` |
| T-032: tick box on every block and chip, 48 dp | `ui/WeekView.kt:423`, `ui/WeekGrid.kt:227` | `aTickBoxTicksAndUnticksThatDay…` |
| T-032: every List line is reachable | blocks, chips, ghost chips; today's Missed under the all-day lines (`ui/Missed.kt:53`) | `everyLineOfTheListIsInTheDayView`, `aMissedTaskIsTickedMovedOrOpened…` |
| T-032: header, arrows, Today, day menu stay; timer, tomorrow, row menu, cascade switch only in List; drags follow cascade | `ui/DayGridView.kt`, `DayBar` in `ui/TodayScreen.kt` | `itIsOneColumn…`, `aResizeFollowsTheDaysCascadeSetting` |
| T-032: 320 dp, large text, landscape | `ui/WeekView.kt:174` (all-day height) | `itStaysUsableOnSmallScreensOnItsSideAndWithLargeText` |

## T-030 design, and what it means for sync
- The trash date used to be the clock of the `deleted` field. Undo and Redo write new changes, so that clock moved.
- Undo and Redo now also write a mark, `deletedSince` (the HLC of the user's own delete), on each row they leave in or
  put back into the trash. It has no column, like the existing `undone` mark.
- Date = the mark if the mark is newer than `deleted`, else the `deleted` clock. A delete by hand is newer than any mark.
- No old HLC is rewritten. Each field is still last-writer-wins, so devices converge in either arrival order.
- I treated this as not a change of sync format: the change-log row has the same shape and only a new field name. A peer
  must keep unknown fields (ours does). Between receiving `deleted` and the mark, a peer can show the newer date briefly.
- "Deleted together" grouping still uses the real `deleted` clocks.
- Dates already moved by an Undo or Redo under 0.2.0 stay as they are; the original is not guessed.

## Files changed
Production
- `ui/PlannerIcons.kt`, `ui/ProjectSection.kt`, `ui/PlanScreen.kt` — fold arrow (T-029)
- `data/RowStates.kt`, `data/History.kt`, `data/Replay.kt`, `data/Writer.kt`, `data/TrashIndex.kt`,
  `data/TrashPurge.kt`, `data/repo/TrashRepo.kt`, `planning/PlanningStore.kt` — deletion date (T-030)
- `ui/Missed.kt` (new), `ui/TodayScreen.kt`, `ui/Tags.kt` — Missed rows (T-031)
- `ui/DayGridView.kt` (new), `ui/WeekView.kt`, `ui/WeekGrid.kt`, `ui/CalendarPane.kt`, `ui/CalendarScreen.kt`,
  `ui/CalendarTags.kt` — Day view (T-032)
- `AppInfo.kt`, `androidApp/build.gradle.kts`, `desktopApp/build.gradle.kts` — 0.2.1 / 4

Tests
- `shared/src/commonTest/.../ui/FoldArrowTest.kt` (new), `shared/src/desktopTest/.../data/DeletedSinceTest.kt` (new),
  `shared/src/desktopTest/.../ui/CalendarUiTest.kt` (updated for the new Day view; `DayViewUiTest` added)

## For the tester
These fail only because Day view is no longer the list. Not edited. Each needs the old tag changed:
| Test | Line | Old expectation | New tag |
|---|---|---|---|
| `TesterCalendarUiTest.heavyBrowsingOfAllViewsLeavesTheDatabaseFilesByteIdentical` | 459 | `RowTags.row("run")` | `CalendarTags.block("run", d(-3))` |
| same | 476 | `RowTags.row("rent")` | `CalendarTags.block("rent", NOW)` |
| `TesterCalendarUiTest.otherLandscapeSizesKeepTargetsAndDragging` | 1167 | `RowTags.row("mail")` (the one at 1169 is List, keep) | `CalendarTags.allDayChip("mail", NOW)` |
| `TesterTrashUiTest.withTheSwitchesOffNothingDeletedOrMovedIsNamedAnywhere` | 110 | `RowTags.row(live)` | wait for `CalendarTags.WEEK_GRID`; also assert no `ghostChip(moved, THU)` |

I ran temporary copies of the three with just those changes (then removed them): all passed, including the later
checks the failures were hiding. No Tester test failed on arrow direction or deletion date.

## Phone test steps
Install 0.2.1 over 0.2.0 (do not uninstall). Your items, ticks and history should be as before.
1. Plan: hide a project and close a task's subtasks. Both arrows point right. Open them: they point down.
2. Plan: make tasks A and B. Delete A, then delete B. In Deleted, B is above A. Restore A, then tap Undo.
   A is back in Deleted and still below B.
3. Add a task for yesterday and leave it unticked. Today, List: tap it under Missed (not the button). Yesterday's list
   shows. Tick it, press the phone's Back: today's list shows.
4. Calendar, Day: you see hour lines, an all-day row and tick boxes. Tick and untick a timed block and an all-day line.
5. Tap an empty time: the add box opens with that time. Long-press a block and drag it. Drag its bottom edge. Tap it to
   open it, then Back.
6. Today in Day view: Missed tasks are under the all-day lines (scroll that area). Tick one; use "Move to today" on
   another.
7. Turn the phone on its side, then set the phone's font size to the largest. Arrows, tick boxes, "+" and the grid
   should still work.
8. Switch to List: timer, move to tomorrow, row menu and cascade switch are there.

## How to run
```
bash scripts/gate.sh
./gradlew :desktopApp:run
./gradlew :androidApp:assembleRelease
```

## Addressed from previous test report
- None (round 1).

## Known limits / follow-ups
- On its side the all-day row shows one line at a time and scrolls, as Week view does; Missed is inside that row, so it
  is cramped there.
- Day view shows what Week view shows on a line: no running-timer sign, project, subtask count or "+1 day" label. A
  line pushed past midnight sits below 24:00.
- An empty day is an empty grid: the "Nothing planned" and first-launch hints are in List view only.
- The "+" button in Day view is now labelled "Add on <date>", as elsewhere in the calendar.
- Release APK built and checked here: versionCode 4, signer SHA-256 2029dbde…acae74, dex check 0 missing. The mapping
  was not saved (`-PsaveReleaseMapping` not used).

## OPEN QUESTIONS
- None for Kyle.
