# T-025 — Test report (round 1)

Round 2, at the end of this file, supersedes the verdict below: **PASS**.

Verdict: **FAIL** · Gate: red on this branch (6 new Tester tests fail, listed below); green twice without them · Criteria passed: 1/2

The undo/redo engine held under every attack. The failures are in the screens T-025 changed, and one of them
overwrites user data.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Top bar undo/redo for every user change; session-only, capped at 50; new change clears redo; one atomic write through the change log | `TesterHistory{Fuzz,Rules,Ui}Test`, `TesterAutoSaveRaceTest`, `TesterItemPageEditTest` | **fail** | History behaves; failures 1–4 |
| Every listed change undoes and redoes to the identical state, incl. cascade move and import | `TesterHistoryFuzzTest` | pass | White paper acceptance 5 |

## Failures
All four are new in this task: the same checks pass on `t-024-export` (failure 1 as noted).

1. **Text typed on one item is saved into another** (data loss, severe). `TesterItemPageEditTest`, 3 of 3 fail.
   - Steps: open a task that has a subtask, tap the subtask, type a new title, tap Back within about half a second.
   - Expected: the subtask is renamed. Actual: the **parent** gets the subtask's new title; the subtask keeps its old one.
   - Notes do the same: the parent's notes are replaced by what was typed on the subtask.
   - Forward too: type on the parent, tap the subtask at once: the **subtask** gets the parent's new title.
   - On `t-024-export` the unsaved text is lost (an older bug), but no other item is touched.
   - Cause (code reading): `ui/ItemDetailScreen.kt:200` `saver = rememberUpdatedState(save)` is not keyed by item, while
     `flush` is `remember(key)`. The page is reused for the next item, so when the old field is disposed its old text
     goes through the new item's `save`. Likely fix (not tried): give each item's fields their own `key(itemId)`.
2. **A typo taken back while it is being saved stays saved.** `TesterAutoSaveRaceTest`.
   - Steps: title "Milk", type "Milka", and while that autosave is being written change it back to "Milk", tap Back.
   - Expected: "Milk". Actual: "Milka" is stored; the field showed "Milk". `t-024-export` stores "Milk".
   - Cause: `ItemDetailScreen.kt:201-210`: the cancelled effect skips `saved = typed` although the write committed.
   - The window is one database write, so it is rare. The test holds the write open with a slow driver.
3. **The "Plan" title breaks into one or two letters per line.** `TesterHistoryUiTest.thePlanTitleStaysOnOneLine`.
   - Wraps at 320 dp from 1.5x text, 360 dp from 1.8x, 393 dp at 2x. At 360 dp 2x the Plan tab shows "Pl/a/n"; a
     project page (with Back) shows "P/l/a/n" in a 6 px column.
   - Cause: two 48 dp buttons added beside "New project" (`ui/PlanScreen.kt:134-144`).
4. **"Calendar" is cut to "Calenda" on a phone on its side** at text size 1.3x and up.
   `TesterHistoryUiTest.theCalendarSwitchLabelIsNotCutOnAPhoneOnItsSide` (640 and 780 dp wide).
   - The label needs 72 px and gets 67 (72 before). Cause: `ui/CalendarScreen.kt:92` `MODE_WIDTH` grew by 28 dp for a
     48 dp button.

