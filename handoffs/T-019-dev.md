# T-019 — Dev handoff (round 1, work package 1 of 3)

Branch: `t-019-recover-source` · Gate: green

Scope of this package: Gradle scaffold, permanent signing key, database (`.sq` + migration), and the
`domain`, `domain/time`, `sync`, `data`, `data/repo` layers plus `AppInfo`, with unit tests and the
class map. `planning` and `ui/model` follow in WP2; `ui`, `android` and the desktop app follow in WP3.
The Android and desktop entry points in this package are **placeholders** (they only show
"Planner 0.1.1").

## Acceptance criteria → implementation
| Criterion | Where (file:line) | Unit test / check |
|---|---|---|
| Follows `recovery/README.md`; Gradle 9.7.0 wrapper with gradle.org checksum | `gradle/wrapper/gradle-wrapper.properties:3-4` (`distributionSha256Sum=84fbba45…873ae`, the value gradle.org publishes for `gradle-9.7.0-bin.zip`; the wrapper downloads and verifies it) | `./gradlew --version` → Gradle 9.7.0 |
| Toolchain per D8 | `gradle/libs.versions.toml:2-19` (Kotlin 2.4.21, AGP 9.3.1, Compose MP 1.12.2, Material3 1.12.0-alpha03, SQLDelight 2.4.1, coroutines 1.11.0, datetime 0.8.0, serialization 1.11.0, kotest-property 6.2.6, ktlint-gradle 14.2.0, detekt 1.23.8, SDK 37/36/26); JDK 21 with bytecode 17 in `shared/build.gradle.kts`, `androidApp/build.gradle.kts`, `desktopApp/build.gradle.kts` | gate |
| Modules `shared`, `androidApp`, `desktopApp` | `settings.gradle.kts:19`; `shared` uses `com.android.kotlin.multiplatform.library` + `jvm("desktop")` (`shared/build.gradle.kts`) | gate |
| Package and applicationId `com.kyle.planner` | `androidApp/build.gradle.kts:23`; Kotlin packages `com.kyle.planner.*`; `shared` namespace `com.kyle.planner` (`shared/build.gradle.kts:13`, matches the APK's `com.kyle.planner.R`); app namespace `com.kyle.planner.android` (matches the APK's `com.kyle.planner.android.R`) | `aapt2 dump badging` → `package: name='com.kyle.planner'` |
| Every APK class re-created or listed as compiler-generated | `recovery/class-map.md` — all 284 files: 69 ported, 116 compiler-generated, 66 pending WP2, 33 pending WP3 | API check: every public member of each ported decompiled class exists in the Kotlin (script run during WP1); internal members match the APK's `$habit_planner_shared` set exactly |
| SQLDelight generates exactly `schema-v2-from-apk.sql`; version 2 with 1→2 migration | `shared/src/commonMain/sqldelight/com/kyle/planner/db/*.sq`, `1.sqm` | `db/SchemaFromApkTest` (version 2; normalised create+migrate statements == spec, 20 statements; migration is only the `pushed` column), `db/QueriesFromApkTest` (all 36 spec statements generated; every generated statement is in the spec, plus 2 field-write UPDATEs built at runtime and the nullable `selectForOccurrence` variant), `db/MigrationTest` (v1 rows survive, `pushed = '[]'`, columns equal a fresh v2) |
| New keystore, RSA 2048, ≥ 25 years, wired into debug and release; SHA-256 in README | `keystore/planner.jks` (PKCS12, alias `planner`, RSA 2048, valid 2026-12-20 → 2054-05-07), `keystore/signing.properties`; `androidApp/build.gradle.kts:37-52`; `README.md` "Signing key" | `apksigner verify --print-certs` on debug **and** release APKs → SHA-256 `2029dbde…52acae74`, same as README |
| versionName 0.1.1, versionCode > 0.1.0's | `androidApp/build.gradle.kts:33-34` (versionCode 2; 0.1.0 was 1 per `aapt2` on the old APK); `AppInfo.VERSION = "0.1.1"` | `aapt2` → `versionCode='2' versionName='0.1.1'` |
| Gate green; APK and desktop jar build | — | `bash scripts/gate.sh` → GATE GREEN (ktlint, detekt, Android lint, 42 desktop tests, 27 Android host tests, 0 failures); `:androidApp:assembleDebug`, `:androidApp:assembleRelease`, `:desktopApp:packageUberJarForCurrentOS` all succeed |
| Disagreements listed, not resolved | "Spec disagreements" below | — |
| Committed and pushed | 4 commits on `t-019-recover-source` (not pushed — Orchestrator pushes) | — |

