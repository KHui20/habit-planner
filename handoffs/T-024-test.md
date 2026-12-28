# T-024 — Test report (round 1)

Verdict: PASS · Gate: green, twice (`bash scripts/gate.sh`) · Criteria passed: 2/2

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Settings → Export time log; range defaults to current Monday–Sunday; one row per time entry with the nine columns; UTF-8, RFC 4180; Android share sheet; desktop save dialog | `TesterExportUiTest`, `TesterExportRoundTripTest`, `TesterExportFilesTest`, dialog driven under Xvfb, release APK inspection | pass | The share sheet itself is phone only |
| Round trip: parse the CSV and compare with the time log row for row (commas, quotes, line breaks, +1 day) | `TesterExportRoundTripTest` | pass | Own CSV reader, own SQL oracle, no planner query or mapper |

White paper acceptance 4 (timed, manual and +1-day entries; awkward titles) passes.

## What was attacked
- **Round trip:** 150 random histories, 11,927 rows compared (617 running timers, 905 unnamed, 135 purge stubs): names with
  commas, quotes, CR, LF, tab, apostrophes, formula starts, emoji, U+2028, U+FEFF; subtasks; renamed and deleted items and
  projects; 30-day purge; manual, running and deleted entries; seven time zones around their clock changes; day starts
  00:00–05:30. Every cell equals the raw tables; the order is day, start, id. The export left all seven checked tables as
  they were.
- **Formula guard:** 28 hostile names in item, project and parent columns. No cell starts with a formula character, and
  every name comes back, including ones that already started with apostrophes.
- **Stats:** by day and range the rows add up exactly; by item and day they are 0 or 1 minute over that day's own whole
  minutes. Stats' numbers equal the pre-change code (copied into the test) and the SQL oracle: unchanged.
- **Time:** repeated hour and spring gap, the same log read in Berlin and New York, +1-day lines at both range ends,
  default week before the day start and across New Year in another zone.
- **Read-only:** database directory byte for byte the same after an export, with a purge due and a timer running.
- **Threads and size:** every query of an export runs on the data dispatcher; 100,000 entries (10.5 MB) built in 1.1 s.
  File writes are on `Dispatchers.IO` (code reading).
- **Dialog:** From = To, wrong order and put right, Cancel then reopen, 320 dp at 2x font.
- **Desktop save:** `.csv` suffix, replace question about the suffixed name, failed save keeps what was there, no part
  file. The real `JFileChooser` driven under Xvfb (one-off harness, not committed): cancel, save, replace No / Yes /
  question closed, missing folder.
- **Android static (release APK):** `tools/check_release_dex.py` passes (0 missing, `FileProvider` under its own name);
  provider `exported=false`, `grantUriPermissions=true`, authority `com.kyle.planner.exports`; the only path is
  `cache-path exports/`; no storage permission (permissions unchanged); only a read grant in the intent; the cache folder
  holds only the latest export. Signed with the `planner.jks` certificate (README SHA-256). No log calls in main code.
  `keystore/` and `release-mappings/` identical to `main`. No Robolectric in the project, so no Android runtime test.

## Gate
Run 1: green, 879 tests, 0 failures, 4 skipped (the deferred D17 sync tests, ignored before this task). Run 2: green, the same counts.

## Edge cases run
- [x] Midnight and DST boundary
- [x] Week start Monday
- [x] Empty day / empty range
- [ ] Duplicate then edit original (not touched by an export)
- [x] Timer running across midnight / still running
- [x] Tombstoned rows (deleted entries left out, deleted items' time kept, D45, D57)
- [ ] Sync properties (no schema, merge or write change)

## Failures
None.

## Observations (not failures)
1. Stats "Minutes by item" can differ from an item's summed rows by up to 1 minute per day with time (documented in the
   dev handoff; by day and in total they are exact). For the same reason a row can show 1 minute more than end − start.
2. A manual "Log time…" entry on another day has start and end of when it was typed, so they do not fall on its logical
   date (stored data, documented).
3. The formula guard covers the first character only: ` =1+1` (leading space) is written as typed, and in a spreadsheet
   using `;` as separator a `;=` inside a name could start a cell (the latter is in the dev handoff).
4. Desktop on Linux/macOS: the saved file gets owner-only permissions (`-rw-------`), also when it replaces a more open
   one, because it starts as a temporary file. No effect on Windows. T-011.

## Only a phone can verify
- The share sheet opens (not "No app on this phone can receive the file": the app looks for receivers first, which depends
  on Android's package visibility), and Drive / Gmail receive a readable file with the right name.
- The `FileProvider` works at run time in the R8 build; nothing asks for storage access.
- Sheets / Excel show accents, emoji and multi-line names.

The phone test in `handoffs/T-024-dev.md` can be followed as written ("Log time…" is in the row's ⋮ menu); it needs the
build from this branch or later installed over the current app.

## OPEN QUESTIONS (spec ambiguity)
- None blocking. Optional for Kyle: should a manual entry's start and end be left empty, since they are only when it was
  typed (observation 2)?

## Round 2 (D62)

Verdict: PASS · Gate: green (one run) · Criteria passed: 3/3 (the two above and D62)

| Criterion | Test(s) | Result |
|---|---|---|
| (D62) manual entries have empty start and end; every other column as for timed entries | `TesterExportRoundTripTest` (3,140 manual rows of 11,927), `TimeLogExportTest.aManualEntryHasNoStartOrEnd…` | pass |

Expectations changed in `TesterExportRoundTripTest` (manual rows only):

| What | Old | New |
|---|---|---|
| start cell of a manual row | stored start, formatted | empty |
| end cell of a manual row | stored end, formatted | empty |
| start cell names the stored instant (to the second) | every row | timed rows |

Added: the histories must hold more than 1,000 manual rows.

- Unchanged, against the same raw-table oracle: every other cell, timed rows' start and end, the order (day, stored start,
  id, also for manual rows), minutes, Stats by day and item, no writes.
- The production change since round 1 is in `TimeLogExport.kt` and `TimeLogCsv.kt` only: no schema, query, data or Stats
  code.
- `bash scripts/gate.sh`: green, 880 tests, 0 failures, 4 skipped (D17). It took 21 min against about 13 in round 1; the
  existing Compose UI tests ran slowly but all finished.
- Release APK builds; dex check 0 missing; `planner.jks` certificate; `keystore/` and `release-mappings/` as on `main`.
- Phone test step 3 (manual row has empty start and end, the timer's row has both) can be followed.

Observation 2 and the optional question of round 1 are settled by D62. Observations 1, 3 and 4 stand.

## OPEN QUESTIONS (round 2)
- None.
