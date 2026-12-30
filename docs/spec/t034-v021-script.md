# T-034: phone checklist for 0.2.1

**Install `Planner-0.2.1.apk` over 0.2.0. Do not uninstall the app or clear its data, even if the install is refused or an error screen appears.** Send me the message instead.

Before installing, screenshot Today, Plan and Stats. You compare against these in step 1.

## A. What changed in 0.2.1 (about 10 minutes)

| # | Do this | You should see | Result |
|---|---|---|---|
| 1 | Install and open. Check Today, Plan, Stats and Settings against your screenshots. | No crash; Settings shows **Planner 0.2.1**; all tasks, habits, ticks and projects are there. | ☐ |
| 2 | **Plan**: hide a project and close a task's subtasks, then open both. | Hidden: arrows point right. Shown: arrows point down. | ☐ |
| 3 | Make tasks A and B. Delete A, then B. Turn on **Show deleted**. Restore A, then tap **Undo**. | B is listed above A, both before the restore and after the Undo. | ☐ |
| 4 | Add a task for yesterday and leave it unticked. On Today (List), tap the task under **Missed** (not the button). Tick it, then press the phone's **Back**. | Yesterday's list opens; Back returns to today. | ☐ |
| 5 | **Calendar → Day**. Tick and untick a timed block and an all-day item. | An hour grid, an all-day row and a tick box on each item. | ☐ |
| 6 | Tap an empty time. Long-press a block and drag it, drag its bottom edge, tap it, then press Back. Tap **Undo** twice. | The add box opens with that time; the block moves and resizes; its page opens; Undo restores it. | ☐ |
| 7 | With Missed tasks present, open today in Day view and scroll the all-day area. Tick one; use **Move to today** on another. | Both work. | ☐ |
| 8 | Turn the phone on its side, then set the largest font size. | Arrows, tick boxes, "+" and the grid still work. | ☐ |

In Day view, an empty day is a blank grid and a running timer is not shown; both are in List view.

## B. Version 0.2 checks you have not reported yet (skip any already done)

| # | Do this | You should see | Result |
|---|---|---|---|
| 9 | Add a task starting in 4 min, open it, **Reminder → At start**, lock the phone. | It rings at the start time; tapping it opens the app. | ☐ |
| 10 | Add a task starting in 10 min, reminder **5 min before**. Restart the phone, unlock it, leave the app closed. | It rings 5 min before the start. | ☐ |
| 11 | Add a task starting in 4 min, **At start**, then tick it at once. | Nothing rings. | ☐ |
| 12 | Save `planner-import-test.json` to the phone. **Settings → Import projects**, choose it, confirm. Import it again. | A preview first; project "Import test" with a task and a subtask; the second import adds nothing. | ☐ |
| 13 | Delete the "Import test" project. Turn on **Show deleted**, **Restore** it, delete it again. | It returns with its task and subtask. | ☐ |
| 14 | Move a task to another date. Toggle **Show moved**. | The "Moved to …" row shows only with the toggle on. | ☐ |
| 15 | **Settings → Export time log → Export**, send it to Drive or your email, open it. | One row per time entry. Hand-logged rows say `yes` under manual and have empty start and end. | ☐ |
| 16 | Add a task, **Undo**, **Redo**. Tick it, move it to tomorrow, **Undo**. | It goes and returns; after the last Undo it is on today, still ticked. | ☐ |
| 17 | Open a task's subtask, type a new title and press **Back** at once. | Only the subtask is renamed. | ☐ |
| 18 | Switch on dark mode and look at each screen. | Nothing is unreadable. | ☐ |
| 19 | Phone **Settings → Apps → Planner → Force stop**, reopen. | Everything is still there; Undo and Redo are greyed. | ☐ |

If the app crashes, install `Planner-0.2.1-fallback-debug.apk` over it (same key, no uninstall) and tell me the step, what you saw, your phone model and Android version.

With your results, tell me your Android version: on Android 8–11, Back on the first screen clears Undo history; on 12+ it does not.
