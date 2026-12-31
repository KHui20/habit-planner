# Behaviour rules verified at CP1 (0.1.0)

This is the oracle for recovering the code (T-019) and rebuilding the tests (T-020). Every rule
below was implemented and passed Tester verification before the source was lost, unless marked
**v0.2 change**. Sources: `coordination/DECISIONS.md`, `docs/spec/cp1-checkpoint-script.md`
(Script A steps A1–A28, Part B steps B1–B9), and the reports in `docs/history/agent-reports/`.
If recovered code disagrees with a rule here, do not guess: report it to the Orchestrator.

## 1. Days and time
- `LogicalDay(instant, tz, dayStart)` is the only source of "today" (D14). The day start setting
  (default 00:00, e.g. 02:00) governs Today, Missed, streaks, stats and timer attribution.
- A day start inside a DST gap shifts by the gap length (PD-12): 02:30 on a spring-forward day becomes 03:30.
- Weeks run Monday–Sunday (D5): copy week and weekly stats use ISO weeks.
- Time-zone override is a synced setting (`settings.time_zone`).

## 2. Items, occurrences and status
- Item kinds: TASK, HABIT. Items can belong to a project and have a parent (subtasks, any depth).
- Occurrence id = `itemId:yyyy-MM-dd` (D9), so a habit appears at most once per day, even across devices.
- Status: OPEN, DONE, SKIPPED, MOVED. A tick writes status + `completed_at` as one logical action.
- Unfinished tasks stay on their day as **Missed** with "Move to today"; nothing rolls over (D3).
  From 0.2.1, tapping a Missed row opens that day in List view (D68).
  Today's Missed lists stored open tasks only; recurring misses show on their own day.
- Sub-items are ticked manually; the parent never auto-completes and shows k/n (D12).
  Sub-items count toward completion % only via the parent's k/n.
- Recurrence rules: Daily, Weekdays (days of week), EveryNDays, TimesPerWeek. Future occurrences are
  generated on demand; a row is stored only when something is recorded for that day.
- Deleting a task deletes its subtasks; the UI confirms with the count. **v0.2 change (D25):** the
  delete is a soft delete shown under "Show deleted" and restorable for 30 days.

## 3. Timers and time log
- One timer runs at a time (D4 default); starting another stops the first.
- Pause = stop; resume starts a new time entry (A13: 1 min + 1 min = 2 min, not 3).
- A running timer survives the app being closed and reopened (A14, A27).
- Moving a line with a running timer stops the timer at the move instant, in the same transaction.
- Deleting an item with a running timer stops it at the delete instant (also when the delete arrives by sync).
- Manual "Log time…" accepts 1–1440 minutes; 0 is rejected ("Enter 1 to 1440 minutes").
  Reaching a habit's target highlights it but does not tick it (A15).
- Minutes are attributed per PD-4 (recover the exact rule from the stats code; see §8) and summed, never stored.

## 4. Time frames, placement and cascade (D15)
- Any item can have a start time and duration on a day (`planned_start`, `planned_minutes`);
  a timed item with no duration counts as 1 minute.
- **One placement function** (`Timeline.place`) serves every path: add, copy, snooze, move to date, add to day.
- Cascade ON (default for new days; per-day toggle in `day_setting`, default from `settings.cascade_default`):
  - gaps after an item travel with it;
  - resizing repacks downstream items back to back (B2);
  - drag-reorder keeps the day's first start and repacks with no overlaps (B3);
  - adding or snoozing a timed item into a day places it by the cascade rule (no overlaps).
- Cascade OFF: only the edited item changes (B4).
- Lines pushed past the end of the day keep their order and show "+1 day" (`start_day_offset`); they
  never wrap to the morning, including on copy.

## 5. Moves, snooze and Undo
- Snooze: one-tap **→** (tomorrow) and "Move to date…" (D11). The original line becomes MOVED with
  `moved_to`; it shows "Moved to …" and only an "Undo move" button (A21, B8).
