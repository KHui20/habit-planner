# T-028 — Dev handoff (round 1)

Branch: `t-019-recover-source` · Gate: green (`bash scripts/gate.sh` → GATE GREEN; 197 desktop tests, 1 skipped = the
Tester's `@Ignore`d F-1 test; 109 Android host tests, 0 failures)

Commits (all pushed): `1a110e2` D24 backup/restore · `66e5b73` F-1/F-3/F-4 · `e447a55` R8 + mapping.

## Acceptance criteria → implementation

### R8 (D36)
| Criterion (verbatim from BOARD.md) | Where (file:line) | Check |
|---|---|---|
| **R8 (D36):** the release build is minified (code shrinking on; resource shrinking on only if it does not change any resource the manifest or code references). | `androidApp/build.gradle.kts:53-55` (`isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-android-optimize.txt` + `androidApp/proguard-rules.pro`); debug has no minify (`:48-50`) | Resource shrinking: `aapt2 dump resources` of the old unminified release vs the new one: 340 -> 173 resources. Everything the manifest names is kept (`mipmap/ic_launcher`, `ic_launcher_round`, `string/app_name`, `style/Theme.Planner`, `color/planner_background`, the 3 launcher drawables). What was removed is only library resources nothing reachable reads (notification templates `notification_*`, `call_notification_*`, window-embedding `attr/`, unused `m3c_*` strings such as time-picker, bottom-sheet, dropdown-menu, search-bar). R8 lists why each resource is kept in `androidApp/build/outputs/mapping/release/resources.txt` |
| Keep rules cover every entry point: manifest components, SQLDelight schema/driver classes, kotlinx-serialization serializers, Compose and AndroidX startup. | `androidApp/proguard-rules.pro:1-14`. Manifest components: AGP's generated aapt rules (not listed by hand). SQLDelight: explicit `-keep` of `PlannerDatabase`, `PlannerDatabase$*`, `com.kyle.planner.db.shared.**` (lines 10-12). Serialization, Compose, AndroidX startup, coroutines, JNI (`libandroidx.graphics.path.so`): consumer rules of the libraries (`configuration.txt` shows `kotlinx-serialization-r8.pro`, `androidx.startup`, the `native <methods>` rule) | See "Static verification" below. The app has **no `@Serializable` class** (JSON is parsed to the `JsonElement` tree in `RecurrenceJson`/`PushedJson`/`DbApplier`), so there is no app serializer to keep; the library's own are covered by its consumer rules |
| `missing_rules.txt` is empty or every entry is explained in the handoff. | R8 wrote **no** `missing_rules.txt` (`find androidApp/build -iname "*missing*"` is empty; the build prints no R8 warning, also with `--info`) | Only INFO lines "Proguard configuration rule does not match anything" from `proguard-android-optimize.txt` (licensing classes, `android.support.annotation.Keep`) and from the `animation` library's `-assumenosideeffects`; none from the app rules |
| Without a device, show by `dexdump`/`apkanalyzer` that every class the manifest names, the SQLDelight schema and `PlannerDatabase` implementation, and every `@Serializable` serializer survive; report APK size before and after. | `tools/check_release_dex.py` (new; uses `dexdump`, `apkanalyzer`, the mapping) | `python3 -I tools/check_release_dex.py androidApp/build/outputs/apk/release/androidApp-release.apk release-mappings/0.1.1-mapping.txt` -> **0 required items missing** (3,571 classes in the dex). Details below. Size: unminified release 9,549,059 bytes -> minified release **1,812,096 bytes** (-81 %); debug APK 13,458,779 bytes (0.1.0's APK: 13,438,588) |

Static verification (output of the script, summarised):
- **Manifest** (`apkanalyzer manifest print`): `MainActivity`, `androidx.core.app.CoreComponentFactory` (appComponentFactory), `androidx.startup.InitializationProvider` with its three initializers (`EmojiCompatInitializer`, `ProcessLifecycleInitializer`, `ProfileInstallerInitializer`) and `ProfileInstallReceiver` are in the dex **under their own names** with their public no-arg constructors (checked in `dexdump -f`).
- **ServiceLoader**: `META-INF/services` files are renamed by R8 consistently; both implementations (`AndroidDispatcherFactory` = Dispatchers.Main, `AndroidExceptionPreHandler`) are in the dex.
- **JNI**: `androidx.graphics.path.PathIteratorPreApi34Impl` and `ConicConverter` kept unrenamed, with the 7 `native` methods unrenamed.
- **SQLDelight**: `PlannerDatabase`, `PlannerDatabase$Companion`, `PlannerDatabaseImpl`, `PlannerDatabaseImpl$Schema` (create + the 1->2 migration), `PlannerDatabaseImplKt` present under their own names (kept by rule; without the rule R8 inlined and removed the `Schema` class, which behaves the same but I did not want the D24 migration code transformed); all 10 generated `*Queries` classes, `AndroidSqliteDriver` and `AndroidDriverFactory` present (renamed).
- **Serialization**: `Json$Default`, `JsonElement/Object/Array/Primitive/Literal/Null` and `JsonElementSerializer` present (renamed); `RecurrenceJson`/`PushedJson` present or merged into present classes.
- **Compose**: `AppKt` (merged; its members are in dex classes `a10`, `c00`, `i5`), `ComponentActivityKt`, `ComposeView`, `AndroidComposeView`, `Recomposer`, `GapComposer` present; all 15 `com.kyle.planner.ui.*Kt` file classes are either present or merged into present classes (R8 merges static-only file classes; calls are rewritten).
- **SQL strings**: of 58 SQL statements in the unminified build, 47 are in the release dex; the 11 missing belong to queries nothing calls in the app today: the remote-apply path (`Writer.applyRemote`/`retryQuarantined` -> `selectApplied`, `markApplied`, `selectQuarantined`, `selectByDeviceAfter`, `selectAll`, `count`, `peer_cursor`). They are only reached from tests; R8 correctly dropped them, and they will be kept as soon as sync code calls them. Every create/migration/entity statement the app runs is present.

### Build, signing, mapping
| Criterion | Where | Check |
|---|---|---|
| Debug (unminified) and release APKs both build, both signed with `planner.jks` (fingerprint in README), `versionName` 0.1.1, `versionCode` 2. | `androidApp/build.gradle.kts:34-35` (versionCode 2, versionName "0.1.1"), `:47-57` (both build types use `signingConfigs["planner"]`) | `apksigner verify --print-certs` on **both** APKs: SHA-256 `2029dbdedcc7ef12e9767e09be58a31b748679c5ccff19496253111752acae74`; `aapt2 dump badging`: `versionCode='2' versionName='0.1.1'`. Debug APK keeps full class names (dex strings, 464,796) |
| The R8 mapping file is committed under `release-mappings/0.1.1-mapping.txt`; README says how to decode a crash with it. | `release-mappings/0.1.1-mapping.txt` (39,970,011 bytes, ~2.9 MB gzipped); copy task `androidApp/build.gradle.kts:66-79` (`copyReleaseMapping`, runs after every `assembleRelease`); README "Release builds are minified (D36)" / "Decoding a release crash" (`README.md:55`), keep rules `-keepattributes SourceFile,LineNumberTable` (`proguard-rules.pro:6-7`) | Reproducible: a full `assembleRelease --rerun-tasks --no-build-cache` gave the identical mapping (sha256 `54cf97fe...a4ba`), identical `classes.dex` and `resources.arsc`. Retrace works: `cmdline-tools/latest/bin/retrace release-mappings/0.1.1-mapping.txt trace.txt` turned `a6.<init>(SourceFile:20)` into `AndroidDriverFactory.<init>(AndroidDriverFactory.kt:20)` |
| Desktop jar unaffected | `desktopApp/build.gradle.kts` has no ProGuard/R8 setting | `:desktopApp:packageUberJarForCurrentOS` builds; the jar holds the unobfuscated `JvmDriverFactory`, `MigrationGuard`, `PlannerDatabaseImpl` (R8 applies to `:androidApp` only) |

### Tester findings
| Criterion | Where | Unit test |
|---|---|---|
| **F-1** `Hlc.toString()` returns `encode()` as in 0.1.0 | `shared/src/commonMain/kotlin/com/kyle/planner/sync/Hlc.kt:21` | `shared/src/commonTest/kotlin/com/kyle/planner/sync/HlcTest.kt:27` (`toStringIsTheEncodedFormAsIn010`). The Tester's `@Ignore`d `TesterBehaviourTest.hlcToStringIsTheEncodedForm` (`shared/src/desktopTest/.../planning/TesterBehaviourTest.kt:929-935`) now passes if the `@Ignore` is removed; I did not edit it. **Tester: please re-enable it.** |
| **F-3** the Missed row's "Move to today" button has the `option_missed_<itemId>` test tag | `shared/.../ui/TodayScreen.kt:304` (`Modifier.testTag(RowTags.missedMove(line.item.id))`), helper `shared/.../ui/Tags.kt:65` (`UiTags.option("missed_$itemId")`, same expression as 0.1.0's `UiTags.INSTANCE.option("missed_" + id)` in jadx `TodayScreenKt.java:1959`) | `shared/src/commonTest/kotlin/com/kyle/planner/ui/Restored010StringsTest.kt:10` (checks the tag value; it cannot check that the button carries it, because the Compose UI-test library is not in the build) |
| **F-4** the Stats empty-state text matches the 0.1.0 string exactly | `shared/.../ui/model/Messages.kt:9` (`NO_STREAKS`, dash + **two** spaces) used at `shared/.../ui/StatsScreen.kt:220`. 0.1.0 string taken with `tools/dex_strings.py recovery/Planner-prototype-0.1.apk`: `'—  Repeating items show their streaks here.\n'` | `Restored010StringsTest.kt:16` |

### D24 backup
| Criterion | Where | Unit test |
|---|---|---|
| on Android and desktop, before a migration runs, the database file is copied to `<name>.bak-v<old>`; if the migration throws, the backup is restored and the app reports the failure. | One shared implementation: `shared/src/commonMain/kotlin/com/kyle/planner/data/MigrationGuard.kt:43-72` (`MigrationGuard.open`: backup, run, restore on failure, throw `MigrationFailedException` at `:21`). File access is the only platform code: `interface DatabaseFile` (`:6`) with `expect fun fileBackedDatabase` and one `actual` each in `shared/src/desktopMain/.../FileDatabase.desktop.kt` and `shared/src/androidMain/.../FileDatabase.android.kt` (copies the db and a leftover `-wal`/`-journal`; restore also removes a stale `-wal`/`-journal`). Desktop: `JvmDriverFactory.kt:27`. Android: `AndroidDriverFactory.kt:26`; it reads `user_version` of the existing file before opening (`:33`) and forces the migration to run inside `create()` (`:41-49`), because `AndroidSqliteDriver` otherwise migrates lazily on first query. Reporting: `App.kt:55-67` + `OpenFailed` (`:76`) shows "Planner could not open its data" with the message (tag `UiTags.OPEN_FAILED`, `Tags.kt:6`) instead of crashing | `shared/src/commonTest/.../data/MigrationGuardTest.kt` (5 tests, runs on desktop **and** Android host: backup before migration, restore + `MigrationFailedException`, failed restore reported, no backup for new/current/newer db, non-migration failure not wrapped) |
| Tests with an injected failure on both drivers prove the restore | JVM: `shared/src/desktopTest/.../data/JvmDriverFactoryBackupTest.kt:47` (real SQLite v1 file; injected migration alters the schema, updates a row, throws; the file is **byte-identical** afterwards and still migrates normally). Android (host test, SQLite part injected through the internal constructor, real file access): `shared/src/androidHostTest/.../data/AndroidDriverFactoryBackupTest.kt:35` (half-written file, stale `-wal` removed, `-journal` kept, bytes identical) | as left |
| a v2 database that needs no migration makes no backup and changes no row | `JvmDriverFactoryBackupTest.kt:84` (v2 db with a row: no migration callback runs, file bytes identical, only `planner.db` in the folder, no `.bak-v2`); `AndroidDriverFactoryBackupTest.kt:57`; plus the existing `TesterSchemaMigrationTest.v2DatabaseOpensWithoutChangingAnyRowOrMakingABackup` still passes | |
| The README sentence about backup/restore is then true. | `README.md:37` (desktop) and `README.md:73-76` ("Installing updates on the phone": copy to `planner.db.bak-v<old>` in the app's private `databases` folder, restore on failure, error screen, none for a new/current db) | |
| `bash scripts/gate.sh` green. | — | GATE GREEN after the last commit |

## Files changed
- `shared/src/commonMain/.../data/MigrationGuard.kt` (new), `shared/src/{desktopMain,androidMain}/.../data/FileDatabase.{desktop,android}.kt` (new), `JvmDriverFactory.kt`, `AndroidDriverFactory.kt` — D24.
- `shared/src/commonMain/.../ui/App.kt`, `ui/Tags.kt` — failure screen, `OPEN_FAILED`, `RowTags.missedMove`.
- `sync/Hlc.kt`, `ui/TodayScreen.kt`, `ui/StatsScreen.kt`, `ui/model/Messages.kt` — F-1, F-3, F-4.
- Tests: `MigrationGuardTest` (common), `JvmDriverFactoryBackupTest` (desktop), `AndroidDriverFactoryBackupTest` (new source set `shared/src/androidHostTest`), `HlcTest`, `Restored010StringsTest`.
- `androidApp/build.gradle.kts`, `androidApp/proguard-rules.pro` (new), `release-mappings/0.1.1-mapping.txt` (new), `tools/check_release_dex.py` (new), `README.md`.

## How to run
```
bash scripts/gate.sh
./gradlew :androidApp:assembleRelease :androidApp:assembleDebug   # also refreshes release-mappings/0.1.1-mapping.txt
python3 -I tools/check_release_dex.py androidApp/build/outputs/apk/release/androidApp-release.apk release-mappings/0.1.1-mapping.txt
apksigner verify --print-certs androidApp/build/outputs/apk/release/androidApp-release.apk
```
APKs: `androidApp/build/outputs/apk/release/androidApp-release.apk` (1,812,096 bytes), `.../debug/androidApp-debug.apk` (13,458,779 bytes).

## Addressed from previous test report
- F-1, F-3, F-4: fixed as above. F-2 (D24 gap): fixed by this task. F-5, F-6: notes, unchanged.

## What could still crash only on a real phone (honest list)
No device or emulator exists here, so nothing below was run. R8 is sound for code reached by plain calls; the risk is only code reached by name, by reflection, or through resources.
1. **Startup:** `InitializationProvider` runs the three initializers by class name at process start (emoji2, lifecycle, profileinstaller). They are kept unrenamed with constructors, but if any of them fails the app dies before `MainActivity`. First thing to see: it opens.
2. **Dispatchers.Main / coroutines** via `META-INF/services` (renamed files, implementations present) and `Dispatchers.Main` is used by Compose. If the Today screen draws and the timer ticks, this works.
3. **Compose reflection and native code:** Compose UI has a few reflective calls on Android framework classes (not renamed) and `libandroidx.graphics.path.so` looks up two classes and their natives by name (both kept). Failure would show as a crash when a screen with a path/gesture draws (drag handle, check animations).
4. **SQLDelight / SQLite on the real driver:** the `AndroidSqliteDriver` + `PlannerDatabaseImpl` + queries path is plain static calls, and the schema classes are kept by rule. But the migration forcing code (`openAndMigrate`, `storedVersion` with `SQLiteDatabase.openDatabase`) and the backup file copy in `getDatabasePath()` have only been tested with injected parts. 0.1.1 is a fresh install at schema v2, so on Kyle's phone **no backup/migration will run** (new file: version 0, nothing to back up); the first real run of that code is the first schema change. The `PRAGMA user_version` read through `AndroidSqliteDriver.executeQuery` on first open is the one new thing that runs on every start: if the app does not get past the splash, this is the suspect.
5. **Resources:** resource shrinking removed unused library strings. A feature that reads one of them through reflection or `getIdentifier` would show a blank label, not crash; the app does neither. Strings of the time picker, bottom sheet, dropdown menu a11y descriptions are gone because nothing reachable uses them.
6. **Serialization:** none of the app's JSON uses `@Serializable` classes (tree API only), so the usual R8 serialization failures cannot happen. Recurrence/pushed JSON round trips (`RecurrenceJson`, `PushedJson`) are tested on the JVM, not on the minified build.
7. **Crash reports are obfuscated:** use the retrace command in README with `release-mappings/0.1.1-mapping.txt`.

## What Kyle should look at in T-021 (minified build, same smoke script plus)
- App opens past the splash (startup initializers, `PRAGMA user_version` first open) and the Today list draws.
- Add a task and a habit, restart the app: data persists (database + SQLDelight under R8).
- Open Plan, Stats and Settings once; open a dropdown/"more" menu, the date picker and the time dialog; drag a row (reorder) and tick a checkbox (animations).
- Run a timer for ~10 s and stop it.
- Settings shows version 0.1.1.
- If anything crashes or a screen is blank: install the **debug** APK (same key, unminified) and compare; send the trace (logcat) so it can be retraced with the committed mapping.

## Known limits / follow-ups
- `release-mappings/0.1.1-mapping.txt` is ~40 MB (it lists every dependency class). GitHub warns at 50 MB per file; the next release's mapping will probably cross it. For later versions store the mapping gzipped (about 3 MB), or ask whether to keep the old ones in git history only. The 0.1.1 file is plain text as the board criterion names it.
- The mapping must be re-committed whenever `assembleRelease` is rebuilt from changed code at the same version; it is reproducible for identical sources (shown above).
- The Android backup copies only the database file and a leftover `-wal`/`-journal`. If the database is opened in WAL mode while the app runs, the backup is taken before opening, when no connection exists, so it is consistent.
- `MigrationFailedException` is the only failure shown on the new error screen; other startup errors still crash as before (as in 0.1.0).
- The F-3 test checks the tag value, not that the button carries it (no UI-test library; T-020 may add one, see T-020 criteria).

## OPEN QUESTIONS
- None blocking. For Kyle/Orchestrator: (1) is a 40 MB plain-text mapping per release acceptable in git, or should later versions be committed gzipped (the 0.1.1 name/format is as the board states)? (2) Tester: re-enable `TesterBehaviourTest.hlcToStringIsTheEncodedForm` (F-1 is fixed).
