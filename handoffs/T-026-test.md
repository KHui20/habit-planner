# T-026 — Test report (round 1)

Verdict: **PASS** · Gate: green · Criteria passed: 2/2 · Scope: changes since `42d6774` only

## Criteria
| Criterion | Proof | Result | Notes |
|---|---|---|---|
| F-14 fixed; release mappings committed gzipped; behaviour-rules §6 reworded per D34 | checks below | pass | |
| README matches the real build and release steps; white paper export refreshed; `versionName` 0.2.0; CLAUDE.md release check passes | checks below | pass | Two wording points in the docs, below |

## Checks
- **F-14:** the checker was run through a stand-in `apkanalyzer` that adds a service, a receiver and an alias target that
  do not exist, with `android:name` not first. New checker: all three `MISSING`, exit 1, with the plain and the gzipped
  mapping. The `42d6774` checker saw none of the three (it reported only the alias' own name, which is no class). On the
  real APK: 3849 classes, 0 missing. Its manifest reader also finds the `application` and `meta-data` entries.
- **Gzipped mappings:** `0.1.1-mapping.txt.gz` unpacks byte-identical to `origin/main`'s `.txt` (SHA-256
  `bd0d9c65…f0dd5de`). In a throwaway worktree `-PsaveReleaseMapping` wrote the 0.2.0 file equal to the build's
  `mapping.txt`, a second run left it unchanged, and a different file made the build fail and was kept.
- **§6** matches `Lines.copyTo` (start, length, day offset kept; status, completion, time entries not). §10's five new
  columns match `2.sqm`.
- **Release check:** ordinary `assembleRelease --rerun-tasks` and the dex check pass; `versionCode` 3, `versionName`
  0.2.0; signer SHA-256 `2029dbde…acae74` matches the README; `keystore/` identical to `origin/main`; golden databases
  v1, v2 and v3 are in the gate and green.
- **README:** SDK platform, build-tools, wrapper version and the Gradle task names exist as written; mapping and checker
  usage match the build script and tool.

## The "+1 day" drag fix (`TesterDragFixTest`, 7 tests)
- Arithmetic against the old function over all 48 day starts, starts every 5 minutes over two days and drags up to two
  days either way: it differs only where a block that starts past the end of its day is dragged and still has not
  reached the day. No drag moves against its direction or further than the drag (plus snapping).
- Real week view, day starts 00:00, 02:00, 04:30 and 12:00, cascade on and off: drags up of 15, 30 and 110 minutes and
  down write nothing and add no Undo step; a sideways drag with an upward slip moves the day and keeps time and "+1 day";
  a drag up onto the day sets exactly the dropped time. Undo restores every live occurrence row; Redo repeats it.
- Cascade on, dropped onto a taken time: the line goes after it, the other line stays, one Undo restores all.

## Month title
At 9 screen sizes, 4 text sizes and 3 views no size is cut that was not cut before; three month cuts are gone. "Dec 2026"
is still cut at 600 dp and at larger text on its side, as the developer lists.

## Docs: statements that are wrong or incomplete (not edited)
1. `docs/white-paper.md`, Undo row: "History lasts while the app process lives, so Back or Home does not clear it
   (D64)". `MainActivity.onDestroy` clears it whenever the activity finishes. On Android 8–11 (minSdk 26) Back on the
   first screen finishes it, so Undo history is lost; on Android 12+ the sentence holds. D64 has the same wording. From
   code and platform behaviour, not run on a device.
2. `README.md`, "Decoding a release crash": the unpack step uses `zcat` and `/tmp`, which plain Windows lacks, although
   the text goes on to give the Windows `retrace.bat`. The 0.2.0 mapping it names exists only once the handed-out build
   has been made with `-PsaveReleaseMapping` and committed.
3. `docs/white-paper.md`, "Open questions": "The answers are in `coordination/DECISIONS.md`". D2 and D6 (and D4) are
   still listed there as "assumed, unconfirmed".

## Observations (not failures)
- No 0.2.0 mapping is committed. The APK given to Kyle should be the one built with `-PsaveReleaseMapping` (D36).
- Older than this task: dragging a "+1 day" block up exactly 24 hours (02:00 "+1 day" to 02:00 on the day) does nothing,
  because the same clock time keeps the day offset (`Timeline.setTimeFrame`). No data changes.

## Gate
- `bash scripts/gate.sh` at `29aeda9`: green; 775 desktop tests (4 skipped, D17), 186 Android host tests, 0 failures.
- Not run on a device or emulator.

## OPEN QUESTIONS (spec ambiguity)
- D64 says Back does not clear Undo history. That holds only on Android 12 or later. Is Kyle's phone 12+ (then only the
  wording needs changing), or should Back keep history on older versions too?
