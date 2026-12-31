# T-035 — Dev handoff (round 1)

Branch: `t-035-series-delete` · Gate: run once at the end with T-036 (result in handoffs/T-036-dev.md)

## How a deleted day is stored (no schema change)
A deleted day keeps its occurrence row with `moved_to` = its own date, a value no move writes. Status, ticks, times
and sort key stay, so Undo, Redo and Restore give back exactly what was there. A `removed` entry in
`field_clock`/`change_log` (not a column) records when it was deleted, whether there was a stored line before, and,
for "This and following", the schedules it ended. 0.2.1 opening this database would show such a line again (no crash).

## Acceptance criteria → implementation
Paths are under `shared/src/commonMain/kotlin/com/kyle/planner/`. Tests: `S` = SeriesServiceTest, `R` =
SeriesImportReminderTest, `U` = SeriesUiTest.

| Criterion | Where (file:line) | Unit test |
|---|---|---|
| "Delete…" on the List row and item page asks which days | ui/DayRow.kt:255, ui/ItemDetailScreen.kt:151, ui/SeriesDialogs.kt:63 and :115 | U.theRowMenu…, U.theItemPageAsksToo, U.theDialogStaysUsable… |
| This one: line leaves List, Calendar, Missed, reminders; not Skipped; streaks and completion | planning/Entries.kt:18, planning/Stats.kt:91, planning/Reminders.kt:171 | S.thisOneTakesOnly…, S.aDeletedDayNeither…, S.aDeletedDayLowers…, R.theAlarms… |
| This and following: D and later go, ticked too; confirmation says how many; repeat ends | planning/SeriesService.kt:64, planning/Series.kt:27, ui/model/TrashMessages.kt | S.thisAndFollowingTakes…, U.thisAndFollowing… |
| Item stays in Plan without a repeat | planning/Backlog.kt:46, ui/PlanListState.kt | S.thisAndFollowingTakes…, U.thisAndFollowing… |
| All in series as before | ui/SeriesDialogs.kt:115 (items.delete) | U.theItemPageAsksToo |
| Undo and Redo exact | one write per choice | S.undoAndRedoOfThisOne…, S.undoAndRedoOfThisAndFollowing…, S.undoOfATick… |
| Restore for 30 days under "Show deleted" on that day; series resumes | planning/RemovedLines.kt, planning/SeriesService.kt:97, ui/TrashRows.kt:88 | S.thisOneIsRestored…, S.restoreOfThisAndFollowing…, U.theRowMenu… |
| Logged time stays; running timer stops | planning/SeriesService.kt (stopTimers) | S.theRunningTimer… |
| No repeat: as before; first two choices leave subtasks | ui/DayRow.kt:255 | U.cancelChangesNothing… |
| Copy day/week, moved lines, import, purge | planning/DayEdits.kt:138, importing/ImportService.kt:81 | S.copyDayAndWeek…, S.movedLines…, S.aLineMovedOnto…, R.anImport…, S.theTrashAndItsPurge… |

## Choices the criteria do not settle
- The dialog follows the mock-up: radio rows, "This one" preselected, then Delete. "All in series" needs no second
  confirmation, since the dialog already says the item goes to the trash. It can be undone.
- "This one" and "This and following" are refused on a "Moved to" line (undo the move first). "This and following"
  from an earlier day leaves "Moved to" lines as they are.
- "Copy to…" or "add to today" of that one item puts a deleted day back. Copy day and Copy week leave it deleted.
- Undo move never brings back a line deleted on the new day. A move onto a deleted day shows the moved line; undoing
  that move leaves the day deleted again, restorable as before.
- Times per week: a week cannot ask for more days than are left after deleted ones (only matters for high targets).
- A repeat set again after "This and following" shows from its first day. Days that had been ticked or skipped stay
  deleted and are restored one by one; the old series is then not resumed over the new rule.
- Behaviour change: a task whose repeat is set to "Once" is now listed in the Plan tab again (it was hidden before),
  unless it has a line after the last day of the old repeat.

## Files changed
- `data/RemovalJson.kt`, `data/OccurrenceWrites.kt`, `data/Writer.kt` — the marks
- `domain/Occurrence.kt`, `planning/PlanningData.kt`, `planning/Entries.kt`, `db/Occurrence.sq` (two queries, no
  table change) — a deleted day is no line
- `planning/Series.kt` (split at a date, scopes), `planning/SeriesService.kt`, `planning/RemovedLines.kt`
- `planning/{Backlog,CalendarRange,DayEdits,DayLine,DayPlanner,DayService,Planning,PlanningStore,Reminders,Stats}.kt`
- `ui/SeriesDialogs.kt` (reusable which-days dialog) and the entry points, "Show deleted" rows, Plan rows
- `importing/ImportService.kt`; version 0.3.0 / versionCode 5
- T-035 also changed two queries that `QueriesFromApkTest` compares with the 0.1.0 APK; the test was updated in the
  T-036 commits

## How to run
```
bash scripts/gate.sh
./gradlew :desktopApp:run
./gradlew :androidApp:assembleRelease
```

## Phone steps (0.3.0 over 0.2.1)
Install over the old app, do not uninstall. Check that your items and ticks are still there.
1. Add a task "Test read", Repeat: Daily, time 09:00. Tick tomorrow's line.
2. Today, ⋮ on "Test read", "Delete…". The box says "Repeats daily", with "This one" selected. Press Delete. Today's
   line is gone, tomorrow's is still ticked. Calendar shows none today.
3. Press Undo (top bar): the line is back. Press Redo: gone again.
4. Settings, turn on "Show deleted". Today shows "Test read" under "Deleted". Press Restore.
5. Go two days ahead, "Delete…", "This and following". That day and later are empty, earlier days unchanged, and
   "Test read" is in Plan with no repeat.
6. On that same day, "Show deleted", Restore. The daily repeat is back.
7. "Delete…" again on today, "All in series". It is gone from every day; Restore it from "Show deleted".
8. Start the timer on a repeating item, then delete "This one": the timer stops and its notification clears.
9. A task without a repeat still shows "Remove from day".

## Addressed from previous test report
- none

## Known limits / follow-ups
- A deleted day that is not restored stays in the database until the item itself is erased; only Restore expires.
- "Delete…" on a day the item is not on (item page opened from Plan) with "This one" says there is nothing to delete.
- Restore text on a calendar ghost mentions later days also when only that day will come back (after a new repeat).

## OPEN QUESTIONS
- Is it fine that a task set back to "Once" now shows in Plan again?
