# T-016 — Test report (round 1)

Verdict: **FAIL** · Gate: **red** (only the 6 new Tester tests below) · Acceptance passed: **5/6**

Branch `t-016-calendar`, developer head `50b03d7`. Desktop tests and a release build; no phone or emulator.
No production file edited.

## Failures

1. **A drag that Android cancels is committed as a drop** (writes data; move, resize, all-day move and create).
   - Cause: `ui/DragListener.kt:48-58`. On cancel, Compose sends the pointer a last event with `pressed = false`
     that is already consumed. The loop reads that as a release (`dropped = change?.pressed == false`).
   - When: ACTION_CANCEL (notification shade, incoming call or full-screen activity, app switch, screen off, the
     edge back gesture taking over a drag near the screen edge). `AndroidComposeView` turns it into exactly the
     `cancelPointerInput()` call the tests make (checked in the 1.12.1 `ui.aar`).
   - Seen: block moved (line becomes MOVED); 60 min resized to 180; all-day chip moved; quick add opened.
   - Fix direction: decide before `change.consume()`; a release is `changedToUp()` (not already consumed).
   - Tests: `aCancelledTouchDragOfABlockWritesNothing`, `aCancelledTouchResizeWritesNothing`,
     `aCancelledDragOfAnAllDayChipWritesNothing`, `aCancelledDragOnEmptyGridOpensNoDialog`.
     Control `aCancelledPressOnABlockOpensNothing` passes. The test framework's own `cancel()` does nothing on
     desktop, so these call the scene's `cancelPointerInput()`.
2. **Acceptance 6 / rotation: the week view is unusable in landscape.**
   - 780 x 360 dp, default font: **30 dp** of the time grid are visible with the whole window (6 dp in a
     336 dp window, i.e. with a status bar); at 2x font **0 dp**. Switches, title, day headers and the all-day
     row take the height and only the grid scrolls, so timed items cannot be seen, added or dragged.
   - The calendar's Day view is the same: in a 336 dp window only the header, the cascade switch and the word
     "Schedule" show (screenshot only, no test).
   - The manifest does not lock orientation.
   - Test: `inLandscapeTheWeekStillShowsAtLeastAnHourOfTheTimeGrid` (the 96 dp threshold is the Tester's).
3. **Minor: a "+1 day" line dragged down moves earlier.** Cascade off, line at 00:00 +1 day, drag down 30
   minutes: it lands at 23:45 the same day. `CalendarGrid.movedStart` clamps to 1425 even when the block already
   starts later. Test: `draggingAPlusOneDayLineDownNeverMovesItEarlier`.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| 1. Month dots and recurring habits over 42 days | `TesterCalendarReferenceTest` | pass | 160 random histories against a reading of the raw rows: 15,594 lines, all four rules, ended and doubled schedules, day start 00:00/02:00/02:30/04:00, DST months in several zones, year boundary, 29 Feb, +1 day, skipped, moved, archived, deleted, trashed project. The observed range followed 720 writes |
| 2. 30-minute slot at 14:00 | developer's test, `everyEntryPoint*` | pass | With cascade on, a slot that overlaps an earlier line is placed after it (same as Today) |
| 3. Drag to another day, Undo, cascade on/off | `cascadeOnPushes…`, `draggingAProjectedOccurrence…`, `movingACopyBack…` | pass | Completed drags behave; cancelled drags are failure 1 |
| 4. Habit on a day that has it is refused | developer's test, `tickedAndSkipped…` | pass | |
| 5. Day start 02:00 | `dayStartTwoMoves…`, reference | pass | Moves clamp at 01:45 and stay on the logical day |
| 6. Dark mode, 2x font, 48 dp targets | developer's test, screenshots, landscape test | **fail** | Portrait is usable; landscape is failure 2 |
| D39 past dates, tap opens the day | `everyEntryPointAddsTo{ThePast…,Today,TheFuture…}` | pass | 9 entry points x 3 dates: month +, long press, FAB; day FAB; week all-day, tap, long press, drag (upwards), FAB. Prefilled start and length right; cancel writes nothing; a habit starts on the date for all four repeat kinds |
| D41 three titles then +N | developer's test, screenshots | pass | |
| From Plan list | `fromPlanList…` | pass | Uses date, start and length; cancel writes nothing |
| Carried T-017 fix | `TesterCalendarCarriedFixTest` | pass | |
| Trashed project hidden; no schema change | reference; diff | pass | |

## Other checks
- Browsing: after heavy use of all three views (14 months back, 28 forward, 8 weeks back, keys, swipes, item page
  and back, quick add and From Plan cancelled) every database file is byte-identical.
- Swipes that start on a block or chip scroll and write nothing; a click opens the item and Back returns to the
  same week; a 1 px mouse jitter still opens it.
- List | Calendar keeps the list's day; arrows and T work in all views, also after dialogs, and keys typed in the
  title field stay there; saved state restores mode, view and day (own save/restore harness, desktop's
  `StateRestorationTester` is not implemented). An open quick add is lost on recreation (also true before T-016).
- Load: 4,040 items, month of 450 lines read in 36-79 ms; month, week, previous week, month on screen in 0.8 s.
- Release build passes; `check_release_dex.py`: 0 required items missing. `release-mappings/0.1.1-mapping.txt`
  is the same blob as on `main`. Certificate SHA-256 `2029dbde…acae74` matches README. No signing change;
  versionCode 2 / 0.1.1 unchanged.
- `./gradlew check --rerun-tasks`: green once before the Tester tests; with them, repeated runs fail on the same
  6 tests only (519 tests, 4 skipped), no flakes. ktlint and detekt are clean.

### The developer's "mouse click after a finger drag" note
Harness artifact. It also happens after a plain finger tap on the grid (no drag code involved), and not when the
gesture and the click use the same pointer type. It cannot happen on a device: an Android dialog is its own
window, so its clicks never reach the activity, and the Windows build gets no touch pointer type.

## Clipping and small observations (not counted)
- 360 dp, default font: about four week columns show; block times are cut at the right edge ("09:00-10:0").
- 360 dp, 2x font: two columns; title is only "Dec 21"; titles break inside words ("Stretchi/ng", "Buy gro/ceries");
  month chips read "Stretc"; block times cut.
- In the week's all-day row, the column with the most chips has no empty space, so a tap cannot add there (with a
  daily untimed habit that is every day). The + button and month "+" still work.
