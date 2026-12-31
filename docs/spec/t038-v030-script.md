# T-038: phone checklist for 0.3.0

**Install `Planner-0.3.0.apk` over 0.2.1. Do not uninstall the app or clear its data, even if the install is refused or an error screen appears.** Send me the message instead.

This version upgrades your database (schema v4). The app backs it up first. Before installing, screenshot Today, Plan, Stats and two or three past ticked days.

Use new test tasks, not your real ones. "Repeat: Daily" unless a step says otherwise.

## A. Your data (do first)

| # | Do this | You should see | Result |
|---|---|---|---|
| 1 | Install, open, compare with your screenshots. | Settings shows **Planner 0.3.0**; tasks, ticks, projects, reminders and Stats totals unchanged. | ☐ |

## B. Delete on a repeating task

| # | Do this | You should see | Result |
|---|---|---|---|
| 2 | New task "Read", 09:00. Tick it three days ahead. On today: ⋮ → **Delete…** → **This one**. | Only today's line goes; the tick three days ahead stays. | ☐ |
| 3 | Tap **Undo**, then **Redo**, then **Undo**. | Back, gone, back. | ☐ |
| 4 | Today: **Delete…** → **This and following**. | A count of ticked days. Today and later are empty; earlier days unchanged; "Read" is in Plan with no repeat. | ☐ |
| 5 | Plan → "Read" → **Today**. Tick it. Turn on **Settings → Show deleted**, then press **Restore** on today. | One line today, still ticked. Every later day is back, the tick included. | ☐ |
| 6 | **Delete…** → **All in series**, then Restore it. | Gone from every day, then back. | ☐ |
| 7 | Start the timer on a repeating task, then **Delete…** → **This one**. | The timer stops and its notification clears. | ☐ |

## C. The edit pop-up

| # | Do this | You should see | Result |
|---|---|---|---|
| 8 | New task "Walk", 09:00. Today: ⋮ → **Edit time…** → 07:00 → Save → **This one** → Apply. | Only today is 07:00. | ☐ |
| 9 | **Undo**, edit again, choose **This and following**. | Yesterday 09:00; today and tomorrow 07:00. | ☐ |
| 10 | **Calendar → Day**: drag the block, then press **Cancel**. | It goes back. | ☐ |
| 11 | Open "Walk", change its name, press Back → **This and following**. | Earlier days keep the old name; Plan shows the new one. | ☐ |
| 12 | Set a reminder for a few minutes ahead, **This one**; lock the phone. | It rings today only. | ☐ |
| 13 | Change **Repeat**. | Only **This and following** and **All in series** are offered. | ☐ |
| 14 | Type in the notes of "Walk", turn the phone twice, press Back, turn again, **Apply**. | The text and the question survive each turn. | ☐ |
| 15 | On a task without a repeat, change the time and name. | No pop-up. | ☐ |

## Known limits
- Swiping the app away before answering the pop-up discards the typed name or notes.
- The time, reminder, target and repeat pop-ups close if you turn the phone; nothing changes.
- After you add a task back to a deleted day, Calendar's greyed line still says it was deleted.
- A new Repeat set from that day replaces the deleted one, so Restore is no longer offered.

## Tell me
- Is it fine that a task set back to **Once** now shows in Plan again?
- Your Android version.
