# Class map: 0.1.0 APK → recovered Kotlin source (T-019)

Every file jadx produced under `recovery/decompiled/sources/com/kyle/planner/` (284 files), the Kotlin
file it was recreated in, and its status. jadx nests Kotlin nested/sealed subclasses (for example
`Recurrence.Daily`) inside the outer `.java` file, so they are covered by the outer row.

Statuses:
- **ported** — recreated as idiomatic Kotlin with the same names, signatures and logic.
- **compiler-generated** — not written by hand: Kotlin lambdas, suspend-lambda state machines, function
  references, inlined `Flow.map` operators (`$$inlined$map$1`), `$WhenMappings`, Compose singletons,
  Android `R` classes, and SQLDelight output (`db/`, regenerated from the `.sq` files listed).
- **pending WP2** — `planning`, `ui/model` (T-019 work package 2).
- **pending WP3** — `ui` (UI rewrite) and `android` (T-019 work package 3). WP1 ships placeholder
  entry points: `androidApp/.../MainActivity.kt` and `desktopApp/.../Main.kt`.

Classes in pending packages whose names contain `$` are marked compiler-generated from their names;
the package that ports the outer class confirms this.

How to regenerate the file list: `find recovery/decompiled/sources/com/kyle/planner -name '*.java' | sort`.