- Resize is measured from the stored length, not the drawn one: pulling a 5-minute block (drawn as 30) down by
  30 minutes changes nothing visible.

## Edge cases run
- [x] Midnight and DST boundary
- [x] Week-start setting (month grid is Monday first for 2026-2030)
- [x] Empty day / empty week
- [ ] Duplicate then edit original (no copy path changed)
- [ ] Timer running across midnight (no timer path changed)
- [x] Tombstoned item reappears? (no)
- [ ] Sync properties (no sync or schema change)

## Known issue, not counted
Undo move reopens a previously ticked line as OPEN (`planning/DayEdits.kt:85`), against behaviour-rules 5. The
calendar refuses to drag ticked lines, but dragging a moved copy back after such a move goes the same way.

## OPEN QUESTIONS (spec ambiguity)
- Skip and then unskip the only ticked day of an imported done task: it stays marked done with no ticked day (the
  board's wording, carried fix). Intended?

---

# Round 2

Verdict: **PASS** · Acceptance passed: **6/6** · Tested `e059fe1` + the Tester tests in `f45797d`

Checks on `f45797d`: `./gradlew check --rerun-tasks --continue` twice, both green (541 desktop tests, 4 skipped;
168 Android host tests; lint, ktlint, detekt). `scripts/gate.sh` green, but see the gate finding below. No flakes.
No production file, script or build file edited. Not run on a phone or emulator.

## The four fixes
| Fix | Result | How checked |
|---|---|---|
| `ffceecf` a cancelled drag writes nothing | pass | the four round 1 `aCancelled...` tests and the control; new: cancelled drag of a ticked block |
| `8170547` landscape | pass | round 1 test (130 dp of grid at 780x360); 640x360, 915x412, 560x336, 640x336 at 2x: switches, arrows, header, chip and FAB at least 48 dp and on screen, a finger drag moves a block; own screenshots |
| `e4d8cab` "+1 day" drag | pass | round 1 test; new: mouse and finger drag down write nothing; sideways with a slip keeps 00:00 +1 |
| `e10d3b2` D51 | pass | below |

## D51 attacks (`planning/TesterUndoMoveTickTest.kt`)
- 160 random histories of 70 steps (tick, untick, skip, move, calendar drop, Undo move, move back, remove, add,
  copy item/day/week, import, project delete): 952 moves, 274 of ticked lines, 188 ticked undos, 443 refusals.
  Every MOVED row holds the completion time it had; the arriving line is unticked; every Undo gives back exactly
  that; a refused Undo writes nothing.
- Differential: with `completed_at` blanked on every MOVED row, stats, minutes, streaks, quota, day plans, calendar
  range, backlog, project tree, history, item detail, done ids and import preview are identical. Nothing treats a
  MOVED line as done.
- Exact counts before, while and after moving ticked habit, quota, task and subtask lines.
- Chain A->B->C, C back to A refused, undo from the end; tick or skip on the new day refuses every way back
  (snackbar Undo "Can't undo" and drag back, in the UI).
- Copies from and onto a moved ticked day carry no tick. Running timer and logged time unchanged. Import (D47)
  neither counts nor flips the MOVED row. A MOVED row without a completion time (0.1.1) reopens as open; the golden
  databases hold such a row.
- Two replicas: the kept completion time arrives in any order with duplicates, Undo on the second replica ticks
  again and converges back; 300 concurrent histories converge.

## Outdated test changed (D51)
`ui/TesterCalendarUiTest.tickedAndSkippedBlocksAreNotDraggedToAnotherDay`, renamed
`aSkippedBlockStaysAndATickedOneMovesUntickedAndUndoTicksItAgain`.

| Old | New |
|---|---|
| Drag ticked block, await "Untick it first" | Skipped drag first: same drag, same "Unskip it first", same `assertEquals(before, files())` |
| Drag skipped block, await "Unskip it first" | Then drag the ticked block: it moves, arrives unticked with the same start and length; old line is MOVED and keeps the completion time; other tables and other items' rows unchanged |
| `assertEquals(before, files())` for both | Snackbar Undo: the line equals the ticked one (all fields); every row of item, project, schedule, settings, day_setting, occurrence, time_entry is as before, plus only the tombstone of the dragged-away copy |

No other existing test line was removed or changed. Added: `tables()` on the harness and three UI tests.

## Gate finding: a false GATE GREEN is possible (not part of T-016; affects every task)
Reproduced with one failing test (the outdated one, before changing it):
1. `bash scripts/gate.sh`: RED, five times in a row here, also after `check --rerun-tasks --continue`.
2. `./gradlew clean`, then `bash scripts/gate.sh`: **GATE GREEN in 2 s**. `:shared:desktopTest FROM-CACHE`,
   `:shared:allTests` passed, while the restored XML says 528 tests, 1 failure.
3. `bash scripts/gate.sh` again: **GATE GREEN** (`desktopTest UP-TO-DATE`).

Cause (seen with `--info`): with `allTests` in the graph the Kotlin plugin lets `desktopTest` succeed with failures,
so Gradle stores it in the build cache ("Stored cache entry"). Only the plugin's marker in
`shared/build/test-results/kotlin-test-tasks-state.bin` ("has failed previously") forces a rerun. Without that file
(clean, new build directory) the cached run is restored, no test listener fires and `allTests` passes. The
orchestrator's two RED runs presumably had the marker. Until fixed, trust only `check --rerun-tasks`. Possible fix (not tried):
in `gate.sh` run `check --rerun-tasks`, or switch off caching and up-to-date checks for the test tasks.

## Release
`assembleRelease --rerun-tasks` passes; `check_release_dex.py`: 0 required items missing.
`release-mappings/0.1.1-mapping.txt` is the same blob as on `main`. The APK certificate SHA-256 `2029dbde...acae74`
matches README. No change since round 1 to signing, version (2 / 0.1.1), schema, scripts or build files.

## Notes, not counted
- **For T-012 (sync):** a merge of two devices can leave an open line that still has a completion time (13 of 300
  concurrent histories). Seen directly: B ticks, A later skips and unskips, merge: open with `completed_at`; move,
  Undo move: DONE. No sync transport exists, so the app cannot reach this today. A guard in `DayEdits.move` (keep
  `completed_at` only when the status is DONE) would close it.
- A skipped line moved by menu comes back open after Undo move, not skipped. Same as before D51.
- Month view on its side at 640 dp: the title is cut ("Decembe..."), and it opens on the first weeks, so late-month
  days (today on 24 Dec) need a scroll. A 560x336 split window shows 58 dp of the week grid.
- By reading `CalendarGrid.movedStart`, not tested: dragging a line at 02:00 "+1 day" up a little lands at 23:45.

## OPEN QUESTIONS (spec ambiguity)
- D51 says Undo move brings a line back "exactly as it was". Should a skipped line that was moved by menu come back
  skipped rather than open?
- Round 1's question stands: skip then unskip of the only ticked day of an imported done task leaves it done with no
  ticked day. Intended?
