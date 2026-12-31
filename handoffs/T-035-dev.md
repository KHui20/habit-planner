# T-035 — Dev handoff (round 3)

Branch: `t-035-series-delete` · Gate: **red** on one Tester test (see "The random model" below). 920 desktop tests, 1 failed,
4 skipped; 187 Android host tests, 0 failed; every other `check` task passes (run again with `--continue`). Release
APK built: dex check 0 missing, signer `2029dbde…ae74`, version 0.3.0 / versionCode 5.

## How a delete is recorded and reversed (no schema change)
A deleted day keeps its occurrence row with `moved_to` = its own date, a value no move writes. Status, ticks, times
and sort key stay, so Undo, Redo and Restore give back exactly what was there. Two kinds of entry in
`field_clock`/`change_log` (not columns) say what happened:
- `removed`, on the day: when it was deleted, whether there was a stored line before, and which "This and following"
  took it (the day it was chosen on).
- `following:<id>`, on the item (new in round 3): one record per "This and following", with the schedules it ended.
  It stays until Restore or Undo reverses that delete. Later deletes, moves and add-backs do not touch it. "Once"
  or a new repeat over it marks it as ended.

Restore reads only that record, so what it gives back no longer depends on what happened to the series since. Undo
and Redo put both entries back with the rows. No release has shipped these entries (phones have 0.2.1), so their
format changed freely; a database written by a round-1 or round-2 test build does not offer its old Restores.
0.2.1 opening a 0.3.0 database would show a deleted line again (no crash).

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
| Restore for 30 days under "Show deleted" on that day; series resumes | planning/SeriesCuts.kt, planning/SeriesService.kt (`restore`), planning/RemovedLines.kt, ui/TrashRows.kt:88 | S.thisOneIsRestored…, S.restoreOfThisAndFollowing…, U.theRowMenu…, SeriesRestoreTest |
| D72: the item added to the day again does not end Restore | planning/SeriesCuts.kt (`stopped`), planning/PlanningStore.kt (`loadDeleted`), planning/CalendarRange.kt (`DeletedRows.stopped`) | SeriesAddBackTest (all) |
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
13. New daily task. "This and following" today. Plan, the task, "Today"; tick it on the Today tab. With "Show
    deleted" on, today lists it and also has it under "Deleted". Press Restore: one line today, still ticked, and it
    is on every later day.
14. New daily task. "This and following" three days ahead, then on today; Plan, "Today". Restore on the day three
    ahead: the repeat runs from there. Then Restore on today: it runs on every day.
15. New daily task. "This and following" from tomorrow; ⋮ "Move to date…" today's line to three days ahead; Restore
    on tomorrow; on today press "Undo move": the day three ahead shows an ordinary open line, not "Skipped".
16. New daily subtask. "This one" today; tick its box on the parent's page and read the message; tap its name,
    "Add to today", Back, tick.

## Addressed from previous test report
Paths under `shared/src/commonMain/kotlin/com/kyle/planner/`. New developer tests: `planning/SeriesAddBackTest`.

Common cause of R1–R3: Restore worked out what was still standing from shared, changing state (where each schedule
ends now, one mark per day). Each "This and following" now has its own record (above).

- **R1. A later delete stopped bringing the repeat back after an add-back.** The record is on the item, so adding to
  the day cannot take it away (planning/SeriesCuts.kt, `reverse`). The chain and re-pointing logic is gone.
- **R2. "Undo move" marked a day Skipped.** "Undo move" now leaves the new day as it was before the move: the line
  under it, or nothing, so a repeat that is back shows its open line (planning/Planning.kt, `applyUndo`).
- **R3. A day deleted on its own came back with another delete.** The note of what a move wrote over now holds that
  delete's mark, and "Undo move" puts both back (data/RemovalJson.kt, `CoveredLine`).
- **D72 (replaces "adding it back ends Restore").** Restore stays on the chosen day for 30 days, for top-level items
  and subtasks, however the item came back ("Today", "Add to today", "Copy to…", a move onto the day; the tests use add
  to day and move). The added
  line keeps its ticks and logged time, no second line appears, and every later day returns. Also tested: the added
  line moved away or removed before Restore, and Undo/Redo around the Restore.
- **Found while checking, fixed:** a day restored while its repeat was cut off could take the item's newest name or
  notes if an earlier change had been undone (planning/RemovedLines.kt, `valuesAt`; planning/SeriesCuts.kt).

### The random model
`TesterSeriesModelTest` is red on one of its three modes, seeds 34 and 251. It still expects the R1 defect (its
line `val blocked = …`, under the comment "REPORTED"), which the R1 test forbids. The developer may not edit it.
With only that line set to `false`, all three modes pass 300 seeds x 70 steps.

A temporary copy with the three cases included (R1, R2, R3 exclusions removed) and D72 added to the model (Restore
offered and pressed on added-back days) passed all 300 seeds in all three modes. At 600 seeds per mode one seed
fails (moves mode, 350): see the last known limit. The copy was removed afterwards.

## Known limits / follow-ups
- A subtask that was deleted from the day shown cannot be ticked from the parent's page for that day (message
  above). After "This and following" that includes today; "Add to today" then tick.
- A deleted day that is not restored stays in the database until the item itself is erased; only Restore expires.
- "Delete…" on a day the item is not on (item page opened from Plan) with "This one" says there is nothing to delete.
- Restore text on a calendar ghost says "was deleted from this day" also after the item was added back to it, and
  mentions later days also when only that day will come back (after a new repeat).
- Setting a new Repeat from the chosen day or earlier replaces the stopped one: its Restore is no longer offered,
  even if the new repeat is later set to "Once". (Adding the item back is not affected.)
- If the move went onto a deleted day and that delete was restored since, "Undo move" puts the day back as deleted,
  with its own Restore. Unchanged; the Tester's model expects it.
- "This and following" chosen on a day already deleted with "This one" takes that day over: its Restore brings the
  day back too. Unchanged; the Tester's model expects it.
- A day deleted with "This one" and restored while the repeat is cut off keeps its own values, but what it took from
  the item still follows the item. After a later move it can show the target day's name or notes (model seed 350).
  As in round 2.

## OPEN QUESTIONS
- Is it fine that a task set back to "Once" now shows in Plan again?
- Ticking a subtask on a day it was deleted from is refused with a message. Should the tick bring the day back instead?
