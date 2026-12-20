# CP1 — Android prototype checkpoint (for Kyle)

Copy of `docs/test-plan.md` §5.1 Script A, updated by the Tester on 2026-10-20 to match the T-009 build
(`Planner-prototype-0.1.apk`, version 0.1.0). Tick Pass or Fail for each step.

## Script A (about 15 minutes — Part B below adds ~10)

You need: an Android phone (8.0 or newer) with date and time set to automatic, and the APK link from
Claude. This build works offline; there is no sign-in yet.

**How to install the APK**
1. On the phone, open the APK link from Claude and download `Planner-prototype-0.1.apk`.
2. Open the downloaded file (from the download notification or the Files app).
3. If Android says the app can't be installed from this source, tap **Settings**, turn on **Allow from this
   source** for your browser or Files app, then go back and tap **Install**.
4. Later builds install over this one and keep your data, because they are signed with the same key. Don't
   uninstall first.

Buttons you will use: **+** (bottom right) adds something; **‹ ›** at the top change the day; **▶ / ■**
start and stop a timer; **→** on a row moves it to tomorrow; **⋮** opens more actions; **≡** is the drag handle.

| # | Do this | You should see | Result |
|---|---|---|---|
| A1 | Install the APK as described above. | An install screen for **Planner**, then "App installed". | ☐ Pass ☐ Fail |
| A2 | Tap **Open** (or the Planner icon on your home screen). | **Today** with today's date under it (matches your phone) and "Add your first habit". No sign-in. | ☐ Pass ☐ Fail |
| A3 | Swipe the app away from recent apps. Open it again from the home screen and count "one-Mississippi". | Today is on screen before you finish the count (under ~1.5 s). | ☐ Pass ☐ Fail |
| A4 | Tap **+**, type **Test A**, tap **Add**. | Test A appears under Checklist, unticked. | ☐ Pass ☐ Fail |
| A5 | Tap **+**, type **Stretch**, tap **Habit**, then **Daily**, type **5** in Timer target, tap **Add**. | Stretch appears with "0/5 min". | ☐ Pass ☐ Fail |
| A6 | Tap **+**, type **Gym**, tap **Habit**, **Days of week**, then **Mo**, **We**, **Fr**, tap **Add**. Then tap **›** seven times, one day at a time. | Gym shows only on Mondays, Wednesdays and Fridays. Tap **‹** back to today. | ☐ Pass ☐ Fail |
| A7 | Add tasks **Test B, with comma** and **Test C** (as in A4). | All items listed once, nothing duplicated. | ☐ Pass ☐ Fail |
| A8 | Tick Test A. Untick it. Tick it again. | Each tap responds instantly; it ends ticked. | ☐ Pass ☐ Fail |
| A9 | Press and hold the **≡** handle on Test C and drag it to the top of the Checklist. Swipe the app away and reopen. | Test C is still at the top. | ☐ Pass ☐ Fail |
| A10 | Tap the name **Test B** to open it. Tap **+ Subtask**, type **part 1**, tap **Save**; do the same for **part 2**. Tick part 1, then tap **←**. | Test B shows **1/2** and is not ticked itself. | ☐ Pass ☐ Fail |
| A11 | Tap **▶** on Stretch. Wait ~20 s. | "Running 0:20" counting up; the ▶ became ■. | ☐ Pass ☐ Fail |
| A12 | Tap **▶** on Test A. | Stretch's timer stops by itself; only Test A runs. | ☐ Pass ☐ Fail |
| A13 | Wait 1 minute, tap **■** on Test A (pause). Wait 1 minute. Tap **▶** (resume), wait 1 minute, tap **■**. | Test A shows **2 min** logged (not 3). | ☐ Pass ☐ Fail |
| A14 | Tap **▶** on Stretch, swipe the app away, wait 1 minute, reopen. | Stretch still says "Running" and the time kept counting while the app was closed. Tap **■**. | ☐ Pass ☐ Fail |
| A15 | On Stretch: **⋮ → Log time…**, type **5**, **Save**. Then **⋮ → Log time…** again and type **0**. | Stretch shows at least "5/5 min" (highlighted) and is **not** ticked. For 0, Save stays greyed out with "Enter 1 to 1440 minutes"; tap Cancel. | ☐ Pass ☐ Fail |
| A16 | On Test A: **⋮ → Copy to…**, keep tomorrow selected, **OK**. Tap **›**. | Tomorrow has a Test A, unticked, with no time logged. | ☐ Pass ☐ Fail |
| A17 | Tap tomorrow's Test A, change the Title to **Copy edited**, tap **←**. Then tap **‹** once. | **←** brings you back to tomorrow, which shows "Copy edited". After **‹**, today's item is still called Test A and still ticked. | ☐ Pass ☐ Fail |
| A18 | On today: **⋮** (top right) **→ Copy day to…**, pick the **day after tomorrow**, **OK**. Tap **›** twice. | Every item from today is there, all unticked, no time copied, and **Stretch appears only once**. | ☐ Pass ☐ Fail |
| A19 | Back on today: **⋮ → Copy week to…**, keep the date it suggests (next week), **OK**. Tap **›** until next week's same weekday. | Items land on the same weekday as this week. Weeks run Monday to Sunday. | ☐ Pass ☐ Fail |
| A20 | Go to tomorrow. On Stretch: **⋮ → Skip**. | Stretch shows "Skipped"; the day after still shows Stretch normally. | ☐ Pass ☐ Fail |
| A21 | Go to the next day Gym is on. Tap **→** on Gym. Swipe the app away and reopen; go back to that day. | Gym is on the next day. The original day shows "Moved to …" with only an **Undo move** button, and Gym doesn't come back there. | ☐ Pass ☐ Fail |
| A22 | On today, tick Stretch. Open the **Stats** tab. | Streaks: Stretch **1 day**. Today card: **2 of 4 done** (Test A and Stretch; **2 of 5** if Gym is also on today) and today's minutes (your timer minutes plus the 5 you logged). | ☐ Pass ☐ Fail |
| A23 | On Stats, scroll to the calendar. | Weeks start on Monday; today has an outline; tomorrow's skip doesn't count against you. | ☐ Pass ☐ Fail |
| A24 | Turn on **airplane mode**. Tick, untick and add an item. | Everything works; no error pop-ups. Turn airplane mode off. | ☐ Pass ☐ Fail |
| A25 | Switch your phone to **dark mode**, then rotate the phone. | The app turns dark; nothing you entered disappears. | ☐ Pass ☐ Fail |
| A26 | Set the system font size to the largest. Look at Today and a running timer. | Text is bigger; no buttons cut off. Reset the font size. | ☐ Pass ☐ Fail |
| A27 | Settings → Apps → Planner → **Force stop**. Reopen. | All your items, ticks and times are still there. | ☐ Pass ☐ Fail |
| A28 | *Next morning (optional):* open the app. | Yesterday's unticked **Test B** is listed under **Missed** with **Move to today**. Tap it: it moves to today. | ☐ Pass ☐ Fail |

