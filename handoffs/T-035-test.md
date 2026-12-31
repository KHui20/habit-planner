# T-035 — Test report (round 3)

Verdict: PASS · Gate: green (929 desktop tests, 0 failed, 4 skipped; 187 Android host tests, 0 failed) · Criteria passed: 9/9
Release APK: dex check 0 missing, signer `2029dbde…ae74`, version 0.3.0 / versionCode 5. Checked headless, not on a phone.

## Criteria
| Criterion | Test(s) | Result |
|---|---|---|
| D69 which-days question on List row and item page | dev `SeriesUiTest`, `TesterSeriesPopupUiTest` | pass |
| This one | `TesterSeriesModelTest`, dev `SeriesServiceTest` | pass |
| This and following | same | pass |
| All in series | dev `SeriesUiTest`, `TesterSeriesSafetyTest` | pass |
| Undo/Redo exact; Restore for 30 days | model, `TesterSeriesHistoryTest`, `TesterSeriesSafetyTest` | pass (note 1) |
| Logged time stays; timer stops | dev `SeriesServiceTest`, safety purge test | pass |
| Items without Repeat unchanged; subtasks untouched | dev `SeriesUiTest` | pass |
| No schema change | migration and golden tests | pass |
| D72: add-back does not end Restore; all later days return; no duplicate | model mode ADD_BACK, `TesterSeriesAddBackUiTest`, `TesterSeriesDefectsTest` | pass |

## The red Tester test (developer: stale)
Agreed. The model's "REPORTED" line kept the round-2 defect R1 in the expectation and contradicted the R1 test. Removed.
R1, R2 and R3 are fixed; their tests pass unchanged.

## Model
Now one record per "This and following" (several per day), stopped repeats offered on added-back days, no exclusions
for R1-R3, and a fourth mode that packs deletes, add-backs, moves and Restores into a few days. 4 modes x 1,000 seeds
x 70 steps passed once; 600 seeds are committed.
One expectation loosened: a day restored while its repeat is stopped no longer expects a private copy of a name or
notes that equal the series' newest ones (seeds 350, 724).

## Seed 350 (dev's known limit): confirmed, not a defect
Notes or a name typed for that day, and its tick, stay through Restore, a later move and "Undo move". Only text that
came from the series changes, to the target day's, exactly as for a day that was never deleted
(`aRestoredDayWithoutNotesOfItsOwnBehavesAsOneNeverDeletedDoes`). Nothing typed is lost.

## Also attacked
30 days from the delete (not restarted by Undo/Redo); item to the trash and back; purge leaves no delete record and no
text; Restore beside the added line in the List (timed, untimed) and from the Week chip after visiting Month and Day.

## Notes (not failures)
1. Delete "This and following", add the item back on day 20, delete "This and following" again on that day on day 25:
   on day 31 Restore still brings the whole repeat back (the first delete's 30 days are over). It gives back more,
   loses nothing.
2. If an earlier delete was restored in between, two "This and following" on one day can need two presses of Restore.
   The button stays until then.
3. The calendar's greyed line says "was deleted from this day" also after the item was added back (dev's note).
4. One earlier gate run was red in `TesterTopBarSweepTest` (my test checked the project page before it had loaded).
   Fixed in the test; 3 repeat runs and the full gate pass.

## Phone steps (0.3.0 over 0.2.1)
Before installing, note a few past ticked days and the Stats totals. Install over the old app, do not uninstall, and
compare.
1. Daily task "Test". Tick the day three days ahead. Today, ⋮, "Delete…", "This and following": today and later are
   empty, earlier days unchanged.
2. Plan, "Test", "Today"; tick it on Today. Settings, "Show deleted". Today shows the line and "Test" under "Deleted".
   Press Restore: one line, still ticked; every later day is back, three days ahead ticked.
3. Undo: only today's line. Redo: all back.
4. New daily task. "This and following" three days ahead, then on today; Plan, "Today". Restore on the day three
   ahead: the repeat runs from there. Restore on today: it runs every day.
5. New daily task. "This and following" from tomorrow; move today's line three days ahead; Restore on tomorrow; on
   today "Undo move": the day three ahead is an ordinary open line, not "Skipped".
6. Calendar, Week, with "Show deleted": repeat 1-2, then tap the greyed "(Deleted)" line and Restore.
7. "Delete…", "This one" while its timer runs: the timer stops and the notification clears. Restore: the line is back.
8. Repeating item: type in Notes, turn the phone twice, Back, turn, Apply. New name, Done, turn, Cancel: old name back.
9. Daily subtask: "This one" today; tick its box on the parent's page, read the message; tap its name, "Add to today",
   Back, tick.

