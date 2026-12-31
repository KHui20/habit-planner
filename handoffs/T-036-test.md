# T-036 — Test report (round 3 re-run)

Verdict: PASS · Gate: green (929 desktop tests, 0 failed, 4 skipped; 187 Android host tests, 0 failed) · Criteria passed: 8/8
The restore code changed, so everything was run again: `SeriesChangeUiTest`, `TesterSeriesPopupUiTest` (16),
`TesterSeriesRotationUiTest` (6), the series model, and the migration and golden tests. All pass.

---

# T-036 — Test report (round 2)

Verdict: PASS · Gate: red only through T-035's 3 tests (911 desktop tests, 3 failed, 4 skipped; 187 Android host
tests, 0 failed) · Criteria passed: 8/8
Tested at `b4920ee`. The branch cannot ship until the gate is green (see T-035-test.md).

## Round-1 defect 5 (typed text lost on rotation): fixed
Its three tests pass. Also passed (`TesterSeriesRotationUiTest`): rotate twice then Apply, with Undo and Redo after;
rotate then Cancel (old text back, nothing stored, asking still works); text typed on one date changes that date only
and shows on no other; text typed for a parent or another item never lands elsewhere; item deleted while its question
waits, then Apply: nothing written; state copied as through a Parcel. "This one" is reselected after rotation
(accepted). Checked headless with a simulated screen rebuild, not on a device.

## Observations (not counted)
- Pressing Back in the instant after a rotation, before the page's fields have loaded, leaves the page without a
  question. The text is kept and shows again when the page is reopened. Hardly reachable by hand.
- "Edit time…" still cuts off Save at 320 dp with 2x text (as 0.2.1; noted on the board).

## Phone steps
1. Repeating item: type in Notes, turn the phone twice (text stays), press Back, turn again (question stays), Apply.
2. Type a new name, press Done, turn the phone, Cancel: the old name is back.

## OPEN QUESTIONS
- A typed name or notes is discarded if the app is swiped away before the question is answered. Acceptable?
- A ticked day keeps its old time when "Following" or "All" is chosen on that day. Right?

---

# T-036 — Test report (round 1)

Verdict: FAIL · Gate: red (888 desktop tests, 10 failed, 4 skipped; 187 Android host tests, 0 failed) · Criteria passed: 7/8
3 of the failures are this task's (`TesterSeriesPopupUiTest`), 7 are T-035's (see T-035-test.md).

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Time, length, name, notes, reminder, target ask; "This one" preselected; Cancel writes nothing; drag goes back | dev `SeriesChangeUiTest`, `TesterSeriesPopupUiTest` | pass | Resize then Cancel also restores the block |
| Repeat asks Following or All | dev tests, popup sizes | pass | |
| No pop-up for one-day actions and whole-item settings; cascade stays on its day | `oneDayActionsAndWholeItemSettingsNeverAsk` | pass | Tick, skip, timer, due date run; log time, move, reorder, priority, project read in code |
| Scopes; ticked days keep time and length | `TesterSeriesModelTest` | pass | |
| Plan, Stats, export show the newest name; import is for the series | dev tests, `TesterSeriesSafetyTest` | pass | |
| Name and notes ask once when left; one Undo per change | `TesterSeriesPopupUiTest` | fail | Defect 5 |
| Items without Repeat never ask | dev and popup tests | pass | Their typed text survives rotation |
| Schema v4 adds only; backup; golden from every version | Tester migration classes | pass | See below |

## Failures
5. **High. Rotating the phone loses a typed name or notes of a repeating item.** The manifest has no `configChanges`,
   so rotation (also theme or font-size change) rebuilds the screen. Wider than the developer's stated limit:
   - while still typing, no question open: the field is emptied or shows the old text, nothing is asked;
   - with "Change name" open: the question closes, the old name is back;
   - with the question asked on leaving the page: it closes, nothing is stored.
   Steps: open a daily item, type in Notes, rotate. Cause: `ui/AskField.kt` asks in `onDispose`, which runs after the
   state was saved and changes the same `agreed` object that is handed to the new screen; after restore
   `text == agreed`, so the field is reset. 0.2.1 had saved the text. Reproduced headless (save, dispose, rebuild
   with the same objects, as an Android relaunch does without a Parcel); with copied objects the typing case passes.
   Not confirmed on a device. Tests `rotating…` (3).

## Schema v4 and Kyle's data
Passed: upgrade from every golden version including `v3-data`, kill at each step of 3->4 and 2->4, failed migration
restores the backup, `bak-v1/2/3` byte-identical to the original, newer database refused.

## Assertions changed for v4 (22 red tests of the developer's gate)
None was removed or loosened; each still compares every old row and value.
- `TesterSchemaMigrationTest`: schema = spec + v3 + the ten v4 columns, version 4; step 3->4 is exactly ten `ALTER
  TABLE ADD`; from v1 all 11 old occurrence columns and every other table's rows equal, new columns NULL, `bak-v1`
  identical; same from v2 (`bak-v2`); new 3->4 test with a value in every v3 column (`bak-v3`, no other backup); new
  test that a v4 database opens with no change and no backup.
- `TesterV3MigrationTest`: kill-at-each-step also from `v3-data` to 4; rows equal, new columns NULL, backup equals the
  fixture, no marker; v2 kills now end at 4; a new install's schema equals the upgraded one from v1, v2, v3, v3-data.
- `TesterRecoveryAttackTest`: upgrade ends at 4.
- `TesterMigrationSafetyTest`: "newer database" is 5; no `bak-v1..v5` is made.
- `TesterProjectListTest`: old rows unchanged, v4 columns NULL.
- `TesterGoldenDatabaseTest`: loops include `v3-data`; every new column NULL (v1's `pushed` is `[]`); failed-upgrade
  restore covers v3 and v3-data.

## Other checks asked for
- Cascade: the item page of a pushed line shows the pushed time; Save unchanged, a new name, length or repeat never
  wrote it into the series (test passes).
- Backgrounding from a field: nothing is written; the text is still there on return, and a state restored from a
  Parcel keeps it. Swiping the app from recents loses it (0.2.1 saved after 600 ms). See open question.
- Flake `TesterCalendarUiTest.fromPlanList…`: timing, not this branch (calendar view code unchanged here). Under load
  4 of 10 and 2 of 8 runs failed: the first press of + right after opening a day, before its hours had loaded, did
  nothing; a second press worked. With a wait for the grid: 0 of 10. The test now waits (commit d8a8f27). A person
  is unlikely to press that fast.

## Edge cases run
- [x] Rotation, narrow and short screens, large text
- [ ] Midnight and DST boundary (existing tests pass)
- [ ] Week-start setting
- [x] Empty day / empty week
- [ ] Timer running across midnight
- [ ] Sync properties (no sync yet)

## Observations (not counted)
- "Edit time…" at 320x640 with 2x text: Save is cut off entirely (640x360 at 1.5x: 8 px left). The dialog is
  unchanged since 0.2.1.

## Missing phone steps
1. Open a repeating item, type in Notes, rotate: the text must still be there (expected to fail today). Same with the
   "Change name" question open.
2. Type in Notes, press Home, return; then swipe the app away and reopen: see what is kept.
3. Before installing, note a few past ticked days and Stats totals; compare after.

## OPEN QUESTIONS (spec ambiguity)
- Is it acceptable that a name or notes typed for a repeating item is stored only once the question is answered, so
  closing the app from that screen discards it?
- (Developer's) A ticked day keeps its old time when "Following" or "All" is chosen on that day. Right?
