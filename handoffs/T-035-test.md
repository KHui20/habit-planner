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
