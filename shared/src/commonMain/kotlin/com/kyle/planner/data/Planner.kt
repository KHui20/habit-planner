package com.kyle.planner.data

import app.cash.sqldelight.db.SqlDriver
import com.kyle.planner.data.repo.ChangeLogRepo
import com.kyle.planner.data.repo.ItemRepo
import com.kyle.planner.data.repo.OccurrenceRepo
import com.kyle.planner.data.repo.ProjectRepo
import com.kyle.planner.data.repo.ScheduleRepo
import com.kyle.planner.data.repo.SettingsRepo
import com.kyle.planner.data.repo.TimeEntryRepo
import com.kyle.planner.data.repo.TrashRepo
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.time.DayClock
import com.kyle.planner.domain.time.DeviceIdProvider
import com.kyle.planner.domain.time.IdGenerator
import com.kyle.planner.domain.time.TimeZoneProvider
import com.kyle.planner.domain.time.UuidV7Generator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * Data-layer composition root. Its constructor does disk I/O (device id, persisted clock), so build it
 * off the main thread (behaviour-rules §10).
 */
class Planner(
    driver: SqlDriver,
    clock: Clock,
    timeZones: TimeZoneProvider,
    val ids: IdGenerator = UuidV7Generator(clock),
    deviceIds: DeviceIdProvider? = null,
    internal val context: CoroutineContext = Dispatchers.IO,
) {
    internal val db: PlannerDatabase = PlannerDatabase(driver)
    val dayClock = DayClock(clock, timeZones)
    val writer = Writer(db, driver, ids, deviceIds ?: PersistedDeviceId(db, ids), { clock.now().toEpochMilliseconds() }, context)
    val projects = ProjectRepo(db, writer, context)
    val items = ItemRepo(db, writer, context)
    val schedules = ScheduleRepo(db, writer, context)
    val occurrences = OccurrenceRepo(db, writer, context)
    val timeEntries = TimeEntryRepo(db, writer, context)
    val settings = SettingsRepo(db, writer, context)
    val changes = ChangeLogRepo(db, context)
    val trash = TrashRepo(db, writer, context)

    val clockWarning: Flow<Boolean> get() = writer.clockWarning

    suspend fun today(): LocalDate = dayClock.today(settings.get())
}