- A MOVED line is never a free slot and refuses every write except Undo move, enforced in the
  service layer (including add-to-day on the same day and start timer).
- The move stores the lines it pushed on the target day (`occurrence.pushed`, JSON).
- **Undo move** restores the line exactly unless it was ticked on the new day. Pushed lines "settle":
  each untouched pushed line returns to the earliest free start at or after its old time, never later
  than where it is now, and lines added after the move never move. Any change to a pushed line's
  start or length counts as edited, and Undo leaves it. Undo never creates overlaps.
- Moving a moved-to line back to its original day is an Undo while the moved-to line is untouched;
  otherwise it is refused.
- **v0.2 change (D25):** "Moved to …" rows are hidden by default; "Show moved" reveals them.

## 6. Copy
- Copy item / Copy day / Copy week to a target date: copies keep the planned start, length and day offset; they drop status,
  completion and logged time (D34; the "no time copied" of A16, A18 means no logged time);
  a habit lands only once per day (D9); Copy week lands items on the same weekdays (A19).
- Copies skip items that are MOVED away on the target day. Placement uses the cascade rule.
- Editing a copy never changes the original (A17).

## 7. Plan list, projects and detail
- Master list of unscheduled tasks sorted by priority; projects → tasks → subtasks; "Today" and
  "Add to date…" put any task or subtask on a day (B5–B7).
- Item detail shows the breadcrumb project › parent › item; each part opens its page (B6).
- Back from item detail returns to the day you opened it from.

## 8. Stats
- Streaks per habit; a skipped day does not count against you (A23).
- Today card shows "k of n done"; weekly completion % ignores today until the day ends.
- The full PD-1..PD-16 rule list was in `docs/test-plan.md`, which was lost. Recover the exact rules
  from the `planning` stats code in the APK and the reports in `docs/history/agent-reports/`; list any
  rule you cannot reconstruct under OPEN QUESTIONS.

## 9. Change log and merge (single-device today, sync in T-012)
- Every write appends field-level change rows with a hybrid logical clock; last-writer-wins per field
  (`field_clock`); deletes are tombstones.
- The meta row (device id, last HLC) is created at database init. The HLC never moves backwards;
  a device whose clock ran far ahead shows a clock warning.
- Remote changes more than 24 h ahead of local time are quarantined and re-checked on every
  `applyRemote` / `retryQuarantined()`; each remote change gets an outcome (applied, quarantined, REJECTED).
- Local and remote writes use the same validators. Reads normalise merged state; a parent cycle
  created by a merge is broken at read time.
- Deferred to T-012 (D17): R3-1 cascade delete and `descendantCount` must follow the displayed tree;
  R3-2 a remote-tombstone timer stop must be capped at local now. D18: a subtask whose parent is
  deleted concurrently survives as a top-level task.

## 10. Platform
- Android: minSdk 26, targetSdk 36, compileSdk 37; applicationId `com.kyle.planner`; label "Planner".
- `Planner(...)` (the composition root) does disk I/O and must be built off the main thread.
- Schema v2 = the 11 tables in `docs/spec/schema-v2-from-apk.sql`; v1 → v2 added `occurrence.pushed`.
- Schema v3 (0.2.0) adds nullable columns only: `project.external_id`, `project.notes`, `item.external_id`,
  `item.done_override`, `item.reminder_minutes_before` (`2.sqm`).

## 11. Rules added in 0.2.0
This file records what was verified at CP1. The rules for the 0.2.0 features are decisions D38–D68 in
`coordination/DECISIONS.md` and the criteria on the board. Where one differs from a section above, the decision wins.

## 12. Rules added in 0.3.0
Repeating items: delete asks This one / This and following / All in series (D69, D72); changes ask which days they
apply to (D70). The criteria are under T-035 and T-036 on the board. Where one differs from a section above, the
decision wins. Schema v4 (`3.sqm`) adds nullable per-period columns on `schedule` and per-day columns on `occurrence`.
