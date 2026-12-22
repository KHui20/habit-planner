# T-028 — Test report (rounds 1 and 2)

**Latest verdict: PASS (round 2, at the end). The round 1 text below is kept as written.**

## Round 1

Verdict: **FAIL** · Gate: green · Criteria passed: 4/5 (D24 backup fails)

Tested branch `t-019-recover-source` at 0ecf087 (developer's last commit e088fd2) plus tester commit 16712e0.
No production code was edited. No emulator or device: nothing here ran on Android.

## Criteria
| # | Criterion (BOARD.md T-028) | How checked | Result |
|---|---|---|---|
| 1 | R8 (D36): minified, keep rules, `missing_rules`, static proof, sizes | Own clean `assembleRelease` (`--rerun-tasks --no-build-cache`), `dexdump`, `apkanalyzer`, `aapt2` | pass (F-10, F-12 are notes on the tooling and handoff) |
| 2 | Debug + release build, `planner.jks`, 0.1.1 / 2, mapping committed, README decode | `apksigner`, `aapt2 badging`, `cmp`, `retrace` | pass |
| 3 | F-1, F-3, F-4 restored, each with a unit test | Re-enabled F-1 test; code read; dex bytes of 0.1.0 and new APKs | pass (F-3 test checks the tag value only) |
| 4 | D24 backup, restore on failure, v2 untouched, README sentence true | Attack tests on real SQLite, AOSP android-36 sources | **fail** (F-7, F-8, F-9) |
| 5 | `bash scripts/gate.sh` green | gate + 4 x `./gradlew check --rerun-tasks` | pass |

## Failures

### F-7 (critical, Android): the new version pre-read crashes every launch after an interrupted write
`AndroidDriverFactory.storedVersion` opens the database with `SQLiteDatabase.OPEN_READONLY` on **every start**.
If the process was killed during a commit (normal editing, or mid-migration), SQLite leaves a hot rollback journal.
A read-only connection cannot roll it back: `PRAGMA user_version` fails with `SQLITE_READONLY_ROLLBACK`.
The exception is not a `MigrationFailedException`, so `App` does not catch it and the app crashes. Nothing ever
opens the file read-write, so it crashes on every later launch too, until a fixed build is installed (or app data
is cleared, which loses everything). 0.1.0 opened read-write and recovered by itself: this is a regression.

- Android uses rollback journals here: AOSP default `db_default_journal_mode` = `TRUNCATE` (read from the
  `android.jar` resources), and `AndroidSqliteDriver` does not enable WAL.
- Repro (SQLite engine, real library): `TesterMigrationSafetyTest.readOnlyVersionReadThrowsOnAHotJournal` (passes,
  i.e. the read throws); control `readWriteOpenRollsBackAHotJournal`. Also Python `sqlite3` with `mode=ro`, both
  TRUNCATE and DELETE journals: `SQLITE_READONLY_ROLLBACK`; read-write open returns version 2 and all 50 rows.
- Not run on Android. The mapping `OPEN_READONLY` -> `SQLITE_OPEN_READONLY` is AOSP native code that is not in the
  SDK sources. A Robolectric run in a scratch copy was tried and could not download its runtime (network policy).
- Fix direction: read the version on a read-write connection without `CREATE_IF_NECESSARY`, with an error handler
  that does not delete the file.

### F-8 (high, desktop): process death mid-migration destroys the good backup and bricks the app
Repro: `processDeathMidMigrationKeepsTheGoodBackupAndTheAppOpensAgain` (remove `@Ignore`). A child JVM runs the
real 1->2 migration and halts after the `ALTER TABLE`, before `PRAGMA user_version`.
- Expected: `planner.db.bak-v1` still holds the original; the next launch opens.
- Actual: the next launch copies the already altered file over `bak-v1`, the migration fails with
  `duplicate column name: pushed`, and the message says "The data was restored from planner.db.bak-v1 and is
  unchanged". Every later launch does the same. The original backup is gone.
- Cause: `JvmDriverFactory` runs the migration and the version update outside a transaction, and
  `MigrationGuard.open` always overwrites an existing backup. A future multi-statement migration would leave rows
  half changed with no good copy.
- Fix direction: one transaction around migrate + `user_version`; never destroy an existing backup.

### F-9 (high, both platforms): the only good copy can be lost when the restore does not complete
1. `aFailedRestoreDoesNotCostTheOnlyGoodBackupOnTheNextLaunch`: restore throws (e.g. disk full). The message says
   "the untouched copy is in planner.db.bak-v1". On the next launch (on Android a screen rotation is enough, since
   `Env` caches only success) the damaged file is copied over that backup.
2. `aMissingDatabaseBesideABackupIsNotSilentlyReplacedByAnEmptyOne`: restore is `Files.copy(REPLACE_EXISTING)`,
   which deletes the target before writing it. A kill or failure in between leaves no `planner.db`; the next launch
   creates an **empty** database without a word (actual: opened with 0 rows, expected: restore or refuse).
- On Android the migration is already transactional, so this restore rewrites an intact file non-atomically.
- `backup()` also replaces an older backup in place: a failed copy (disk full) loses the previous one.
- Fix direction: copy to a temporary file and rename, for backup and restore; keep older backups; treat
  "no database but a backup exists" as a restore case.

The README sentence ("copies ... and, if the upgrade fails, puts that copy back") is not true in these cases.

## D24 attacks that held
| Attack | Result | Test |
|---|---|---|
| Migration updates/deletes rows, alters schema, then throws | file byte-identical, all 50 rows | `partialRowChangesAreUndoneByTheRestore` |
| Committed rows only in the WAL, failed migration | rows preserved (desktop factory; guard + file access without checkpoint) | `rowsLivingOnlyInTheWalSurviveAFailedMigration`, `walOnlyRowsSurvive...WithoutAnyCheckpoint` |
| Same, successful migration | rows in database and in `bak-v1` | `rowsLivingOnlyInTheWalSurviveASuccessfulMigration` |
| Backup cannot be written | migration never runs, file unchanged | `migrationDoesNotRunWhenTheBackupCannotBeWritten` |
| Newer (v3) database, desktop | no backup, not modified | `newerDatabaseIsNeitherBackedUpNorModified` |
| Cut database file beside a good backup, desktop | backup not overwritten (app does not open) | `aCutDatabaseFileDoesNotReplaceTheGoodBackup` |
| v2 opens with no backup and no row changed; fresh install | pass on desktop | `TesterSchemaMigrationTest` (6 tests) |

`AndroidSqliteDriver` (checked in bytecode and AOSP sources, not run):
- The migration is forced inside `create()`: `executeQuery` -> `getDatabase()` -> `getWritableDatabase()`.
- `SQLiteOpenHelper` wraps `onUpgrade` and `setVersion` in one transaction. androidx retries a failed open once.
- A downgrade throws (`onDowngrade` is not overridden); data untouched; the app crashes without the error screen.
- The pre-read does not recreate the database. On a *corrupt* file the default error handler deletes it, before
  any backup (the driver's own `onCorruption` did the same in 0.1.0; see F-13).

## R8 (independent check)
- Release 1,812,096 bytes, debug (unminified) 13,399,882 bytes on this build. No `missing_rules.txt`.
- Mapping from my clean rebuild is identical to the committed one (sha256 `54cf97fe…a4ba`).
- All 7 manifest classes are in `classes.dex` under their own names with a public no-arg constructor.
- `PlannerDatabaseImpl$Schema`: all 11 `CREATE TABLE`, 8 indexes, `getVersion` = 2, `migrate` keeps the
  `old <= 1 < new` condition and the `ALTER TABLE`. Guard strings (`.bak-v`, `-wal`, `-journal`) present.
- The app has no `@Serializable` class, `Class.forName`, `getIdentifier` or `kotlin.reflect` use. Enum names used for
  storage (`TASK`, `HABIT`, `OPEN`, `DONE`, `SKIPPED`, `MOVED`, ...) are in the dex. ServiceLoader and JNI names ok.
- The 8 manifest-referenced resources dump the same in debug and release.
- SQL missing from release: **12** app statements, all unreachable from main code: `selectApplied`, `markApplied`,
  `selectQuarantined` (only via `applyRemote` / `retryQuarantined` / `observeQuarantined`, no callers),
  change log `selectAll`, `selectByDeviceAfter` (repo methods with no callers), `selectForEntity`, `count`,
  field clock `selectAll`, `peer_cursor` select and upsert (no callers), time entry `selectLiveById` (`get`, no
  caller) and `selectRunning` (`observeRunning`, tests only).

## Signing, version, F-1/F-3/F-4
- Both APKs: certificate SHA-256 `2029dbde…52acae74`, `versionName` 0.1.1, `versionCode` 2; only debug is debuggable
  and unminified. `retrace` with the committed mapping gives real class, file and line.
- F-1: `TesterBehaviourTest.hlcToStringIsTheEncodedForm` re-enabled, passes.
- F-3: `MissedRow`'s "Move to today" `TextButton` has `testTag(RowTags.missedMove(line.item.id))` =
  `option_missed_<id>` (code read; no UI test until T-020).
- F-4: the two-space string is in the 0.1.0, debug and release dex; the one-space form is in none.

## Findings (non-blocking)
- **F-10 (low).** `tools/check_release_dex.py` cannot fail on a removed manifest class: a class absent from dex and
  mapping is printed as "skip (not a class)". With `MainActivity` and `InitializationProvider` removed from its class
  set it exits 0. Other sections do fail (required names replaced by wrong ones: 3 missing, exit 1). It also
  crashes with `UnicodeDecodeError` on the debug APK.
- **F-11 (low).** A backup copy failure is not a `MigrationFailedException`: no migration (good), but a crash
  instead of the error screen.
- **F-12 (note).** The handoff says 11 missing statements, all of the remote-apply path; it is 12 and several are
  other unused queries. The conclusion (unused) holds.
- **F-13 (note).** A non-deleting error handler for the pre-read and the driver would keep a corrupt file for
  recovery.

## Edge cases run
- [x] Midnight and DST boundary, week start, empty day, duplicate then edit, timer across midnight, tombstones:
  the T-019 `TesterBehaviourTest` rules still pass (41 tests, none skipped now)
- [x] Partial migration, WAL, hot journal, process death, failed backup, failed restore, newer version
- [ ] Sync properties: not in T-028 (T-020). Existing property tests passed in all reruns, nothing flaky

## Runs
`bash scripts/gate.sh` green on the developer's state and with the tester files. `./gradlew check --rerun-tasks`
green 4 times. Desktop 209 tests (3 skipped: the F-8 and F-9 repros), Android host 109, 0 failures.
The gate is green only because the three defect repros are `@Ignore`d; the developer removes the annotations with
the fix. Run without them: 3 failures, as described above. F-7 needs its own test from the developer.

## OPEN QUESTIONS (spec ambiguity)
- D24 says restore when the migration *throws*. This report also counts process death and a failed restore as D24
  ("never touch Kyle's data"). Confirm, and say whether the next launch should restore by itself.
- Should a failed backup (no space) show the error screen too?

## Round 2

Verdict: **PASS** · Gate: green · Criteria passed: 5/5

Tested at dacc9d4 (developer commits 64ceb1c, deac4da, edaf3a5, ddafb6a) plus the tester changes. No production code
was edited. Nothing ran on Android.

### Criteria
| # | Criterion | Round 2 check | Result |
|---|---|---|---|
| 1 | R8 (D36) | clean `assembleRelease` + `assembleDebug`; release 1,812,096 bytes; 7/7 manifest classes; `JavaFileDatabase` (from `src/jvmShared`), its marker / `.prev` / `.tmp` strings and the read-write pre-read (`openDatabase`, flags 0) are in the release dex | pass |
| 2 | Builds, signing, mapping | both APKs `2029dbde…acae74`, 0.1.1 / 2; committed mapping = my rebuild (sha256 `bd0d9c65…`) | pass |
| 3 | F-1, F-3, F-4 | unchanged; tests pass | pass |
| 4 | D24 | below | pass |
| 5 | Gate | `scripts/gate.sh` green; `./gradlew check --rerun-tasks --no-build-cache` green 5 of 5; desktop 233, Android host 115, 0 failures, 0 skipped | pass |

### Round 1 findings
| Finding | State | Evidence |
|---|---|---|
| F-7 read-only pre-read | fixed (by code and SQLite behaviour; not run on Android) | `OPEN_READWRITE`, no create, non-deleting handler; no file / empty file returns 0 without opening; `getDatabasePath` creates the folder (AOSP `ContextImpl.getDatabasesDir`) |
| F-8 death mid-migration | fixed | repro un-ignored, passes |
| F-9 failed / cut restore, missing database | fixed | both repros un-ignored, pass |
| F-10 dex check could not fail | fixed for the current manifest | each of 5 manifest classes removed from the dex set in turn: exit 1 (see F-14) |
| F-11 failed backup crashed | fixed | `NOT_STARTED`, error screen path |

### New attacks (`TesterRecoveryAttackTest`, 11 tests, all pass)
| Attack | Result |
|---|---|
| JVM killed after backup / after marker / mid-migration with a hot journal / mid-migration in WAL / after commit before marker removal | next launch: version 2, all 50 rows, no marker, backup is the v1 data; rows added afterwards survive two more launches |
| After commit, marker left: `recover()` does roll the migrated database back | harmless: it then migrates again, and no user data can be written before the marker is gone (the driver is returned only after `clearMarker`) |
| States inside `restore()`: stale files deleted and main damaged; main missing; stale foreign `-wal` and junk `-journal` | restored from the backup; stale files not applied. Deleting a hot journal is safe here because the main file is replaced whole |
| Backup fails after an older copy was moved to `.prev` | `.prev` equals the original; no migration; no marker |
| Fresh install into a folder that does not exist, then reopen | opens, no error |
| Marker without its backup | error screen on every launch, database untouched |

`.prev` keeps only the main file, not `-wal` / `-journal`. With the read-write pre-read and no WAL on Android these hold
no data at backup time, so this is not counted.

### Product choices the developer raised (none is a criterion failure)
- **Missing database beside a backup shows an error.** Fresh install and uninstall/reinstall cannot reach it (no
  backups exist; an Auto Backup restore brings the folder back together). It can be reached when the user deletes
  `planner.db` on desktop, or when Android deletes a corrupt file after an earlier migration. The app then stays on
  the error screen until app data is cleared, which also removes the backups. Worth a restore action later.
- **Android downgrade crash** and **corrupt-file deletion**: as in 0.1.0, outside D24's migration path. The README says so.

### New findings (low, non-blocking)
- **F-14.** `check_release_dex.py` only sees a component whose `android:name` is the first attribute. `apkanalyzer`
  orders attributes by resource id, so an `<activity>` with `android:theme`, `label` or `icon` is skipped without a
  message, and `<application android:name>` is never matched. Today all 7 are covered.
- **F-15 (theoretical, not reproduced).** The marker removal and the renames do not flush the folder. After a power
  loss just after an upgrade, some file systems could bring the marker back, and `recover()` would put the old copy
  over entries made since. Flushing the folder after `clearMarker` would close it.
- Not tested: a second desktop instance started during a migration (no single-instance guard; window of milliseconds).

### Still unverified without a device
The Android pre-read, the forced first query and the framework transaction. No migration runs on Kyle's phone with
0.1.1 (fresh install at schema v2), but the pre-read runs at every start: T-021 should include force-stop and reopen.

### OPEN QUESTIONS
- None blocking. Should the missing-database error screen get a "restore from backup" action (later task)?