## OPEN QUESTIONS
- Note 1: should a second delete keep the older one restorable past its 30 days?
- A task set to "Once" shows in Plan again after the update. OK?
- After a move and an "All in series" time change, "Undo move" gives the old time; a moved skipped line comes back
  open (as 0.2.1). Fine?

---

# T-035 — Test report (round 2)

Verdict: FAIL · Gate: red (911 desktop tests, 3 failed, 4 skipped; 187 Android host tests, 0 failed) · Criteria passed: 8/9
Tested at `b4920ee`. The 3 failures are new Tester tests for the defects below. Lint, detekt, release dex check
(0 missing), signer `2029dbde…ae74` and version 0.3.0 / 5 pass.

## Round-1 defects
All four are fixed; their tests pass. The random model (300 seeds x 70 steps each) now also passes with days deleted
again and restored in any order, and with moves onto deleted days, Undo move, add again and refused ticks, apart from
the three cases below, which the model leaves out.

## Failures (all against "Restore ... resumes the series with its days as they were"; today is Thu Dec 24)
R1. **Medium. A later delete stops being able to bring the repeat back.** Steps: daily item; "Delete…", "This and
    following" on Sun 27; the same on Thu 24; add the item to 24 again (Plan, "Today"); "Show deleted", Restore on
    27. Expected: the repeat runs from 27. Actual: only the 27 line returns. It happens because adding to 24 takes
    away 24's delete record, so `SeriesCuts.standing` reads the schedule as changed by the user. Test
    `aLaterDeleteStillRestoresTheRepeat…`.
R2. **Low. "Undo move" marks a day Skipped.** Steps: daily item; "This and following" from 25; move the 24 line to 27;
    Restore on 25; "Undo move" on 24. Expected: 27 shows the repeat's open line. Actual: 27 is "Skipped". Test
    `undoMoveOfALineMovedPastTheEnd…`.
R3. **Low (five unusual steps). A day deleted on its own comes back with another delete.** Steps: "This one" 27; move
    22 to 27; "This and following" from 25; add the item to 27; "Undo move" on 22; Restore on 25. Actual: 27 returns
    too. Test `aDayDeletedOnItsOwnStaysDeleted…`.

## The refused tick on a deleted day: usable, not a dead end
Only a subtask's box can reach it. Checked on the real screens (`TesterSeriesPopupUiTest`):
- "This one" today: on the parent's page tap the subtask's name, "Add to today", Back, tick. Or Settings "Show
  deleted", then Restore on that day, which keeps the line as it was. Plan does not list a repeating subtask.
- "This and following" from today: the same page route, or Plan, the row "<subtask> · in <parent>", "Today", then tick.
- Top-level item after "This and following": Plan, "Today", tick on the Today tab.
- If another day of the subtask is ticked, the box starts ticked: the first tap unticks (as 0.2.1), the next says
  the message.

## Other round-2 checks that passed
- Undo and Redo keep the date of a delete: after 29 days plus Undo, Redo and Restore, it still expires at 30.
- Full gate, including the round-1 data-safety, migration and history tests.

## Phone steps still to add
1. "This and following" three days ahead, then on today; Plan, "Today"; Restore on the day three ahead: the repeat
   should return from there (fails, R1).
2. "This and following" from tomorrow; move today's line three days ahead; Restore on tomorrow; "Undo move": that day
   must not be "Skipped" (fails, R2).
3. Repeating subtask: delete "This one" today, tick its box on the parent's page, read the message, tap its name, "Add
   to today", Back, tick.

## OPEN QUESTIONS
- After "This and following" on a day, adding the item to that same day again removes the series' Restore for good
  (the later days can only be had back by setting Repeat again). The subtask message leads there. Is that acceptable,
  or should Restore stay offered?
- A task set to "Once" shows in Plan again after the update. OK?
- After a move and an "All in series" time change, "Undo move" gives the old time. A skipped line that is moved comes
  back open (as 0.2.1). Fine?

---

# T-035 — Test report (round 1)