| Decompiled file (`recovery/decompiled/sources/com/kyle/planner/`) | Target | Status | Notes |
|---|---|---|---|
| `AppInfo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/AppInfo.kt` | ported | `VERSION` raised 0.1.0 → 0.1.1 |
| `R.java` | — (AGP-generated R of the `shared` library, namespace `com.kyle.planner`) | compiler-generated |  |
| `android/Env.java` | androidApp/src/main/kotlin/com/kyle/planner/android/MainActivity.kt (`Env` object) | pending WP3 | needs `ui.model.AppEnv` (WP2) |
| `android/MainActivity$onCreate$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `MainActivity` (confirm when `MainActivity` is rebuilt in WP3) |
| `android/MainActivity.java` | `androidApp/src/main/kotlin/com/kyle/planner/android/MainActivity.kt` | pending WP3 | placeholder entry point in WP1 |
| `android/R.java` | — (AGP-generated R of `androidApp`, namespace `com.kyle.planner.android`) | compiler-generated | resources recreated in `androidApp/src/main/res` |
| `data/AndroidDriverFactory.java` | `shared/src/androidMain/kotlin/com/kyle/planner/data/AndroidDriverFactory.kt` | ported |  |
| `data/ApplyOutcome.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/ApplyOutcome.kt` | ported |  |
| `data/Column.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/Column.kt` | ported |  |
| `data/ColumnType.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/ColumnType.kt` | ported |  |
| `data/DaySpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/DaySpec.kt` | ported |  |
| `data/DayWrites.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/DayWrites.kt` | ported |  |
| `data/DbApplier.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/DbApplier.kt` | ported |  |
| `data/DbApplierKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/DbApplier.kt` | ported | file facade: top-level `Field_clock.toChange`, `bindAny` |
| `data/DriverFactory.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/DriverFactory.kt` | ported |  |
| `data/Entities.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/Entities.kt` | ported |  |
| `data/EntitySpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/EntitySpec.kt` | ported |  |
| `data/EntityWrites.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/EntityWrites.kt` | ported |  |
| `data/FieldMappersKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/FieldMappers.kt` | ported | file facade |
| `data/ItemSpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/ItemSpec.kt` | ported |  |
| `data/ItemWrites.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/ItemWrites.kt` | ported |  |
| `data/LogState.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/LogState.kt` | ported |  |
| `data/OccurrenceSpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/OccurrenceSpec.kt` | ported |  |
| `data/OccurrenceWrites.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/OccurrenceWrites.kt` | ported |  |
| `data/PersistedDeviceId.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/PersistedDeviceId.kt` | ported |  |
| `data/Planner.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/Planner.kt` | ported |  |
| `data/ProjectSpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/ProjectSpec.kt` | ported |  |
| `data/PushedJson.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/PushedJson.kt` | ported |  |
| `data/RecurrenceJson.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/RecurrenceJson.kt` | ported |  |
| `data/RowMappersKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/RowMappers.kt` | ported | file facade |
| `data/ScheduleSpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/ScheduleSpec.kt` | ported |  |
| `data/SettingsSpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/SettingsSpec.kt` | ported |  |
| `data/SettingsWrites.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/SettingsWrites.kt` | ported |  |
| `data/TimeEntrySpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/TimeEntrySpec.kt` | ported |  |
| `data/TimeEntryWrites$stopRunning$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/TimeEntryWrites.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/TimeEntryWrites.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/TimeEntryWrites.kt` | ported |  |
| `data/Tx$projects$2.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/Tx.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/Tx$schedules$2.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/Tx.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/Tx$schedules$3.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/Tx.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/Tx.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/Tx.kt` | ported |  |
| `data/Writer$Companion$ticks$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/Writer.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/Writer$clockWarning$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/Writer.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/Writer$transact$2$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/Writer.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/Writer$write$2$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/Writer.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/Writer.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/Writer.kt` | ported |  |
| `data/WritesKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/Writes.kt` | ported | file facade: `liveDescendantIds` |
| `data/repo/ChangeLogRepo$observeQuarantined$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ChangeLogRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/ChangeLogRepo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ChangeLogRepo.kt` | ported |  |
| `data/repo/ChangeLogRepoKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ChangeLogRepo.kt` | ported | file facade: `Change_log.toChange` |
| `data/repo/ItemRepo$observeAll$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ItemRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/ItemRepo$observeAll$1$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ItemRepo.kt`) | compiler-generated | lambda / suspend-lambda / function reference |
| `data/repo/ItemRepo$observeByProject$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ItemRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/ItemRepo$observeChildren$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ItemRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/ItemRepo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ItemRepo.kt` | ported |  |
| `data/repo/OccurrenceRepo$mapped$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/OccurrenceRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/OccurrenceRepo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/OccurrenceRepo.kt` | ported |  |
| `data/repo/ProjectRepo$observeAll$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ProjectRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/ProjectRepo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ProjectRepo.kt` | ported |  |
| `data/repo/ScheduleRepo$mapped$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ScheduleRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/ScheduleRepo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/ScheduleRepo.kt` | ported |  |
| `data/repo/SettingsRepo$observe$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/SettingsRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/SettingsRepo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/SettingsRepo.kt` | ported |  |
| `data/repo/TimeEntryRepo$mapped$$inlined$map$1.java` | — (part of `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/TimeEntryRepo.kt`) | compiler-generated | inlined `Flow.map` operator |
| `data/repo/TimeEntryRepo.java` | `shared/src/commonMain/kotlin/com/kyle/planner/data/repo/TimeEntryRepo.kt` | ported |  |
| `db/ChangeLogQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/ChangeLog.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Change_log.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/ChangeLog.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/DaySettingQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/DaySetting.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Day_setting.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/DaySetting.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/FieldClockQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/FieldClock.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Field_clock.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/FieldClock.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Item.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Item.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/ItemQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Item.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Meta.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Meta.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/MetaQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Meta.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Occurrence.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Occurrence.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/OccurrenceQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Occurrence.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Peer_cursor.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Meta.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/PlannerDatabase.java` | generated from all `.sq` files + `1.sqm` (SQLDelight, `PlannerDatabase`) | compiler-generated | SQLDelight output; schema/queries checked by `SchemaFromApkTest`, `QueriesFromApkTest` |
| `db/Project.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Project.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/ProjectQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Project.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Schedule.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Schedule.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/ScheduleQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Schedule.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/SelectChildIds.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Item.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/SelectRunning.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/TimeEntry.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/SelectRunningRaw.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/TimeEntry.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Settings.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Settings.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/SettingsQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/Settings.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/TimeEntryQueries.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/TimeEntry.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/Time_entry.java` | `shared/src/commonMain/sqldelight/com/kyle/planner/db/TimeEntry.sq` | compiler-generated | SQLDelight output of this `.sq` file |
| `db/shared/PlannerDatabaseImpl.java` | generated from all `.sq` files + `1.sqm` (SQLDelight) | compiler-generated | create/migrate SQL equal to `schema-v2-from-apk.sql` |
| `db/shared/PlannerDatabaseImplKt.java` | generated (SQLDelight `Schema` / `newInstance` facade) | compiler-generated |  |
| `domain/DaySetting.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/DaySetting.kt` | ported |  |
| `domain/Item.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/Item.kt` | ported |  |
| `domain/ItemKind.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/ItemKind.kt` | ported |  |
| `domain/ItemTree.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/ItemTree.kt` | ported |  |
| `domain/Occurrence.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/Occurrence.kt` | ported |  |
| `domain/OccurrenceId.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/OccurrenceId.kt` | ported |  |
| `domain/OccurrenceStatus.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/OccurrenceStatus.kt` | ported |  |
| `domain/Project.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/Project.kt` | ported |  |
| `domain/PushedLine.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/PushedLine.kt` | ported |  |
| `domain/Recurrence.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/Recurrence.kt` | ported |  |
| `domain/Schedule.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/Schedule.kt` | ported |  |
| `domain/Settings.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/Settings.kt` | ported |  |
| `domain/TimeEntry.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/TimeEntry.kt` | ported |  |
| `domain/time/DayClock.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/DayClock.kt` | ported |  |
| `domain/time/DeviceIdProvider.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/DeviceIdProvider.kt` | ported |  |
| `domain/time/IdGenerator.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/IdGenerator.kt` | ported |  |
| `domain/time/InstantRange.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/InstantRange.kt` | ported |  |
| `domain/time/LogicalDay.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/LogicalDay.kt` | ported |  |
| `domain/time/SystemTimeZoneProvider.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/SystemTimeZoneProvider.kt` | ported |  |
| `domain/time/TimeZoneProvider.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/TimeZoneProvider.kt` | ported |  |
| `domain/time/UuidV7Generator.java` | `shared/src/commonMain/kotlin/com/kyle/planner/domain/time/UuidV7Generator.kt` | ported |  |
| `planning/Backlog.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Backlog.kt` (planned) | pending WP2 |  |
| `planning/BacklogEntry.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/BacklogEntry.kt` (planned) | pending WP2 |  |
| `planning/BacklogGroup.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/BacklogGroup.kt` (planned) | pending WP2 |  |
| `planning/BacklogNode.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/BacklogNode.kt` (planned) | pending WP2 |  |
| `planning/BacklogService$observeBacklog$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `BacklogService` (confirm when `BacklogService` is ported in WP2) |
| `planning/BacklogService$observeHistory$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `BacklogService` (confirm when `BacklogService` is ported in WP2) |
| `planning/BacklogService$observeItem$lambda$0$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `BacklogService` (confirm when `BacklogService` is ported in WP2) |
| `planning/BacklogService$observeTree$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `BacklogService` (confirm when `BacklogService` is ported in WP2) |
| `planning/BacklogService.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/BacklogService.kt` (planned) | pending WP2 |  |
| `planning/BacklogServiceKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/BacklogServiceKt.kt` (planned) | pending WP2 |  |
| `planning/Cascade.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Cascade.kt` (planned) | pending WP2 |  |
| `planning/ChildLine.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/ChildLine.kt` (planned) | pending WP2 |  |
| `planning/Completion.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Completion.kt` (planned) | pending WP2 |  |
| `planning/CopyService.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/CopyService.kt` (planned) | pending WP2 |  |
| `planning/Crumb.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Crumb.kt` (planned) | pending WP2 |  |
| `planning/DayEdits.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/DayEdits.kt` (planned) | pending WP2 |  |
| `planning/DayLine.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/DayLine.kt` (planned) | pending WP2 |  |
| `planning/DayPlan.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/DayPlan.kt` (planned) | pending WP2 |  |
| `planning/DayPlanner.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/DayPlanner.kt` (planned) | pending WP2 |  |
| `planning/DayService$observeDay$lambda$0$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `DayService` (confirm when `DayService` is ported in WP2) |
| `planning/DayService$observeToday$$inlined$flatMapLatest$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `DayService` (confirm when `DayService` is ported in WP2) |
| `planning/DayService.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/DayService.kt` (planned) | pending WP2 |  |
| `planning/DayServiceKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/DayServiceKt.kt` (planned) | pending WP2 |  |
| `planning/DayState.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/DayState.kt` (planned) | pending WP2 |  |
| `planning/Entries.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Entries.kt` (planned) | pending WP2 |  |
| `planning/HistoryDay.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/HistoryDay.kt` (planned) | pending WP2 |  |
| `planning/ItemDetail.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/ItemDetail.kt` (planned) | pending WP2 |  |
| `planning/Lines.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Lines.kt` (planned) | pending WP2 |  |
| `planning/MoveResult.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/MoveResult.kt` (planned) | pending WP2 |  |
| `planning/Placement.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Placement.kt` (planned) | pending WP2 |  |
| `planning/PlanEntry.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/PlanEntry.kt` (planned) | pending WP2 |  |
| `planning/PlanViews.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/PlanViews.kt` (planned) | pending WP2 |  |
| `planning/Planning.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Planning.kt` (planned) | pending WP2 |  |
| `planning/PlanningData.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/PlanningData.kt` (planned) | pending WP2 |  |
| `planning/PlanningKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/PlanningKt.kt` (planned) | pending WP2 |  |
| `planning/PlanningStore$observe$$inlined$combine$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `PlanningStore` (confirm when `PlanningStore` is ported in WP2) |
| `planning/PlanningStore$observe$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `PlanningStore` (confirm when `PlanningStore` is ported in WP2) |
| `planning/PlanningStore$observe$2$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `PlanningStore` (confirm when `PlanningStore` is ported in WP2) |
| `planning/PlanningStore.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/PlanningStore.kt` (planned) | pending WP2 |  |
| `planning/Progress.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Progress.kt` (planned) | pending WP2 |  |
| `planning/ProjectTree.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/ProjectTree.kt` (planned) | pending WP2 |  |
| `planning/Quota.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Quota.kt` (planned) | pending WP2 |  |
| `planning/Recurrences.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Recurrences.kt` (planned) | pending WP2 |  |
| `planning/RecurrencesKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/RecurrencesKt.kt` (planned) | pending WP2 |  |
| `planning/Removal.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Removal.kt` (planned) | pending WP2 |  |
| `planning/Slot.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Slot.kt` (planned) | pending WP2 |  |
| `planning/SortKeys.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/SortKeys.kt` (planned) | pending WP2 |  |
| `planning/Stats.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Stats.kt` (planned) | pending WP2 |  |
| `planning/StatsService$observeCalendar$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `StatsService` (confirm when `StatsService` is ported in WP2) |
| `planning/StatsService$observeStreaks$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `StatsService` (confirm when `StatsService` is ported in WP2) |
| `planning/StatsService$observeSummary$$inlined$map$1.java` | — | compiler-generated | lambda / suspend-lambda / inlined-flow class inside `StatsService` (confirm when `StatsService` is ported in WP2) |
| `planning/StatsService.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/StatsService.kt` (planned) | pending WP2 |  |
| `planning/StatsSummary.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/StatsSummary.kt` (planned) | pending WP2 |  |
| `planning/Streak.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Streak.kt` (planned) | pending WP2 |  |
| `planning/StreakUnit.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/StreakUnit.kt` (planned) | pending WP2 |  |
| `planning/TimeFrame.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/TimeFrame.kt` (planned) | pending WP2 |  |
| `planning/TimeLogService.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/TimeLogService.kt` (planned) | pending WP2 |  |
| `planning/TimeMath.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/TimeMath.kt` (planned) | pending WP2 |  |
| `planning/TimeStats.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/TimeStats.kt` (planned) | pending WP2 |  |
| `planning/Timeline.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/Timeline.kt` (planned) | pending WP2 |  |
| `planning/TimelineKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/TimelineKt.kt` (planned) | pending WP2 |  |
| `planning/TimelineService.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/TimelineService.kt` (planned) | pending WP2 |  |
| `planning/TimerState.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/TimerState.kt` (planned) | pending WP2 |  |
| `planning/UndoMove.java` | `shared/src/commonMain/kotlin/com/kyle/planner/planning/UndoMove.kt` (planned) | pending WP2 |  |
| `sync/Change.java` | `shared/src/commonMain/kotlin/com/kyle/planner/sync/Change.kt` | ported |  |
| `sync/EntityKey.java` | `shared/src/commonMain/kotlin/com/kyle/planner/sync/EntityKey.kt` | ported |  |
| `sync/FieldKey.java` | `shared/src/commonMain/kotlin/com/kyle/planner/sync/FieldKey.kt` | ported |  |
| `sync/Hlc.java` | `shared/src/commonMain/kotlin/com/kyle/planner/sync/Hlc.kt` | ported |  |
| `sync/HlcClock.java` | `shared/src/commonMain/kotlin/com/kyle/planner/sync/HlcClock.kt` | ported |  |
| `sync/MergeKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/sync/Merge.kt` | ported | file facade |
| `sync/ReceiveResult.java` | `shared/src/commonMain/kotlin/com/kyle/planner/sync/ReceiveResult.kt` | ported |  |
| `ui/AppKt$App$1$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `AppKt` (confirm when `AppKt` is rebuilt in WP3) |
| `ui/AppKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/ComponentsKt$rememberNow$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComponentsKt` (confirm when `ComponentsKt` is rebuilt in WP3) |
| `ui/ComponentsKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/ComposableSingletons$ComponentsKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$DayRowKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$DialogsKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$ItemDetailScreenKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$ItemDetailSectionsKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$PlanScreenKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$QuickAddKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$SettingsScreenKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$StatsScreenKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/ComposableSingletons$TodayScreenKt.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ComposableSingletons` (confirm when `ComposableSingletons` is rebuilt in WP3) |
| `ui/DayHost.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/DayRowKt$DayRow$2$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DayRowKt` (confirm when `DayRowKt` is rebuilt in WP3) |
| `ui/DayRowKt$DayRow$2$4$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DayRowKt` (confirm when `DayRowKt` is rebuilt in WP3) |
| `ui/DayRowKt$RowActions$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DayRowKt` (confirm when `DayRowKt` is rebuilt in WP3) |
| `ui/DayRowKt$RowActions$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DayRowKt` (confirm when `DayRowKt` is rebuilt in WP3) |
| `ui/DayRowKt$RowMenu$1$4$5$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DayRowKt` (confirm when `DayRowKt` is rebuilt in WP3) |
| `ui/DayRowKt$RowMenu$1$4$6$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DayRowKt` (confirm when `DayRowKt` is rebuilt in WP3) |
| `ui/DayRowKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/DetailDialog.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/DetailDialogsKt$DetailDialogs$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DetailDialogsKt` (confirm when `DetailDialogsKt` is rebuilt in WP3) |
| `ui/DetailDialogsKt$DetailDialogs$2$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DetailDialogsKt` (confirm when `DetailDialogsKt` is rebuilt in WP3) |
| `ui/DetailDialogsKt$DetailDialogs$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DetailDialogsKt` (confirm when `DetailDialogsKt` is rebuilt in WP3) |
| `ui/DetailDialogsKt$PropertyDialogs$2$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DetailDialogsKt` (confirm when `DetailDialogsKt` is rebuilt in WP3) |
| `ui/DetailDialogsKt$PropertyDialogs$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DetailDialogsKt` (confirm when `DetailDialogsKt` is rebuilt in WP3) |
| `ui/DetailDialogsKt$PropertyDialogs$4$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DetailDialogsKt` (confirm when `DetailDialogsKt` is rebuilt in WP3) |
| `ui/DetailDialogsKt$PropertyDialogs$5$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `DetailDialogsKt` (confirm when `DetailDialogsKt` is rebuilt in WP3) |
| `ui/DetailDialogsKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/DetailRef.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/DialogsKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/DraftSaver.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/ItemDetailScreenKt$AutoSaveField$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailScreenKt` (confirm when `ItemDetailScreenKt` is rebuilt in WP3) |
| `ui/ItemDetailScreenKt$AutoSaveField$2$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailScreenKt` (confirm when `ItemDetailScreenKt` is rebuilt in WP3) |
| `ui/ItemDetailScreenKt$DayButtons$1$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailScreenKt` (confirm when `ItemDetailScreenKt` is rebuilt in WP3) |
| `ui/ItemDetailScreenKt$DetailMenu$1$3$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailScreenKt` (confirm when `ItemDetailScreenKt` is rebuilt in WP3) |
| `ui/ItemDetailScreenKt$ItemDetailScreen$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailScreenKt` (confirm when `ItemDetailScreenKt` is rebuilt in WP3) |
| `ui/ItemDetailScreenKt$TextFields$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailScreenKt` (confirm when `ItemDetailScreenKt` is rebuilt in WP3) |
| `ui/ItemDetailScreenKt$TextFields$2$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailScreenKt` (confirm when `ItemDetailScreenKt` is rebuilt in WP3) |
| `ui/ItemDetailScreenKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/ItemDetailSectionsKt$Properties$8$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailSectionsKt` (confirm when `ItemDetailSectionsKt` is rebuilt in WP3) |
| `ui/ItemDetailSectionsKt$Subtasks$2$1$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ItemDetailSectionsKt` (confirm when `ItemDetailSectionsKt` is rebuilt in WP3) |
| `ui/ItemDetailSectionsKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/ItemText.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/PlanAction.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/PlanDialog.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/PlanHost.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/PlanScreenKt$NodeMenu$1$4$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `PlanScreenKt` (confirm when `PlanScreenKt` is rebuilt in WP3) |
| `ui/PlanScreenKt$NodeRow$2$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `PlanScreenKt` (confirm when `PlanScreenKt` is rebuilt in WP3) |
| `ui/PlanScreenKt$PlanDialogs$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `PlanScreenKt` (confirm when `PlanScreenKt` is rebuilt in WP3) |
| `ui/PlanScreenKt$PlanDialogs$2$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `PlanScreenKt` (confirm when `PlanScreenKt` is rebuilt in WP3) |
| `ui/PlanScreenKt$PlanDialogs$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `PlanScreenKt` (confirm when `PlanScreenKt` is rebuilt in WP3) |
| `ui/PlanScreenKt$PlanDialogs$4$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `PlanScreenKt` (confirm when `PlanScreenKt` is rebuilt in WP3) |
| `ui/PlanScreenKt$PlanScreen$3$rows$1$2$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `PlanScreenKt` (confirm when `PlanScreenKt` is rebuilt in WP3) |
| `ui/PlanScreenKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/PlannerIcons.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/Platform_androidKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/PromptSpec.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/QuickAddKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/ReorderableKt$ReorderableColumn$1$1$handle$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `ReorderableKt` (confirm when `ReorderableKt` is rebuilt in WP3) |
| `ui/ReorderableKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/RowTags.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/SettingsScreenKt$DayStartDialog$lambda$2$0$0$$inlined$items$default$2.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `SettingsScreenKt` (confirm when `SettingsScreenKt` is rebuilt in WP3) |
| `ui/SettingsScreenKt$SettingsScreen$update$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `SettingsScreenKt` (confirm when `SettingsScreenKt` is rebuilt in WP3) |
| `ui/SettingsScreenKt$ZoneDialog$lambda$6$0$1$0$$inlined$items$default$2.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `SettingsScreenKt` (confirm when `SettingsScreenKt` is rebuilt in WP3) |
| `ui/SettingsScreenKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/StatsScreenKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/Tab.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/ThemeKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/TodayDialog.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/TodayDialogsKt$DayDialogs$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayDialogsKt` (confirm when `TodayDialogsKt` is rebuilt in WP3) |
| `ui/TodayDialogsKt$DayDialogs$2$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayDialogsKt` (confirm when `TodayDialogsKt` is rebuilt in WP3) |
| `ui/TodayDialogsKt$DayDialogs$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayDialogsKt` (confirm when `TodayDialogsKt` is rebuilt in WP3) |
| `ui/TodayDialogsKt$LineDialogs$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayDialogsKt` (confirm when `TodayDialogsKt` is rebuilt in WP3) |
| `ui/TodayDialogsKt$LineDialogs$2$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayDialogsKt` (confirm when `TodayDialogsKt` is rebuilt in WP3) |
| `ui/TodayDialogsKt$LineDialogs$3$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayDialogsKt` (confirm when `TodayDialogsKt` is rebuilt in WP3) |
| `ui/TodayDialogsKt$LineDialogs$4$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayDialogsKt` (confirm when `TodayDialogsKt` is rebuilt in WP3) |
| `ui/TodayDialogsKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/TodayScreenKt$DayContent$6$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayScreenKt` (confirm when `TodayScreenKt` is rebuilt in WP3) |
| `ui/TodayScreenKt$DayContent$move$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayScreenKt` (confirm when `TodayScreenKt` is rebuilt in WP3) |
| `ui/TodayScreenKt$DayScaffold$3$1$1$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayScreenKt` (confirm when `TodayScreenKt` is rebuilt in WP3) |
| `ui/TodayScreenKt$TodayScreen$1$1.java` | — | compiler-generated | lambda / Compose singleton / suspend-lambda class inside `TodayScreenKt` (confirm when `TodayScreenKt` is rebuilt in WP3) |
| `ui/TodayScreenKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/UiActions.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/UiTags.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/` (planned) | pending WP3 | UI rewrite |
| `ui/model/AppEnv.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/AppEnv.kt` (planned) | pending WP2 |  |
| `ui/model/Commands.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/Commands.kt` (planned) | pending WP2 |  |
| `ui/model/Dates.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/Dates.kt` (planned) | pending WP2 |  |
| `ui/model/Format.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/Format.kt` (planned) | pending WP2 |  |
| `ui/model/FormatKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/FormatKt.kt` (planned) | pending WP2 |  |
| `ui/model/Input.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/Input.kt` (planned) | pending WP2 |  |
| `ui/model/Messages.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/Messages.kt` (planned) | pending WP2 |  |
| `ui/model/PlanRow.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/PlanRow.kt` (planned) | pending WP2 |  |
| `ui/model/PlanRowKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/PlanRowKt.kt` (planned) | pending WP2 |  |
| `ui/model/QuickAddDraft.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/QuickAddDraft.kt` (planned) | pending WP2 |  |
| `ui/model/QuickAddDraftKt.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/QuickAddDraftKt.kt` (planned) | pending WP2 |  |
| `ui/model/Reorder.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/Reorder.kt` (planned) | pending WP2 |  |
| `ui/model/RepeatDraft.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/RepeatDraft.kt` (planned) | pending WP2 |  |
| `ui/model/RepeatKind.java` | `shared/src/commonMain/kotlin/com/kyle/planner/ui/model/RepeatKind.kt` (planned) | pending WP2 |  |

Totals after WP1: ported 69, compiler-generated 116, pending WP2 66, pending WP3 33 — 284 files.
