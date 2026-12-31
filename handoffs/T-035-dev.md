# T-035 — Dev handoff (round 2)

Branch: `t-035-series-delete` · Gate: green, run once for T-035 and T-036 (details in handoffs/T-036-dev.md)

## How a deleted day is stored (no schema change)
A deleted day keeps its occurrence row with `moved_to` = its own date, a value no move writes. Status, ticks, times
and sort key stay, so Undo, Redo and Restore give back exactly what was there. A `removed` entry in
`field_clock`/`change_log` (not a column) records when it was deleted, whether there was a stored line before, and,
for "This and following", the schedules it ended. Undo and Redo put that entry back with the rows. 0.2.1 opening this database would show such a line again (no crash).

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
10. New repeating task. Tick a day three days ahead. On today, "Delete…", "This and following"; Restore. "Delete…",
    "This one"; press Undo twice. Restore on today: every later day is back, the tick included.
11. Give a task a daily repeating subtask. Tick it yesterday and today, delete yesterday with "This one", then untick
    the subtask's box on the parent's page. Today is unticked; yesterday stays deleted.
12. "This and following" seven days ahead, then "This and following" three days ahead. Restore the later one first,
    then the earlier: the repeat runs on every day.

## Addressed from previous test report
Paths under `shared/src/commonMain/kotlin/com/kyle/planner/`. New developer tests: `planning/SeriesRestoreTest`.

1. **Undo did not revert the `removed` mark.** Marks are no columns, so the undo history did not hold them. It now
   records each mark a change writes (`removed`, and the move's `covered`, which had the same hole) and Undo and Redo
   put it back (data/History.kt, data/RowStates.kt, data/Writer.kt, data/Replay.kt). A mark that is put back carries
   the date of the original delete (`since`), so the 30 days do not restart.
2. **Unticking a repeating subtask revived deleted days.** `setDoneLines` now leaves deleted days out, and
   `DayEdits.status` refuses any tick or skip on a deleted day, so no other caller can write over one.
3. **Two "following" deletes restored in the other order.** A delete cut again by a later one still counts as intact
   (planning/SeriesCuts.kt). Restoring it brings back its own days in a second period, and the days between stay
   deleted until their own Restore. Tested in all six orders of three deletes, with Undo and Redo. A repeat set since
   still takes the old one's place.
4. **Restored single day showed a later name.** With no period left over the day, Restore writes the values of the
   period it was in onto the day (planning/SeriesService.kt, `RemovedLines.valuesAt`).

### Every writer of day rows, checked for writing over or reviving a deleted day
| Writer | Deleted day |
|---|---|
| Tick, untick, skip (`DayService.setStatus`: List, Calendar, row menu, subtask box) | **fixed**: refused; the subtask box shows "This was deleted from this day. Add it to the day again to tick it" |
| Subtask untick across all done days (`setDoneLines`) | **fixed**: deleted days are not in the list |
| Edit time, drag, resize, reorder, cascade (`TimelineService`, `Timeline`) | only lines that are shown |
| Scoped changes (`SeriesEditService.change`, `SeriesEdits`) | deleted lines skipped; "This one" needs a shown line |
| New Repeat (`setRule`: drops old-rule lines; `reopenCut`) | dropped lines exclude deleted ones; reopening days taken by "following" is the existing, intended rule |
| Import (ticks, names, notes) | ticks skip deleted days; a new name or notes clears day values but leaves the day deleted |
| Copy day / week, "Remove from day" | leave it alone |
| "Add to day", "Copy to..." of that item, a move onto the day | bring the day back on purpose, as before; Undo move puts the delete back |
| Undo move | refused if the line was deleted on the new day |
| Undo / Redo, Restore, the deletes themselves | by design |
| Timer, "Log time" | write time entries only, never the day row |

## Known limits / follow-ups
- A subtask that was deleted from the day shown cannot be ticked from the parent's page for that day (message
  above). After "This and following" that includes today; "Add to today" then tick.
- A deleted day that is not restored stays in the database until the item itself is erased; only Restore expires.
- "Delete…" on a day the item is not on (item page opened from Plan) with "This one" says there is nothing to delete.
- Restore text on a calendar ghost mentions later days also when only that day will come back (after a new repeat).

## OPEN QUESTIONS
- Is it fine that a task set back to "Once" now shows in Plan again?
- Ticking a subtask on a day it was deleted from is refused with a message. Should the tick bring the day back instead?
