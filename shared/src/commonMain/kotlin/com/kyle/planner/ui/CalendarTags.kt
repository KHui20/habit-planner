package com.kyle.planner.ui

import kotlinx.datetime.LocalDate

/** Test tags of the List | Calendar switch and the calendar views. */
object CalendarTags {
    const val MODE_LIST = "mode_list"
    const val MODE_CALENDAR = "mode_calendar"
    const val CAL_TITLE = "calendar_title"
    const val CAL_PREV = "calendar_prev"
    const val CAL_NEXT = "calendar_next"
    const val CAL_TODAY = "calendar_today"
    const val WEEK_GRID = "week_grid"
    const val FROM_PLAN = "from_plan"

    fun calendarView(name: String): String = "calendar_view_$name"

    fun monthCell(date: LocalDate): String = "month_cell_$date"

    fun monthAdd(date: LocalDate): String = "month_add_$date"

    fun weekHeader(date: LocalDate): String = "week_header_$date"

    fun weekAllDay(date: LocalDate): String = "week_all_day_$date"

    fun block(
        itemId: String,
        date: LocalDate,
    ): String = "week_block_${itemId}_$date"

    fun allDayChip(
        itemId: String,
        date: LocalDate,
    ): String = "week_chip_${itemId}_$date"

    /** The tick box of a line in Day view. */
    fun tick(
        itemId: String,
        date: LocalDate,
    ): String = "day_tick_${itemId}_$date"

    fun planPick(itemId: String): String = "plan_pick_$itemId"

    /** A greyed moved or deleted chip of the week's all-day row. */
    fun ghostChip(
        itemId: String,
        date: LocalDate,
    ): String = "week_ghost_${itemId}_$date"
}
