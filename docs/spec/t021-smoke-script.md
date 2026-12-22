# T-021 — smoke script for 0.1.1 (10 steps, from CP1 Script A and Part B)

Uninstalling 0.1.0 erases everything stored in it. This is the only time (D30).

| # | Do this | You should see | Result |
|---|---|---|---|
| 1 | Uninstall 0.1.0, install `Planner-0.1.1.apk`, open it. Check **Settings**. | Today opens with no crash; Settings shows **Planner 0.1.1**. | ☐ Pass ☐ Fail |
| 2 | **+** → **Test A** → Add. **+** → **Stretch**, **Habit**, **Daily**, Timer target **5**, Add. | Test A under Checklist; Stretch shows 0/5 min. | ☐ Pass ☐ Fail |
| 3 | **▶** on Stretch, swipe the app away, wait 1 minute, reopen, tap **■**. | It was still running; at least 1/5 min logged. | ☐ Pass ☐ Fail |
| 4 | Add **Lecture** 09:00 / 60, **Lunch** 10:00 / 30, **Review** 10:30 / 45. With **Cascade times** on, Lecture **⋮ → Edit time…**, duration 90. | Lunch 10:30–11:00, Review 11:00–11:45. | ☐ Pass ☐ Fail |
| 5 | Drag Review above Lunch by **≡**. | Order Lecture, Review, Lunch; no overlaps. | ☐ Pass ☐ Fail |
| 6 | Lunch **⋮ → Move to date…**, pick a date, then **Undo move**. | "Moved to …", then Lunch is back at its old time. | ☐ Pass ☐ Fail |
| 7 | **Plan** → **New project** Research → **New task** Draft manuscript → **Add subtask…** Methods section → **Today** on the subtask; open it from Today. | It is on Today; the page shows Research › Draft manuscript › Methods section. | ☐ Pass ☐ Fail |
| 8 | Tick Stretch, open **Stats**. | Stretch streak 1 day; the Today card shows "k of n done". | ☐ Pass ☐ Fail |
| 9 | **Settings → Day starts at**: open it and set the time you want. Turn on dark mode and rotate the phone. | The picker works; the app turns dark; nothing disappears. | ☐ Pass ☐ Fail |
| 10 | Phone **Settings → Apps → Planner → Force stop**, reopen. | Every item, tick and logged minute is still there. | ☐ Pass ☐ Fail |

If the app crashes: install `Planner-0.1.1-fallback-debug.apk` over it (same key, no uninstall) and
report the step number, what you saw, your phone model and Android version.
