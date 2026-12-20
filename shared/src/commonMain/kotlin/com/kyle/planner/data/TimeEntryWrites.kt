package com.kyle.planner.data

import com.kyle.planner.db.TimeEntryQueries
import com.kyle.planner.db.Time_entry
import com.kyle.planner.domain.TimeEntry
import kotlin.time.Instant

class TimeEntryWrites(
    scope: Writer.WriteScope,
    private val queries: TimeEntryQueries,
) : EntityWrites<TimeEntry>(
        scope,
        TimeEntrySpec,
        TimeEntry::id,
        TimeEntry::toFields,
        TimeEntry::validationError,
        { queries.selectById(it).executeAsOneOrNull()?.toDomainOrNull() },
    ) {
    /** Starts a timer; one timer runs at a time (D4), so any running timer stops at [at]. */
    fun start(
        id: String,
        occurrenceId: String,
        at: Instant,
    ): TimeEntry {
        stopRunning(at) { true }
        return TimeEntry(id, occurrenceId, at).also { create(it) }
    }

    fun stop(
        id: String,
        at: Instant,
    ): TimeEntry? = update(id) { if (it.running) it.copy(endedAt = maxOf(at, it.startedAt)) else it }

    internal fun stopRunning(
        at: Instant,
        which: (TimeEntry) -> Boolean,
    ) {
        queries
            .selectRunningRaw(::Time_entry)
            .executeAsList()
            .mapNotNull { it.toDomainOrNull() }
            .filter(which)
            .forEach { stop(it.id, at) }
    }
}
