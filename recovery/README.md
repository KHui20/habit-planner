# Recovering the source from the 0.1.0 APK (T-019)

The APK Kyle tested at CP1 is a **debug build that was not minified or obfuscated**: every class
under `com.kyle.planner` keeps its real name, and the SQLDelight-generated code carries the exact
schema and query text. That makes it a reliable reference for rebuilding the Kotlin source.

## Inputs
- `recovery/Planner-prototype-0.1.apk` — included in the pack (git-ignored).
- `docs/spec/schema-v2-from-apk.sql` — the 11 tables, 8 indexes and the v1→v2 migration, verbatim.
- `docs/spec/queries-from-apk.sql` — 36 SQL statements from the generated query classes.
- `docs/spec/behaviour-rules.md` — what the code must do (verified at CP1).
- `docs/spec/cp1-checkpoint-script.md` — every screen label and flow Kyle tested.
- `docs/history/agent-reports/` — the original Developer/Tester reports (APIs, rulings, test designs).
- `tools/dex_strings.py` — dumps every string constant in the APK (UI labels, keys, SQL).

## Steps
1. **Decompile.** Install jadx (free, Apache-2.0; GitHub release zip, needs Java) and run
   `jadx -d recovery/decompiled recovery/Planner-prototype-0.1.apk`. Output is git-ignored.
2. **Inventory.** List every class under `recovery/decompiled/sources/com/kyle/planner/`. Write
   `recovery/class-map.md`: class → target Kotlin file → status (ported / compiler-generated / UI rewrite).
   Expected packages: `domain`, `domain/time`, `db`, `data`, `data/repo`, `sync`, `planning`,
   `ui`, `ui/model`, `android`.
3. **Scaffold** the Gradle project with the exact D8 versions (`coordination/DECISIONS.md`):
   modules `shared` (KMP: `com.android.kotlin.multiplatform.library` + JVM `desktop`), `androidApp`,
   `desktopApp`; `gradle/libs.versions.toml`; ktlint + detekt wired into `check`. Use the standard
   Gradle distribution URL with `distributionSha256Sum` from gradle.org.
4. **Database first.** Write the `.sq` files so the generated schema equals `schema-v2-from-apk.sql`
   (whitespace-normalised diff must be empty) and the queries match `queries-from-apk.sql`.
   Schema version 2, with `1.sqm` holding the `pushed` column migration.
5. **Port by layer:** `domain` → `domain/time` → `db` → `data` → `sync` → `planning` → `ui/model`.
   These decompile cleanly; translate to idiomatic Kotlin (data classes, sealed types, `when`),
   keeping names, signatures and logic. Kotlin lambdas (`$i$a$-…` names) and `$WhenMappings` are
   compiler-generated; don't port them as classes.
6. **UI:** Compose functions decompile poorly. Rebuild `ui/` screens (Today, Plan, Item detail,
   Stats, Settings) from the decompiled structure plus the exact labels from `tools/dex_strings.py`
   and the CP1 script, so every Script A / Part B step still reads the same.
7. **Signing key (permanent, D30).** Create it once and commit it (private repo only):
   ```
   keytool -genkeypair -v -keystore keystore/planner.jks -alias planner -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Planner"
   ```
   Put the store/key passwords in `keystore/signing.properties` (committed) and use that config for
   debug **and** release builds. Record the SHA-256 fingerprint (`keytool -list -v`) in README.
   Never regenerate this key: a different key forces an uninstall and deletes Kyle's data.
8. **Verify.** `bash scripts/gate.sh` green; the APK installs on an Android 8+ emulator or device;
   `versionName` 0.1.1. List every point where decompiled behaviour and `behaviour-rules.md`
   disagree in `handoffs/T-019-dev.md`; the Orchestrator asks Kyle.
9. **Commit and push** to `origin`, then delete `recovery/decompiled/` locally if space matters.

## Not recoverable from the APK
- The test suites (T-020 rebuilds them from the specs and agent reports).
- `docs/test-plan.md` and its PD-1..PD-16 stats rule text (reconstruct from the stats code).
- The old signing key — hence the one-time fresh install (T-021).