## Part B — your new features: time blocks, master list, day start (about 10 minutes)

Do these after Part A. Labels in **bold** are the exact words in the app.

| # | Do this | You should see | Result |
|---|---|---|---|
| B1 | On today, tap **+**, type **Lecture**, under **Time (optional)** enter **09:00**, **Duration (minutes)** **60**, tap **Add**. Add **Lunch** at **10:00** for **30**, and **Review** at **10:30** for **45**. | A **Schedule** section with Lecture 09:00–10:00, Lunch 10:00–10:30, Review 10:30–11:15, in that order. | ☐ Pass ☐ Fail |
| B2 | Check **Cascade times** is on. On Lecture: **⋮ → Edit time…**, change the duration to **90**, save. | Lecture 09:00–10:30; Lunch shifts to 10:30–11:00 and Review to 11:00–11:45. | ☐ Pass ☐ Fail |
| B3 | Drag Review (by **≡**) above Lunch. | The order is Lecture, Review, Lunch, and the times re-pack with no overlaps. | ☐ Pass ☐ Fail |
| B4 | Turn **Cascade times** off. Change Lecture's duration back to **60**. | Only Lecture changes; the others keep their times. Turn Cascade back on. | ☐ Pass ☐ Fail |
| B5 | Open the **Plan** tab. Tap **New project**, name it **Research**. Add a **New task** **Draft manuscript** (Priority high) and, inside it, **Add subtask…** **Methods section**. | Research lists Draft manuscript with a priority badge; **Show subtasks** reveals Methods section. | ☐ Pass ☐ Fail |
| B6 | On **Methods section** tap **Today** (the add-to-today button on its row). Go to **Today** and tap Methods section. | It's on today's list. The detail page shows the path Research › Draft manuscript › Methods section; tapping a part of the path opens it. | ☐ Pass ☐ Fail |
| B7 | In Plan, use **Add to date…** on Draft manuscript and pick a date next week. | It appears on that day (use **›** to check) and shows as scheduled in Plan. | ☐ Pass ☐ Fail |
| B8 | On Lunch: **⋮ → Move to date…**, pick any date. Then on today tap **Undo move**. | Lunch moves; today shows "Moved to …". After Undo, Lunch is back at its old time and nothing overlaps. | ☐ Pass ☐ Fail |
| B9 | **Settings → Day starts at**, set **02:00**. | If it's between midnight and 2 am, Today still shows yesterday's date. Otherwise nothing visible changes. Set it to what you actually want. | ☐ Pass ☐ Fail |

## Defaults I chose for you — tell me if any are wrong

1. A new day starts with **Cascade times** on (you can change the default in Settings).
2. Deleting a task also deletes its subtasks; the app asks first and shows how many.
3. Only one timer runs at a time; starting another stops the first.
4. A task you didn't finish stays on its day as **Missed** (with **Move to today**); nothing rolls over by itself.
5. Moving a task to another day stops its timer if one is running.
6. **Undo move** (or moving it back) restores it exactly, unless you've already ticked it on the new day.
7. Ticking subtasks never ticks the parent; the parent shows progress like 1/2.
8. Stats "Today" shows "k of n done"; weekly completion % ignores today until the day ends.
9. Items pushed past midnight by cascade show "+1 day" instead of wrapping to the morning.
10. Back from an item returns to the day you opened it from.

How to report: for each failed step, send the step number, one line on what you saw, and a screenshot.
Also send your phone model and Android version.

