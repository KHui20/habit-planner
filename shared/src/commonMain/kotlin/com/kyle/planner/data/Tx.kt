package com.kyle.planner.data

import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import kotlin.time.Instant

/** What a `writer.write { }` block can change. */
class Tx(
    scope: Writer.WriteScope,
    db: PlannerDatabase,
    now: () -> Instant,
) {
    val projects =
        EntityWrites(
            scope,
            ProjectSpec,
            Project::id,
            Project::toFields,
            { null },
            {
                db.projectQueries
                    .selectById(it)
                    .executeAsOneOrNull()
                    ?.toDomain()
            },
        )
    val timeEntries = TimeEntryWrites(scope, db.timeEntryQueries)
    val items = ItemWrites(scope, db.itemQueries, timeEntries, now)
    val schedules =
        EntityWrites(
            scope,
            ScheduleSpec,
            Schedule::id,
            Schedule::toFields,
            Schedule::validationError,
            {
                db.scheduleQueries
                    .selectById(it)
                    .executeAsOneOrNull()
                    ?.toDomainOrNull()
            },
        )
    val occurrences = OccurrenceWrites(scope, db.occurrenceQueries)
    val settings = SettingsWrites(scope, db.settingsQueries)
    val days = DayWrites(scope)
}
