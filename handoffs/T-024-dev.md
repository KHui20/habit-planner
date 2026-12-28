# T-024 — Dev handoff (round 2, D62)

Branch: `t-024-export` · Gate: **red**, only from 1 Tester test that predates D62 (see "Round 2"). `check --rerun-tasks
--continue`: that one failure and no other (tests, ktlint, detekt, lint). Release APK builds; dex check 0 missing.

Short paths: `C` = `shared/src/commonMain/kotlin/com/kyle/planner`, `A` = `shared/src/androidMain/kotlin/com/kyle/planner`,
`D` = `shared/src/desktopMain/kotlin/com/kyle/planner`. Tests: `ET` = `shared/src/desktopTest/.../planning/TimeLogExportTest.kt`,
`UI` = `.../ui/ExportUiTest.kt` (real `App`, real database file; a recorder stands in for the dialog), `FT` = `.../ui/ExportFilesTest.kt`.

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test |
|---|---|---|
| Settings → Export time log | `C/ui/SettingsScreen.kt:117`, `C/ui/ExportSection.kt:25` | UI (all) |
| Date range, default current Monday–Sunday (of the logical today, so day start applies) | `C/ui/ExportSection.kt:37-38`, dialog `:74` | UI `thisWeekIsExportedByDefault` |
| End before start: message, Export disabled; service refuses too | `C/ui/ExportSection.kt:101`, `C/planning/ExportService.kt:27` | UI `anEndBeforeTheStart…`, ET `anEmptyRange…` |
| Empty range: a message, nothing is written or shared | `C/ui/ExportSection.kt:69` | UI `aRangeWithNothingLogged…` |
| One row per time entry, the same entries Stats counts | one shared selection `C/planning/TimeStats.kt:18` (used by both Stats sums, `:38`, `:49`), over the same query `selectForTotals` (`C/planning/ExportService.kt:32`) | ET `everyRowOfTheTimeLog…` |
| Columns: logical date, item, kind, project, parent task, start, end, minutes, manual | `C/planning/TimeLogCsv.kt:14,25`, `C/planning/TimeLogExport.kt:48` | ET |
| Manual entries: start and end empty, every other column as for timed ones (D62) | `C/planning/TimeLogExport.kt:68-69` (export only; data and Stats untouched) | ET `aManualEntryHasNoStartOrEnd…`, round trip; UI `thisWeekIsExportedByDefault` |
| Deleted items' entries (D45); names from stubs (D57); "Deleted item" only with no row | `C/planning/ExportService.kt:38,43` (all rows), `C/planning/TimeLogExport.kt:48-78`, project via nearest parent `:101` | ET `deletedAndPurgedItems…` |
| Minutes add up to Stats | `C/planning/TimeLogExport.kt:82` | ET `minutesAddUpToStats…`, `manyEntriesKeepTheirSum` |
| UTF-8, RFC 4180 quoting | `C/planning/TimeLogCsv.kt:25,84` | ET (strict parser) |
| Times unambiguous across midnight and DST | `C/planning/TimeLogCsv.kt:61` | ET `offsetsWestOfUtc…`, repeated hour and +1 day in `everyRow…` |
| Formula injection neutralised, reversibly | `C/planning/TimeLogCsv.kt:55` | ET `formulaNamesAreNever…` (+ reversal in round trip) |
| Read-only | only `select` queries, `C/planning/ExportService.kt:28-50` | ET (`total_changes()` unchanged) |
| Very large ranges off the UI thread | `C/planning/ExportService.kt:28`; file writes `A/ui/ExportTarget.android.kt:37`, `D/ui/ExportTarget.desktop.kt` (`Dispatchers.IO`) | ET `manyEntries…` (5,000) |
| Android share sheet, content URI, read grant only, no storage permission | `A/ui/ExportTarget.android.kt:30-58`, `androidApp/src/main/AndroidManifest.xml:49`, `res/xml/export_paths.xml` | phone only |
| Old export files cleaned up | `shared/src/jvmShared/.../ui/ExportFiles.kt:10` (cache/exports holds only the latest) | FT `theCacheKeepsOnly…` |
| No share target / write failure: a message | `A/ui/ExportTarget.android.kt:38,49,55`, `C/ui/model/ExportMessages.kt` | UI `aFailureAndNoShareTarget…`, FT `aFailedSave…` |
| Desktop save dialog, overwrite confirmation, `.csv` suffix | `D/ui/ExportTarget.desktop.kt:27-90` | FT (suffix, replace only after yes, failed save keeps the old file); the dialog itself is not clicked by a test |
| Round trip: parse and compare row for row (commas, quotes, line breaks, +1 day) | | ET `everyRowOfTheTimeLogComesBackFromTheFile` |

