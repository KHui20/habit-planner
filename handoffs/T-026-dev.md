# T-026 — Dev handoff (round 1, code and tools part)

Branch: `t-026-release` · Gate: green (`bash scripts/gate.sh`, on commit `88324e8`). After it, one assertion in
`CalendarUiTest` was tightened (`hasVisualOverflow`); that class, ktlint and detekt were run again, green.

`coordination/`, `docs/`, `README.md` and `Tester*` files are not touched. The behaviour-rules §6 wording,
the README and the white paper export are the Orchestrator's part.

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test / proof |
|---|---|---|
| F-14: a component is found wherever its `android:name` stands | `tools/check_release_dex.py:75` reads the manifest as XML: `application` (name, appComponentFactory, backupAgent), activity, service, receiver, provider, activity-alias (targetActivity), startup initializers | Shown by hand, below (the script has no test suite) |
| Release mappings committed gzipped | `androidApp/build.gradle.kts:79-96`; `release-mappings/0.1.1-mapping.txt.gz`; the checker takes `.txt` or `.gz` (`tools/check_release_dex.py:34`) | Shown by hand, below |
| `versionName` 0.2.0 (`versionCode` 3) | `androidApp/build.gradle.kts:36-37`, `AppInfo.kt:5`, `desktopApp/build.gradle.kts:34` | `aapt dump badging`: versionCode 3, versionName 0.2.0 |
| Release check in CLAUDE.md | Ordinary `assembleRelease`: signer SHA-256 `2029dbde…acae74` (planner.jks, matches README); dex check 3849 classes, 0 missing; golden-database tests are part of the gate | |
| Polish (a): `+1 day` block dragged up lands at 23:45 (real) | `ui/model/CalendarGrid.kt:88-89` | `CalendarGridTest.aBlockPastTheEndOfTheDayStaysUntilADragUpReachesTheDay`, `CalendarUiTest.draggingAPlusOneDayLineUpALittle…` |
| Polish (b): month title "Decembe..." at 640 dp landscape | `ui/CalendarScreen.kt:303-327` | `CalendarUiTest.aLandscapePhoneShortensTheMonthInsteadOfCuttingIt` |

### F-14, before and after
Input: a release APK built in a throwaway worktree with this added to the manifest (no such class exists):
`<service android:name=".GhostService" android:label="@string/app_name" android:exported="false" />`.
`apkanalyzer` prints `android:label` first.
- Old checker: `0 required item(s) missing`, exit 0.
- New checker: `MISSING com.kyle.planner.android.GhostService`, exit 1 (with the `.txt` and with a `.gz` mapping).

On the real APK the new checker lists the same kinds of component as before and passes. The manifest comment
"Keep android:name first" is removed.

### Gzipped mappings
- 0.1.1: SHA-256 of the old `.txt` and of the unpacked `.gz` are both `bd0d9c65…f0dd5de`; 39,971,889 → 2,791,621
  bytes. The old blob stays in git history (no rewrite).
- `copyReleaseMapping`, run in the throwaway worktree: a different mapping saved for the version → build fails,
  file unchanged; none saved → written, unpacks to the build's `mapping.txt`; the same one saved → left as it is;
  written twice → identical bytes.
- No 0.2.0 mapping is saved or committed.

### Polish
- (a) The old code turned 02:00 "+1 day" into 23:45 the same day (the new UI test failed with exactly that).
  Only a time on the day itself can be set, so the block now stays until the drag up reaches the day.
  Dragging down and sideways behave as before. One assertion of the old grid test expected the jump and is changed.
- (b) The month title is shortened ("Dec 2026") whenever the long one does not fit its space. The week title is
  unchanged.

## Files changed
Production and tools:
- `tools/check_release_dex.py` — F-14, gzipped mapping
- `androidApp/build.gradle.kts` — version, gzipped mapping task
- `androidApp/src/main/AndroidManifest.xml` — obsolete comment removed (no manifest change)
- `shared/src/commonMain/kotlin/com/kyle/planner/AppInfo.kt` — version
- `desktopApp/build.gradle.kts` — version
- `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/CalendarGrid.kt` — polish (a)
- `shared/src/commonMain/kotlin/com/kyle/planner/ui/CalendarScreen.kt` — polish (b)
- `release-mappings/0.1.1-mapping.txt` → `0.1.1-mapping.txt.gz`

Tests:
- `shared/src/commonTest/kotlin/com/kyle/planner/ui/model/CalendarGridTest.kt`
- `shared/src/desktopTest/kotlin/com/kyle/planner/ui/CalendarUiTest.kt`

## How to run
```
bash scripts/gate.sh
./gradlew :androidApp:assembleRelease
python3 -I tools/check_release_dex.py androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/mapping/release/mapping.txt
# handed-out build only: ./gradlew :androidApp:assembleRelease -PsaveReleaseMapping
```

## Addressed from previous test report
- None (first round).

## Known limits / follow-ups
- README (the "release-mappings" text and the retrace command) still names `.txt`. R8's `retrace` does not read
  `.gz` (tried: "Unable to parse mapping file"), so it has to say: unpack first, outside `release-mappings/`, e.g.
  `zcat release-mappings/0.1.1-mapping.txt.gz > /tmp/mapping.txt`, so that the 40 MB file is not committed again.
- Polish (b) is fixed only as far as a few lines go. Measured on desktop for "Dec 2026" (needed / available):
  640 dp at default text 79/99, fits. Still cut: 600 dp at default text 79/59, and 640 dp at text size 1.3 or 2.0,
  about 102/86. A full fix means changing the shared landscape row.
- Polish (a): a `+1 day` block cannot be dragged to another time that is still past the end of the day (nor could
  it before).

## OPEN QUESTIONS
- None.
