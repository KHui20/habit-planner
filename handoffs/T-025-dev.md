# T-025 — Dev handoff (round 1)

Branch: `t-025-undo` · Gate: green (`bash scripts/gate.sh`; 726 desktop tests with 4 skipped, 185 Android host tests, 0 failures)
Release build and `tools/check_release_dex.py`: pass, signed with `planner.jks`. No version, schema or dependency change.

## How it works (one mechanism)
Every user change already goes through `Writer.write`. That one method now notes each row before its first write and
after the transaction (`Recorder`), and keeps the difference as one step in memory (`UndoHistory`). Undo and redo
replay a step as ordinary changes in one transaction (`Replay`). There is no per-command inverse code, so a new
command is covered without extra work. `Writer.transact`, `applyRemote` and migrations are not recorded and do not
clear redo.

Paths below are under `shared/src/commonMain/kotlin/com/kyle/planner/` unless they start with a module name.
Tests are in `shared/src/desktopTest/kotlin/com/kyle/planner/`: HT = `data/HistoryTest.kt`, UT = `ui/HistoryUiTest.kt`.

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test |
|---|---|---|
| Top bar undo/redo on mobile | `ui/UndoRedo.kt:74`; Today and Calendar `ui/TodayScreen.kt:111`; Plan `ui/PlanScreen.kt:142`; Stats `ui/StatsScreen.kt:81`; Settings `ui/SettingsScreen.kt:62`; item page `ui/ItemDetailScreen.kt:93` | UT:33, UT:46, UT:112 |
| Every user change (list below) | `data/Writer.kt:87` | HT:48 to HT:303 |
| Two writes of one action are one step | `data/Writer.kt:100`; `ui/model/Commands.kt:27`, `:54`; `ui/ItemDetailSections.kt:154`; `ui/ItemDetailScreen.kt:206` | HT:48, HT:77, UT:89 |
| Session only, cleared on close | `data/History.kt:149` (memory only); `androidApp/.../MainActivity.kt:19`; `androidApp/.../Env.kt:31` | HT:511 (close itself needs a device) |
| Capped at 50 | `data/History.kt:12`, `:164` | HT:393 |
| A new change clears redo | `data/History.kt:164` | HT:377 |
| One atomic write through the change log | `data/Writer.kt:111`; `data/Replay.kt:38` | HT:406, HT:445, HT:461 |
| Identical state, incl. cascade move and import | `data/Replay.kt`; `data/RowStates.kt` | HT:98, HT:285, HT:317, HT:340 (snapshot compare) |
| Refuse if a row changed underneath | `data/Replay.kt:48`, `:119` | HT:421, HT:445, HT:461, HT:474 |
| Same side effects as a normal change | ordinary writes, same table listeners (`data/Writer.kt:192`) | HT:547 (alarms), UT:46 (screen) |
| Automatic writes stay out of history | `data/Writer.kt:189` | HT:421 |
| Large import does not blow up memory | `data/History.kt:104` (a new row keeps a hash, not its text) | HT:317 (3,000 tasks) |

## Write paths: what is undoable
All of these are user changes and all are undoable.

- Add a task or habit (quick add, calendar add, Plan), add a subtask, new project.
- Edit title and notes (the autosaves of one visit to the field are one step), priority, due date, default time,
  length, target, reminder, repeat rule.
- Tick, untick, skip, unskip, subtask tick.
- Add to a day, pick from Plan, remove from a day.
- Move / snooze / "Move to today" / calendar drag to another day, and Undo move (itself a change).
- Set time, resize, drag to reorder, cascade switch.
- Copy an item, a day, a week.
- Timer start and stop. Undoing a stop makes the timer run again from its original start. Undoing a start removes
  the entry, and any timer that start had stopped runs again.
- Log time by hand.
- Project rename, colour, notes, reorder, delete. (There is no archive control in the app.)
- Delete and restore from trash. Import.
- Settings that are stored data: day start, cascade default, time zone.

Not undoable, on purpose:

- Device preferences (show deleted, show moved, folded projects, exact-alarm prompt seen, selected tab and view).
  They are not data.
- Export. It only reads.
- The 30-day purge at app start and database migration. They are not user changes.

## "Identical state"
Every user-visible row and field returns. The change log and clocks only move forward. Three details:

- An undone add stays in the database as a deleted row marked `undone` (a `field_clock` entry, no schema change), so it
  appears nowhere, including "Show deleted" and import matching. The 30-day purge erases it.
- An undone "cascade switch for a day" that had never been set uses the same mark, so the day follows the default again.
- Undoing a restore (or redoing a delete) keeps the trash grouping but gives the delete a new time, so "deleted on" and
  the 30-day countdown start again.

## Files changed
- `data/History.kt` (new): the two stacks, the step format, the cap.
- `data/RowStates.kt` (new): rows as the user sees them, the recorder, the `undone` mark.
- `data/Replay.kt` (new): checks then writes one step.
- `data/Writer.kt`: records `write`, adds `asOneStep`, `undo`, `redo`, `mark`.
- `data/repo/TrashRepo.kt`, `importing/ImportService.kt`, `planning/PlanningStore.kt`: ignore undone rows.
- `sqldelight/.../FieldClock.sq`: one read-only query (no schema change).
- `ui/UndoRedo.kt` (new), `ui/App.kt`, `ui/PlannerIcons.kt`, `ui/Tags.kt`, `ui/model/Messages.kt`, `ui/Components.kt`: buttons
  and messages.
- `ui/TodayScreen.kt`, `ui/PlanScreen.kt`, `ui/StatsScreen.kt`, `ui/SettingsScreen.kt`, `ui/ItemDetailScreen.kt`: buttons.
- `ui/CalendarScreen.kt`: the List/Calendar switch row is 28 dp wider and the view switch 24 dp narrower (phone on its side).
- `ui/ItemDetailScreen.kt`: the text fields save before an undo, and show the stored text after one.
- `ui/model/Commands.kt`, `ui/ItemDetailSections.kt`: group two-write actions.
- `androidApp/.../MainActivity.kt`, `Env.kt`: clear history when the app is closed.
- Tests (new): `data/HistoryTest.kt`, `data/Undoable.kt`, `ui/HistoryUiTest.kt`. No `Tester*` file changed.

## How to run
```
bash scripts/gate.sh
```

## Phone test steps
1. Open the app. Both arrows (top right) are greyed.
2. Add a task. Tap Undo: it goes. Tap Redo: it comes back.
3. Tick it, move it to tomorrow, then tap Undo: it is back on today and still ticked.
4. Delete an item from its page, tap Undo: it is back.
5. Add an item, tap Undo, open Plan, "Show deleted": the item is not listed.
6. On an item's page change the title and tap Undo at once: the old title shows.
7. Import a file, tap Undo once: every imported row goes. Tap Redo: they return.
8. Turn the phone on its side in Calendar: one button opens Undo and Redo.
9. Rotate: the arrows stay active. Swipe the app away from recents and reopen: both are greyed.

## Known limits / follow-ups
- Android keeps the app alive after Back or Home from the first screen (Android 12+), so history stays until the app is
  swiped away or the system ends it. Not checked on a device (no emulator).
- A refused step (something outside the history changed its rows) empties that whole stack and says so.
- The desktop build shows the same buttons (shared screens).
- Recording added under 10% to a 6,000-task import on this machine; undoing that import took about 3 s.
- The calendar's "Undo" snackbar after a move still runs Undo move, which is itself a step in the history.

## OPEN QUESTIONS
- Timer start and stop are undoable, like every other change. Undoing a stop restarts the timer and counts the time in
  between. Keep, or leave timers out of undo?
