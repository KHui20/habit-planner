package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus

/** Plan tab: the master list, the project tree, item detail and history, and add-to-day / remove-from-day. */
class BacklogService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    private val clock = planner.dayClock

    fun observeBacklog(): Flow<List<BacklogGroup>> = store.observeAll().map { Backlog.groups(it, clock.today(it.settings)) }

    fun observeTree(): Flow<List<ProjectTree>> = store.observeAll().map { PlanViews.tree(it, clock.today(it.settings)) }

    fun observeHistory(
        itemId: String,
        days: Int,
    ): Flow<List<HistoryDay>> =
        store.observeAll().map { data ->
            val today = clock.today(data.settings)
            PlanViews.history(data, itemId, today.minus(days - 1, DateTimeUnit.DAY), today, today)
        }

    fun observeItem(
        itemId: String,
        date: LocalDate,
    ): Flow<ItemDetail?> {
        val (from, to) = weekOf(date)
        return store.observe(from, to).map { Backlog.detail(it, itemId, date) }
    }

    /** Adds [itemId] to [date] through the placement function; null if it is already planned there. */
    suspend fun addToDay(
        itemId: String,
        date: LocalDate,
        start: LocalTime? = null,
        minutes: Int? = null,
        startDayOffset: Int = 0,
    ): Occurrence? =
        planner.writer.write { write ->
            val (from, to) = weekOf(date)
            val data = store.load(from, to)
            val item = requireNotNull(data.itemsById[itemId]) { "no live item $itemId" }
            DayEdits.addition(data, item, date, frame(data.itemOn(item, date), start, minutes, startDayOffset))?.let {
                write.createPlaced(data, date, listOf(it)).created.single()
            }
        }

    /** Removes [itemId] from [date] (a scheduled line is skipped, an ad-hoc line is deleted); false if it was not there. */
    suspend fun removeFromDay(
        itemId: String,
        date: LocalDate,
    ): Boolean =
        planner.writer.write { write ->
            val (from, to) = weekOf(date)
            val removal = DayEdits.removal(store.load(from, to), itemId, date)
            if (removal != null) write.remove(removal)
            removal != null
        }
}

/** The time frame for adding [item] to a day: the given start/length, else the item's defaults. */
fun frame(
    item: Item,
    start: LocalTime?,
    minutes: Int?,
    startDayOffset: Int,
): TimeFrame = TimeFrame(start ?: item.defaultStartTime, minutes ?: item.defaultMinutes, if (start != null) startDayOffset else 0)