Gate extras: release APK builds; `tools/check_release_dex.py` passes (0 missing) and lists `androidx.core.content.FileProvider`
among the manifest components. No schema, version or Tester-file change (one Tester test predates D62, below). No new library: `androidx.core` 1.18.0 (FileProvider)
was already on the classpath, through `activity-compose`.

## The file
`planner-time-log_<from>_to_<to>.csv`, rows ordered by logical date, then the entry's stored start (for a manual row that
is the time it was typed less its minutes, which the file does not show).

| Column | Content |
|---|---|
| logical date | `yyyy-MM-dd`, the day of the line the time was logged on (what Stats uses) |
| item / kind | title; `task` or `habit`. An item with no row at all: `Deleted item`, kind empty |
| project | name of the item's project, else of its nearest parent's; else empty |
| parent task | title of the immediate parent; else empty |
| start / end | `2026-12-24T10:00:00+01:00`: wall-clock time in the app's time zone plus the UTC offset at that instant. Both are empty for a manual entry (D62). End is empty for a running timer |
| minutes | whole minutes, see below |
| manual | `yes` / `no` |

- **BOM:** included, because Excel on Windows reads a CSV without one in the ANSI code page and garbles non-English letters.
- **Line ends:** CRLF. Line breaks inside a name are kept as typed, inside quotes.
- **Formula guard** (item, project, parent task): a name starting with `= + - @`, tab, CR, LF or a full-width `＝＋－＠`
  gets one apostrophe in front. So does a name that is already apostrophes followed by one of those. To reverse: if a cell
  is one or more apostrophes followed by such a character, drop one apostrophe. Excel shows the apostrophe.
- **Running timer:** Stats counts it up to now, so the export does too: a row with an empty end and the minutes so far.

## Minutes and reconciling with Stats
Stats drops the leftover seconds once per day (per day's sum), not per entry. The export does the same: an entry gets its
own whole minutes, plus 1 when the leftover seconds of that day's earlier entries make up a minute.
- **By day and for the whole range: exact.** The rows of a day add up to that day's bar (and the Today card); all rows add
  up to the range total.
- **By item: may differ by a minute.** Stats' "Minutes by item" drops seconds once per item over the range, a different
  rounding that cannot always agree with the per-day one. The export's sum for an item is off by at most 1 minute per day
  that item has time.

## How to run
```
bash scripts/gate.sh
./gradlew :desktopApp:run
./gradlew :androidApp:assembleRelease && python3 tools/check_release_dex.py \
  androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/mapping/release/mapping.txt
```

## Only a phone (or Windows PC) can verify
- The share sheet opens, the chosen app receives a readable file with the right name, and nothing asks for storage access.
- The R8 release build's FileProvider works at run time (the dex and manifest check is static).
- Excel / Google Sheets show accents, emoji and multi-line names correctly.
- Windows: the save dialog's look, the replace question, and the message when the file is open in Excel.

## Phone test
1. Log 25 min by hand on a task named `Test, "quotes"` that is in a project, and run a timer on a habit for 2 minutes.
2. Settings → Export time log. Dates show this Monday and Sunday. Tap Export.
3. The share sheet opens. Send it to Drive (or email it to yourself) and open it: one row per entry, the name intact.
   The 25-minute row you logged by hand says `yes` under manual, has 25 minutes, and its start and end are empty; the
   timer's row has both.
4. Export again with a timer running: its row has a start and an empty end.
5. Set From and To to a day with nothing logged: a "nothing to export" message, no share sheet.
6. Set From to after To: a red message and Export is greyed.
7. Set From to six days ago and To to today: each day's minutes add up to the bar in Stats → "Minutes, last 7 days".

## Known limits
- A manual "Log time…" entry stores only when it was typed, so the export leaves its start and end empty (D62).
- Stats refreshes when data changes, so with a timer running its number can lag the export by the time since then.
- The latest export stays in the app's private cache until the next export (or Android clears the cache). It is not in
  Android backup.
- In an Excel set to `;` as list separator, a comma-separated file does not split into columns (use Data → From Text/CSV).
  A name containing `;=` could then start a cell of its own; the formula guard covers the start of a name only.

## Round 2: D62
Changed in the export only: `TimeLogRow.start`/`end` are null for a manual entry and the CSV writes them empty.

One Tester test now fails, not edited: `TesterExportRoundTripTest.randomHistoriesComeBackRowForRowAndStatsAgree`, whose
oracle expects start and end on manual rows. Checked with a temporary edit of that oracle (manual rows expect both
empty; then restored): all `TesterExport*` tests pass.

## OPEN QUESTIONS
- None blocking.
