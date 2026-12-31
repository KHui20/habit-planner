package com.kyle.planner.planning

import app.cash.sqldelight.coroutines.asFlow
import com.kyle.planner.data.ItemSpec
import com.kyle.planner.data.Planner
import com.kyle.planner.data.SettingsSpec
import com.kyle.planner.data.deletedSince
import com.kyle.planner.data.gone
import com.kyle.planner.data.toDomain
import com.kyle.planner.data.toDomainOrNull
import com.kyle.planner.data.unsetDays
import com.kyle.planner.domain.DaySetting
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.Settings
import com.kyle.planner.domain.time.LogicalDay
import com.kyle.planner.sync.Hlc
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** Loads [PlanningData] snapshots from the database and re-emits one whenever a table the planner reads changes. */
class PlanningStore(
    private val planner: Planner,
) {
    private val db = planner.db

    /** Everything the planning functions need for the days `from`..`to` (open and done lookups cover all dates). */
    fun load(
        from: LocalDate,
        to: LocalDate,
    ): PlanningData {
        val items = planner.items.loadDisplayTree()
        val projects =
            db.projectQueries
                .selectLive()
                .executeAsList()
                .map { it.toDomain() }
        val schedules =
            db.scheduleQueries
                .selectLive()
                .executeAsList()
                .mapNotNull { it.toDomainOrNull() }
        val occurrences =
            db.occurrenceQueries
                .selectBetween(from.toString(), to.toString())
                .executeAsList()
                .map { it.toDomain() }
        val open =
            db.occurrenceQueries
                .selectOpen()
                .executeAsList()
                .map { it.toDomain() }
        val done = DoneState.doneItemIds(db.occurrenceQueries.selectDoneItemIds().executeAsList(), items)
        // The minutes of deleted items stay in the totals (D45).
        val entries =
            db.timeEntryQueries
                .selectForTotals()
                .executeAsList()
                .mapNotNull { it.toDomainOrNull() }
        val settings = settings()
        val unset = db.unsetDays()
        val daySettings =
            db.daySettingQueries
                .selectBetween(from.toString(), to.toString())
                .executeAsList()
                .filter { it.id !in unset }
                .map { DaySetting(LocalDate.parse(it.id), it.cascade_times) }
        return PlanningData(items, projects, schedules, occurrences, open, done, entries, settings, daySettings)
    }

    /**
     * The calendar's range read: only what decides which lines are on the days `from`..`to` (no timers, open or done
     * lookups or day settings), so that a month stays quick on a large database.
     */
    fun loadRange(
        from: LocalDate,
        to: LocalDate,
    ): PlanningData {
        val items = planner.items.loadDisplayTree()
        val schedules =
            db.scheduleQueries
                .selectLive()
                .executeAsList()
                .mapNotNull { it.toDomainOrNull() }
        val occurrences =
            db.occurrenceQueries
                .selectBetween(from.toString(), to.toString())
                .executeAsList()
                .map { it.toDomain() }
        return PlanningData(items, emptyList(), schedules, occurrences, emptyList(), emptySet(), emptyList(), settings(), emptyList())
    }

    /** The settings alone. */
    fun settings(): Settings =
        db.settingsQueries
            .selectById(SettingsSpec.SINGLETON_ID)
            .executeAsOneOrNull()
            ?.toDomain() ?: Settings()

    /** The lines and rules of the items in the trash on `from`..`to`, for "Show deleted". */
    fun loadDeleted(
        from: LocalDate,
        to: LocalDate,
    ): DeletedRows {
        val settings = settings()
        val gone = db.gone().items
        val items =
            db.itemQueries
                .selectAll()
                .executeAsList()
                .filter { it.deleted && it.id !in gone }
                .map { it.toDomain() }
        val schedules =
            db.scheduleQueries
                .selectOfDeletedItems()
                .executeAsList()
                .mapNotNull { it.toDomainOrNull() }
        val occurrences =
            db.occurrenceQueries
                .selectOfDeletedItems(from.toString(), to.toString())
                .executeAsList()
                .map { it.toDomain() }
        val zone = planner.dayClock.zone(settings)
        val deletedOn =
            db
                .deletedSince()
                .entries
                .filter { it.key.first == ItemSpec.entity }
                .mapNotNull { (key, clock) ->
                    val wall = runCatching { Hlc.decode(clock).wallMs }.getOrNull() ?: return@mapNotNull null
                    key.second to LogicalDay.of(Instant.fromEpochMilliseconds(wall), zone, settings.dayStart)
                }.toMap()
        val data = PlanningData(items, emptyList(), schedules, occurrences, emptyList(), emptySet(), emptyList(), settings, emptyList())
        val live = planner.items.loadDisplayTree().associateBy { it.id }
        val now = planner.writer.now().toEpochMilliseconds()

        fun entry(line: Occurrence) = live[line.itemId]?.let { PlanEntry(it, line, true, null) }
        val removed = RemovedLines(db).restorable(from, to, now).mapNotNull(::entry)
        val cuts = SeriesCuts(planner)
        val stopped = live.keys.flatMap { cuts.stopped(it, from, to, now) }.mapNotNull(::entry)
        return DeletedRows(data, deletedOn, removed, stopped)
    }

    /** A fresh [loadRange] after every change to the items, schedules, occurrences or settings. */
    fun observeRange(
        from: LocalDate,
        to: LocalDate,
    ): Flow<PlanningData> = observeChanges().map { withContext(planner.context) { loadRange(from, to) } }

    /** Emits at the start and after every change to what [loadRange] reads. */
    fun observeChanges(): Flow<Unit> =
        combine(
            db.itemQueries.selectLive().asFlow(),
            db.scheduleQueries.selectLive().asFlow(),
            db.occurrenceQueries.selectOpen().asFlow(),
            db.settingsQueries.selectById(SettingsSpec.SINGLETON_ID).asFlow(),
        ) { _, _, _, _ -> }.conflate()

    fun loadAll(): PlanningData = load(FIRST_DATE, LAST_DATE)

    /** A fresh [PlanningData] for `from`..`to` after every change to any table the planner reads. */
    fun observe(
        from: LocalDate,
        to: LocalDate,
    ): Flow<PlanningData> =
        combine(triggers()) { }
            .map { withContext(planner.context) { load(from, to) } }

    fun observeAll(): Flow<PlanningData> = observe(FIRST_DATE, LAST_DATE)

    private fun triggers(): List<Flow<Any>> =
        listOf(
            db.itemQueries.selectLive().asFlow(),
            db.projectQueries.selectLive().asFlow(),
            db.scheduleQueries.selectLive().asFlow(),
            db.occurrenceQueries.selectOpen().asFlow(),
            db.timeEntryQueries.selectLive().asFlow(),
            db.settingsQueries.selectById(SettingsSpec.SINGLETON_ID).asFlow(),
            db.daySettingQueries.selectBetween(FIRST_DATE.toString(), LAST_DATE.toString()).asFlow(),
        )

    companion object {
        val FIRST_DATE = LocalDate(1, 1, 1)
        val LAST_DATE = LocalDate(9999, 12, 31)
    }
}
