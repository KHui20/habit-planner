# T-027: phone checklist for 0.2.0

**Install over 0.1.1. Do not uninstall the app or clear its data, even if the install is refused or an error screen appears.** Send me the message instead.

Before installing, screenshot Today, Plan and Stats in 0.1.1. You compare against these in step 1.

About 30 minutes, including waits and one restart.

| # | Do this | You should see | Result |
|---|---|---|---|
| 1 | Install `Planner-0.2.0.apk` and open it. Check Today, Plan, Stats and Settings against your screenshots. | No crash; Settings shows **Planner 0.2.0**; all tasks, habits, ticks and projects are there. Minutes from tasks you deleted earlier reappear in Stats (intended). | ☐ |
| 2 | If a "Reminders may be late" box appears, tap **Open settings** and allow **Alarms & reminders**. Close and reopen the app. | The box does not return; Settings › Reminders shows **Exact alarms: On**. | ☐ |
| 3 | Add a task starting in 4 min, open it, **Reminder → At start**, allow notifications, lock the phone. | It rings at the start time; tapping it opens the app. | ☐ |
| 4 | Add a task starting in 10 min, reminder **5 min before**. Restart the phone, unlock it, leave the app closed. | It rings 5 min before the start. | ☐ |
| 5 | Add a task starting in 4 min, **At start**, then tick it at once. | Nothing rings. | ☐ |
| 6 | Today → **Calendar**. Open Month, Week and Day; tap a past date and add a task; in Week view long-press a block and drag it to another day; tap **Undo**. | The date opens; the block moves and then returns. | ☐ |
| 7 | **Plan**: drag a project to a new place, tap its arrow, rename it. Close and reopen the app. | Order, hidden list and new name are kept. | ☐ |
| 8 | Save `planner-import-test.json` to the phone. **Settings → Import projects**, choose it, confirm. Import it a second time. | A preview before anything changes; project "Import test" with a task and a subtask; the second import adds nothing. | ☐ |
| 9 | Delete the "Import test" project. Turn on **Show deleted** and **Restore** it, then delete it again. | It returns with its task and subtask. | ☐ |
| 10 | Move a task to another date. Toggle **Show moved**. | The "Moved to …" row is hidden until the toggle is on. | ☐ |
| 11 | **Settings → Export time log → Export**, send it to Drive or your email, open it. | One row per time entry. Hand-logged rows say `yes` under manual and have empty start and end. | ☐ |
| 12 | Add a task, tap **Undo**, then **Redo**. Tick it, move it to tomorrow, **Undo**. | It goes and returns; after the last Undo it is on today, still ticked. | ☐ |
| 13 | Open a task with a subtask, open the subtask, type a new title and tap **Back** at once. | Only the subtask is renamed. | ☐ |
| 14 | Turn the phone on its side in Calendar, and switch on dark mode. | Nothing is unreadable or missing. | ☐ |
| 15 | Phone **Settings → Apps → Planner → Force stop**, reopen. | Everything is still there; Undo and Redo are greyed. | ☐ |

If the app crashes, install `Planner-0.2.0-fallback-debug.apk` over it (same key, no uninstall) and tell me the step, what you saw, your phone model and Android version.

With your results, tell me:

1. Your Android version. On Android 8–11, Back on the first screen clears Undo history; on 12+ it does not.
2. Restoring a deleted item and then tapping Undo restarts its 30-day countdown. Keep that, or keep the original deletion date?
