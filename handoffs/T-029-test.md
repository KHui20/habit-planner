# T-029 to T-032 — Test report (update 0.2.1, round 1)

| Task | Verdict | Criteria |
|---|---|---|
| T-029 arrows (D65) | **PASS** | 1/1 |
| T-030 original deletion date (D66) | **PASS** | 2/2 |
| T-031 tap on a Missed task (D68) | **PASS** (Android Back read, not run) | 1/1 |
| T-032 Day view grid (D68) | **PASS** | 3/3 |

Scope: changes since `4bd57e4`. No production code was edited.

## Gate and release
- `bash scripts/gate.sh` green at `d98c59b`: 805 desktop tests (4 skipped), 187 Android host, 0 failed. `34c75ad` then
  cut seeds and lines from two Tester classes to shorten the gate (and one comment changed after it); those classes and
  ktlint/detekt were run again, not the whole gate.
- Ordinary `assembleRelease` and the dex check pass (3857 classes, 0 missing). `versionCode` 4, `versionName` 0.2.1,
  signer SHA-256 `2029dbde…acae74`, `keystore/` identical to `origin/main`. Same permissions; no `.sq`, migration or
  golden file changed.

## The developer's three failing Tester tests
Confirmed: exactly those three of 130 Tester UI tests failed, each waiting for a list row in Day view. Updated to the
grid's blocks, chips and tick boxes. Added so that they cannot pass while the week is still showing: the week headers
must be gone, a swipe over the day grid stays in the byte-identical browsing test, and the trash test also rejects any
block, chip, ghost, tick box or "Moved"/"Deleted" text for the hidden rows.

## T-030
- The history fuzzer's snapshot now includes every trash date (worked out from the raw clocks) and each group's date,
  so all its Undo/Redo and replica runs check them. Passed.
- Random walk with days passing, Undo, Redo, process death and the purge (120 seeds: 3396 replays, 1636 rows purged):
  a user write dates what it deletes "now" and moves no other date; a replay restores dates exactly; nothing live was
  purged, nor anything under 30 days by its own date or the date of its group. Refusals only after a purge.
- Import that restores trashed rows, then Undo/Redo; parent restored alone; restore and delete again by hand (kept to
  day 30 of the new delete, to the millisecond rules of the purge); a second device fed the changes in order, reversed
  and shuffled agrees on every date. Projects, restart and the golden databases: existing tests, green.
- The trash screen prints no date, so "the trash shows it" is its place in the list and where "Show deleted" stops.

## T-032
- A day with habits, a met quota habit, five overlapping or back-to-back 1-minute blocks, subtasks two deep, done,
  skipped, "+1 day", moved, deleted and Missed lines: List and Day view hold the same lines.
- Every tick box can be scrolled wholly into view and, touched where it is, ticks only its own line; Undo restores the
  rows. What it stores equals what the list's box stores (all 24 lines). Sizes 360x740, 320x640 at 2.0x, 320x480 at
  1.3x, 568x320, 640x336 at 2.0x.
- No write from: long press and release on a box, block or chip; a shaky long press; swipes from any of them; a block
  dragged sideways, to an edge or up into the all-day lines; a chip put back; drags on Missed rows. A tap on the body of
  a block or chip opens the item and writes nothing.
- Move and resize of a 1-minute block at 07:05 snap, keep what they should and show what is stored. With cascade on a
  drop inside another block lands after it, as in Week view.

## T-029, T-031
- Arrows read from the drawn pixels: hidden points right, shown points down, project and subtask arrows, both ways;
  spoken labels unchanged.
- A finger on a Missed row far down the list opens that day from its top, writes nothing, and the task ticks there.
  "Move to today" stays on today and undoes.
- System Back is a no-op on desktop and there is no Android UI test harness: the handler was only read (enabled only
  after a Missed tap, in List view, away from today; no other handler is active there).

## Seen, not failures
- In Day view a press held on the tick box of a block or chip picks the line up instead of ticking it (let go without
  moving: nothing happens). Moving while held drags it, which Undo reverses. A list box would tick.
- "+1 day" lines sit below 24:00 without that label (noted by the developer).

## Phone checks
1. Tap a Missed task, then the system Back gesture: today's list. Repeat after opening the task's page and coming back.
2. Day view: tick a short block, scroll by swiping from a tick box, long-press a block and move it, then Undo.