Verdict: FAIL · Gate: red (888 desktop tests, 10 failed, 4 skipped; 187 Android host tests, 0 failed) · Criteria passed: 5/9
Branch `t-035-series-delete`. All 10 failures are new Tester tests that show defects (7 here, 3 in T-036-test.md).
`ktlintCheck`, `detekt` and the other `check` tasks pass.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| "Delete…" asks This one / Following / All / Cancel, on the date shown | dev `SeriesDeleteUiTest`, `TesterSeriesPopupUiTest` | pass | Fits 320x640 at 2x text and 640x360 at 1.5x, rows >= 48 dp; Cancel writes nothing |
| This one: the line leaves, other days unchanged | `TesterSeriesModelTest` | fail | Defect 2: it comes back through a subtask checkbox |
| This and following: that day and later go, earlier unchanged | `TesterSeriesModelTest` | fail | Defect 2 |
| All in series: as Delete | dev tests, `TesterSeriesSafetyTest` | pass | |
| Undo and Redo reverse each choice exactly | `TesterSeriesHistoryTest`, `TesterSeriesModelTest`, `TesterSeriesDefectsTest` | fail | Defect 1. All stored rows are exact; the delete's mark is not |
| Restore within 30 days; following resumes the series with its days | `TesterSeriesModelTest`, `TesterSeriesDefectsTest` | fail | Defects 1, 3, 4 |
| Logged time stays; running timer stops; notification clears | probes, `TesterSeriesSafetyTest` | pass | Notification not checked on a device. Undo of the delete resumes the timer |
| Non-repeat items as before; subtasks untouched | dev tests, popup tests | pass | |
| No schema change | `git diff`, migration tests | pass | A delete uses existing columns and `field_clock` |

## Failures (dates: today is Thu Dec 24)
1. **High. Undo leaves the later delete's mark, so Restore no longer works.** Steps: daily task; Delete…, "This and
   following" on 24; Restore; Delete…, "This one" on 24; Undo; Undo (screen is as after the first delete); "Show
   deleted", Restore on 24. Expected: the daily repeat resumes. Actual: only 24 comes back, 25 onwards stay gone.
   Variant: a ticked day 27 does not come back. Tests `undoOfALaterDelete…` (2), `TesterSeriesModelTest
   .theSameWithDaysDeletedAgainAfterARestoreOrAnUndo` (random; the same model passes when no day is deleted twice).
   Cause seen in the code: the `removed` mark in `field_clock` is not reverted by Undo or Redo.
2. **High. Unticking a repeating subtask brings deleted days back.** Steps: a daily repeating task that is a subtask;
   tick it on 22 and 23; delete 22 with "This one"; on the parent's page untick the subtask's box. Actual: 22 returns,
   open. With "This and following" on 24 (ticks on 22, 24, 27): 24 and 27 return, open, and the ticks and the delete
   are lost. `ui/ItemDetailSections.kt` `setDoneLines` includes removed rows in the days it reopens. Tests
   `untickingA…Subtask…` (2). (That it also unticks all other ticked days is as in 0.2.1.)
3. **Medium. Two "This and following" deletes restored later-one-first: the repeat stops again.** Steps: delete
   following on Dec 31, then on Dec 27; Restore on Dec 31; Restore on Dec 27. Actual: the series runs to Dec 31 only
   and never goes on. Test `restoringTwoThisAndFollowingDeletes…`.
4. **Low. A restored single day can take a later name.** Steps: delete "This one" 29; rename "This and following"
   from 30; delete "This and following" from 26; restore 29. Actual: 29 shows the new name. Test
   `aDayRestoredAfterTheRepeatWasCutEarlier…`.

## Data safety checks that passed
- 40 random runs of 70 steps (tick, skip, scoped changes, both deletes, Restore, Undo, Redo) against an independent
  model: no day changed that should not (with the restriction in defect 1).
- 14 random runs of 110 steps mixing series actions with all other writes: full Undo then Redo gives back every row.
- Trash purge leaves none of the notes of periods, single days or deleted days; logged time stays.
- Move onto a deleted day, then Undo move or Undo: the day is deleted again. Copy day onto a "This one" day leaves it
  deleted; onto a day taken by "Following" it adds the line (an explicit action).

## Edge cases run
- [ ] Midnight and DST boundary (not specific to this change; existing tests pass)
- [ ] Week-start setting
- [x] Empty day / empty week
- [x] Duplicate then edit original (Copy day onto deleted days)
- [ ] Timer running across midnight
- [x] Tombstoned item reappears? (deleted days: yes, defect 2)
- [ ] Sync properties (no sync yet)

## Observations (not counted)
- A timer running on a day that disappears because Repeat was changed keeps running with no line on screen (0.2.1 has
  the same).
- Read in the code, not reproduced: "All in series" from an item page with a typed, not yet asked, name asks about the
  deleted item.
- "Move to another day", then "All in series" time change, then "Undo move": the source returns with its old time.

## Missing phone steps
1. Delete "This and following", Restore, delete "This one" on the same day, Undo twice, Restore: later days must
   come back (fails today).
2. Repeating subtask: tick two days, delete one, untick it on the parent's page: it must stay deleted (fails today).

## OPEN QUESTIONS (spec ambiguity)
- A task set to "Once" in 0.2.1 or earlier shows again in Plan as soon as 0.3.0 is installed. Compared over 60 random
  databases written by the 0.2.1 code and read by this code: 59 look identical, the one difference is this. OK?
- After a move and an "All in series" time change, should "Undo move" give the old or the new time?