## What was attacked and held
- **Random sessions** (own oracle: every column of every table plus day plans, backlog, project tree, trash, "Show
  deleted" rows and export rows): every user write through the screens' entry points, with autosave groups, mixed with
  undo and redo. 166 sessions with thousands of undos and redos passed before the committed size was cut to 44. Also
  past the 50 cap, redo cleared by a new change, full unwind and replay. No step that changed nothing visible.
- **Outside changes:** 240 cases of `applyRemote` changing a field the top step wrote: all refused, every table
  (change log and clocks included) unchanged, only the undo stack dropped. A change to another field of the same row is
  not refused and survives undo and redo.
- **Injected failure** at each early write and a sample of later ones, during undo and redo of add, cascade move,
  import, cascade switch, project delete, restore and timer: database and both stacks unchanged, retry succeeds. A
  failed ordinary write records nothing and keeps redo.
- **Two replicas:** 80 histories with undo and redo, changes shuffled and delivered twice: same rows and views, none
  rejected.
- **Purge:** undone rows are in no trash, export or import match; the purge erases them outright (never a stub) and
  leaves stubs and live rows as they were.
- **Reminders (D61):** shown notifications are dismissed when undo or redo removes, ticks or moves the line.
- **Scale** (6,000 imported tasks, this machine, against `t-024-export`): import 12–14 s (was 11.8), re-import changing
  every row 3.0 s (2.7), project delete 2.9 s (2.5). Undo or redo of those steps 1.4–3.1 s. About 15 MB of heap for
  the database and two large steps.
- **Screens:** buttons present, on screen and at least 48 dp on Today, Calendar, item page, Plan, project page, Stats
  and Settings at 360x640, 360x740 (2x), 640x360 (2x) and 780x360. The page of an item whose add is undone closes; redo
  brings the item back; undoing the open parent's rename shows the old title.
- **Release:** `assembleRelease` and `tools/check_release_dex.py` pass (0 missing); signed with the `planner.jks`
  certificate (README SHA-256); `keystore/` and `release-mappings/` identical to `main`. No schema or version change
  (still 0.1.1, code 2).

## Observations (not counted as failures)
- Restore then Undo (and delete, undo, redo) gives the item a new "deleted on" time, so the 30 days start again. The
  handoff says so.
- The "Undone" snackbar lies over the + button until it goes; in the test harness a tap there did nothing meanwhile.
  Other snackbars did this before.
- From code reading, not on a device: history is cleared only when the activity finishes, so on Android 12+ Back from
  the first screen keeps it. Rotation keeps it (it lives in the process-wide `Writer`).
- For future UI tests: a `runBlocking` write from the test thread while the app's own write is in flight deadlocks the
  harness (the lock holder needs that thread). `TesterHistoryUiTest.arrange` notes it.

## Edge cases run
- [ ] Midnight and DST boundary — day start and time zone randomised; no date across a DST change
- [ ] Week-start setting — not applicable (fixed Monday)
- [x] Empty day / empty week
- [x] Duplicate then edit original (copy item, day, week in the random sessions)
- [ ] Timer running across midnight — not run
- [x] Tombstoned item reappears? (must not)
- [x] Sync properties: convergent and idempotent (seeds 1–80); commutative/associative are covered by the existing suites

## Gate
- `bash scripts/gate.sh` at `b9a923e` with that commit's 3 failing tests set to `@Ignore` in a throwaway worktree: green
  twice (23 and 25 min), each 745 desktop tests (7 skipped: the 4 deferred D17 tests and those 3) and 185 Android host
  tests, 0 failures.
- `:shared:desktopTest :shared:ktlintCheck detekt --rerun-tasks` at `735bcb2` as committed: 748 tests, 4 skipped,
  exactly 6 failures (the Tester tests named above); lint passes.
- No flaky failure seen.

## OPEN QUESTIONS (spec ambiguity)
- Undoing a timer stop makes the timer run again and count the time in between (the developer's question). Keep?
- Should Restore then Undo keep the original deletion date, or restart the 30 days (as now)?
- Android 12+ Back keeps the app alive: is history surviving that acceptable for "cleared when the app closes"?

---

# Round 2

Verdict: **PASS** · Gate: green · Criteria passed: 2/2 · Code under test: `f45fe5b` (no production change after it)

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Top bar undo/redo for every user change; session-only, capped at 50; new change clears redo; one atomic write through the change log | `TesterHistory{Fuzz,Rules,Ui}Test`, `TesterAutoSaveRaceTest`, `TesterItemPageEditTest`, `TesterItemPageRound2Test`, `TesterTopBarSweepTest` | pass | All four round-1 failures fixed |
| Every listed change undoes and redoes to the identical state, incl. cascade move and import | `TesterHistoryFuzzTest` | pass | White paper acceptance 5 |

## Round-1 failures
The six tests that failed pass, and no earlier `Tester*` file has changed since round 1.

| Round-1 failure | Result |
|---|---|
| 1. Text saved into another item | fixed (`TesterItemPageEditTest` 3/3) |
| 2. Typo taken back during its autosave | fixed (`TesterAutoSaveRaceTest`) |
| 3. "Plan" title wraps | fixed (`thePlanTitleStaysOnOneLine`, and the sweep) |
| 4. "Calendar" cut on a phone on its side | fixed (`theCalendarSwitchLabelIsNotCutOnAPhoneOnItsSide`, and the sweep) |

## Text autosave (title and notes are the only autosaved fields; every other editor writes on Save)
`TesterItemPageRound2Test`, 12 tests, on a project with a task, two subtasks and a sub-subtask:
- **Random walks**, mostly faster than the 600 ms autosave: typing, opening subtasks, breadcrumb to parents, Back, the
  project page and the Stats and Today tabs, rotation. Every item ends with the last thing typed on it, the page shows
  it, and Undo all / Redo all give the start and end back.
- **The same with Undo and Redo** between the typing: no text ever reaches another item; the page shows what is stored.
- 60 seeds of 45 steps for each walk passed (3 are committed; `TESTER_PAGE_SEEDS` sets more).
- **Slow writes:** move to a subtask and back, rotate, or tap Undo while a write is held open: no text lost or moved;
  Undo takes back that text and not an earlier change.
- **Deletion:** delete from the page menu, deletion from outside while text is pending, and undoing a subtask's creation
  from its own page: nothing comes back to life, no other item is touched, the typed text is kept.
- **Oracle check:** against the round-1 `ItemDetailScreen.kt`, 3 of these 12 fail (both walks and the slow-write move).
- Rotation is simulated as Android does it (save state, drop the composition, restore), not run on a device.
- App pause: the code has no pause hook, so nothing changes on pause; the pending autosave still runs while the process
  lives. Not run on a device.

## Layouts
`TesterTopBarSweepTest`: one app resized in place, 320–780 dp wide (steps of 4 on the Plan bar, 12–20 elsewhere),
text 1x, 1.15x, 1.3x, 1.5x, 1.8x and 2x, upright and 360 dp high; calendar day, week and month also on its side from
560 to 920 dp. Task, Habit, project, Today, calendar, Plan, Stats and Settings: Undo and Redo present, on screen, touch
target at least 48 dp; "Plan", "New project", "Task", "Habit" and the switch words whole on one line. No problem found.
Against the round-1 screens the same sweep reports the round-1 failures. Screenshots at 2x checked by eye.

## Observations (not failures)
- A page reopened while its own write is still under way shows the old text although the new text is stored. It needs a
  write slower than leaving the page and coming back (seen only with the write held open). Reading the code, the field
  did not follow later changes of the stored value before T-025 either.
- Text still pending when an item is deleted is written into the trashed item and becomes the latest Undo step, so one
  Undo takes back the text and leaves the item deleted. From the page menu this needs the whole delete inside 600 ms,
  which a hand cannot do; there is no sync yet to delete it from outside.
- Calendar month and week titles, "Today" and the long day title are cut at some sizes (e.g. 600–700 dp on its side).
  Compared over 9 screen sizes, 4 text sizes and 3 views: the same titles are cut on `t-024-export`.
- From round 1, unchanged: the "Undone" snackbar lies over the + button until it goes.

## Edge cases run
- [ ] Midnight and DST boundary — as round 1
- [ ] Week-start setting — not applicable
- [x] Empty day / empty week (round 1)
- [x] Duplicate then edit original (round 1)
- [ ] Timer running across midnight — not run
- [x] Tombstoned item reappears? (must not)
- [x] Sync properties: convergent and idempotent (round 1 tests, green in this gate)

## Gate and release
- `bash scripts/gate.sh`: green three times (twice at `48582e0`, then at `5e5e394`, which only widens a wait bound in
  one Tester file), each 15–16 min, 765 desktop tests with 4 skipped (the deferred D17 tests) and 185 Android host
  tests, 0 failures. No flaky failure seen.
- Release APK built with `--rerun-tasks`; `tools/check_release_dex.py`: 3848 classes, 0 missing; signer SHA-256
  `2029dbde…acae74` matches the README; `keystore/` and `release-mappings/` identical to `origin/main`. Version
  unchanged (0.1.1, code 2; the bump is T-026). No emulator: the APK was not run.

## OPEN QUESTIONS (spec ambiguity)
- Restore then Undo (or delete, Undo, Redo) restarts the 30 days and the "deleted on" date. D63 and D64 settle the
  timer and Back/Home questions; no decision covers this one, though the dev handoff counts it as closed. Keep, or keep
  the original deletion date?
