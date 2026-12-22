package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Stats tab: completion %, minutes by day and item, streaks and quota progress. */
class StatsService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    private val clock = planner.dayClock

    fun observeSummary(
        from: LocalDate,
        to: LocalDate,
    ): Flow<StatsSummary> = store.observeAll().map { summary(it, from, to) }

    fun observeCalendar(
        from: LocalDate,
        to: LocalDate,
    ): Flow<Map<LocalDate, Completion>> = store.observeAll().map { PlanViews.completionByDay(it, from, to, clock.today(it.settings)) }

    fun observeStreaks(): Flow<Map<String, Streak>> = store.observeAll().map { streaks(it) }

    suspend fun summary(
        from: LocalDate,
        to: LocalDate,
    ): StatsSummary = withContext(planner.context) { summary(store.loadAll(), from, to) }

    suspend fun week(date: LocalDate): StatsSummary = summary(date.isoWeekStart(), date.isoWeekEnd())

    suspend fun streaks(): Map<String, Streak> = withContext(planner.context) { streaks(store.loadAll()) }

    /** Times-per-week progress of [itemId] for the week of [date]; null if it has no quota on [date]. */
    suspend fun quota(
        itemId: String,
        date: LocalDate,
    ): Quota? =
        withContext(planner.context) {
            val (from, to) = weekOf(date)
            val data = store.load(from, to)
            Entries.of(data, itemId, date)?.quotaTarget?.let { Quota(Stats.doneInWeek(data, itemId, date), it) }
        }

    fun summary(
        data: PlanningData,
        from: LocalDate,
        to: LocalDate,
    ): StatsSummary {
        val now = clock.now()
        return StatsSummary(
            from,
            to,
            Stats.completion(data, from, to, clock.today(data.settings)),
            TimeStats.minutesByDay(data, from, to, now),
            TimeStats.minutesByItem(data, from, to, now),
        )
    }

    private fun streaks(data: PlanningData): Map<String, Streak> {
        val today = clock.today(data.settings)
        return Stats.streakItems(data).associate { it.id to Stats.streak(data, it, today) }
    }
}