Tests for the requested behaviours:
- Schema equality: `shared/src/desktopTest/kotlin/com/kyle/planner/db/SchemaFromApkTest.kt`
- Migration 1→2: `shared/src/desktopTest/kotlin/com/kyle/planner/db/MigrationTest.kt`
- Writer/DbApplier round trip: `shared/src/desktopTest/kotlin/com/kyle/planner/data/WriterTest.kt` (8 tests: change rows per field, replay to a second device gives identical tables incl. `change_log` and then all DUPLICATE, shuffled replay converges, +2 days ahead quarantined then applied by `retryQuarantined`, invalid remote values REJECTED and invalid local writes refused, delete cascades to live subtasks and stops their timer, remote delete stops this device's timer at the delete clock, one timer at a time)
- HLC ordering: `shared/src/commonTest/kotlin/com/kyle/planner/sync/HlcTest.kt` (property tests: encode/decode round trip, text order == clock order), `HlcClockTest.kt`, `MergeTest.kt`
- LogicalDay with 02:00 day start: `shared/src/commonTest/kotlin/com/kyle/planner/domain/time/LogicalDayTest.kt` (02:00 in Berlin, midnight, day range, DST-gap shift 02:30→03:30 in New York, 23-hour day, `DayClock` zone fallback)
- Also: `UuidV7GeneratorTest`, `OccurrenceIdTest`, `data/JsonCodecTest` (Recurrence/Pushed JSON).

## Files changed
- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat` — scaffold; ktlint + detekt applied to every module and wired into `check`.
- `config/detekt/detekt.yml`, `.editorconfig` — lint config (max line 140 for both tools; Composable naming exemptions for WP3).
- `.gitignore` — adds `.kotlin/`.
- `keystore/planner.jks`, `keystore/signing.properties` — permanent key (D30), committed on purpose.
- `README.md` — Signing key section (fingerprints) and Build section (JDK 21 + Android SDK, `local.properties`, task names).
- `shared/build.gradle.kts` — KMP library, SQLDelight `PlannerDatabase` in `com.kyle.planner.db`, tests get `planner.specDir` = `docs/spec`.
- `shared/src/commonMain/sqldelight/com/kyle/planner/db/` — 10 `.sq` files + `1.sqm`.
- `shared/src/commonMain/kotlin/com/kyle/planner/` — `AppInfo.kt`, `domain/` (13 files), `domain/time/` (8), `sync/` (7), `data/` (32), `data/repo/` (7).
- `shared/src/androidMain/kotlin/com/kyle/planner/data/AndroidDriverFactory.kt` — Android SQLite driver (`planner.db`).
- `shared/src/commonTest/...`, `shared/src/desktopTest/...` — tests listed above (no `Tester*` files).
- `androidApp/` — manifest, launcher icons/theme/strings copied from the APK resources, signing, **placeholder** `MainActivity.kt`.
- `desktopApp/` — Compose desktop app (MSI + uber jar), **placeholder** `Main.kt`.
- `recovery/class-map.md` — class inventory.

## How to run
```
bash scripts/gate.sh
./gradlew :androidApp:assembleDebug            # androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :desktopApp:packageUberJarForCurrentOS  # desktopApp/build/compose/jars/Planner-<os>-0.1.1.jar
./gradlew :desktopApp:run
```
Needs JDK 21 and an Android SDK (`local.properties` with `sdk.dir`, git-ignored).

## Addressed from previous test report
- n/a (first round).

## Known limits / follow-ups
- **Placeholders (WP3):** `androidApp/src/main/kotlin/com/kyle/planner/android/MainActivity.kt` and `desktopApp/src/desktopMain/kotlin/com/kyle/planner/desktop/Main.kt` only show the app name and version. `android/Env` (needs `ui.model.AppEnv`) is not ported yet. A desktop `DriverFactory` (JDBC file database) comes with the desktop app in WP3.
- **Pending:** `planning` (64 files) and `ui/model` (14) in WP2; `ui` (87) and `android` (2 hand-written) in WP3 — see `recovery/class-map.md`. Classes in those packages with `$` in the name are pre-marked compiler-generated; the package that ports them confirms.
- Rules that live in `planning`/`ui` (manual log 1–1440 min, MOVED-line write refusal, timer stop on move, tick = status + `completed_at`, D18 top-level display of orphaned subtasks) are not checked in this package.
- Deviations from the APK, on purpose: `AppInfo.VERSION` is "0.1.1" (APK: "0.1.0"). A database migrated from v1 has `pushed` as the last column of `occurrence` (SQLite `ALTER TABLE` appends); a fresh v2 database has it in the spec position. Same column set, harmless; the APK behaves the same.
- ktlint engine pinned to 1.5.0 in `gradle/libs.versions.toml` (D8 names only the ktlint-gradle plugin version).
- detekt deviations from defaults: `MaxLineLength` 140 (same as ktlint), `ReturnCount` max 3, `MagicNumber`/`TooManyFunctions` off in tests.
- Libraries used that are not named in D8/D10, all artifacts of D8 libraries:
  - bundled in the 0.1.0 APK: SQLDelight `android-driver` and `coroutines-extensions` 2.4.1, `kotlinx-coroutines-android` 1.11.0, `androidx.activity:activity-compose` 1.13.0;
  - not in the APK (desktop only): SQLDelight `sqlite-driver` 2.4.1 (pulls `org.xerial:sqlite-jdbc` 3.53.4.0) — used by desktop tests now and by the desktop app in WP3; Compose desktop runtime for the current OS plus `desktop-jvm-windows-x64` (so the jar built in the cloud also runs on Windows). See OPEN QUESTIONS.
- `kotlinx-coroutines-swing` is **not** included (unused in WP1); WP3 will likely need it for `Dispatchers.Main` on desktop. See OPEN QUESTIONS.
- APK installation on an emulator/device was not tested (no emulator in the cloud environment); `aapt2`/`apksigner` checks only.

## Spec disagreements
Every place where the ported (decompiled) code and `docs/spec/behaviour-rules.md` differ or could be read
two ways. None were resolved; the code does what the APK did.

1. **§9 "Local and remote writes use the same validators."** In the APK, local and remote changes share
   only the *field-level* check (`Entities.problem`: entity id accepted, value fits the column type/format;
   `data/Entities.kt`, used in `Writer.kt` for both paths). The *entity-level* validators run on local
   writes only (`EntityWrites` with `Item::validationError`, `TimeEntry::validationError`,
   `Schedule::validationError`, `SettingsWrites`, and `ItemWrites.requireNoCycle`). A remote change with
   e.g. `priority = 7`, `endedAt` before `startedAt`, a schedule `endDate` before `startDate`, an unknown
   time zone, or a parent that forms a cycle is **applied**, not REJECTED; reads then normalise it
   (priority clamped to 0..3 in `RowMappers.kt`, unknown zone → device zone in `Settings.zone`, cycles
   broken in `ItemTree.breakParentCycles`, durations clamped at 0). Whether that matches the rule's
   intent ("same validators" + "reads normalise merged state") is for Kyle/T-012 to say.
2. **§9 deferred items are present exactly as in 0.1.0** (not disagreements, listed for T-020/T-012):
   R3-1 — `liveDescendantIds` (`data/Writes.kt`) walks stored parent links, including through deleted
   intermediate items, so cascade delete and `ItemRepo.descendantCount` follow the stored tree, not the
   displayed tree. R3-2 — `Writer.afterRemoteWin` stops this device's timer at the tombstone's HLC wall
   time, not capped at local now. D18 — nothing in the data layer re-parents a subtask whose parent was
   deleted concurrently; it keeps `parentId` pointing at the deleted parent (display is WP2/WP3).
3. **§9 clock warning wording.** "A device whose clock ran far ahead shows a clock warning": the code
   (`Writer.clockWarning`) shows it while the stored last HLC is more than 24 h ahead of the physical
   clock, checked every 60 s. So it appears *after* the clock was set back (or after accepting a change
   within the 24 h window that keeps the HLC ahead), not while the clock is simply fast. Probably the
   intended meaning; flagged because the rule's wording reads differently.

## OPEN QUESTIONS
- Spec disagreement 1: should remote changes that break entity-level rules (priority range, end before
  start, unknown zone, parent cycle) be REJECTED like local writes, or is "apply, then normalise on read"
  (what 0.1.0 does) the intended behaviour? Recovery keeps 0.1.0 behaviour until decided.
- Approve the desktop-only artifacts not in D8/D10 and not in the APK: SQLDelight `sqlite-driver` 2.4.1
  (with `org.xerial:sqlite-jdbc`), the Compose desktop Windows x64 runtime, and (for WP3)
  `kotlinx-coroutines-swing` 1.11.0.
