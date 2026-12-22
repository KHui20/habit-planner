# T-028 — Test report (round 1)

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
