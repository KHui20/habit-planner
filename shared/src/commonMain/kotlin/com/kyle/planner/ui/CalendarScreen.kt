@file:OptIn(ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.CalendarMove
import com.kyle.planner.planning.CalendarRange
import com.kyle.planner.planning.Ghost
import com.kyle.planner.planning.MoveResult
import com.kyle.planner.planning.isoWeekStart
import com.kyle.planner.planning.weekOf
import com.kyle.planner.ui.model.CalendarGrid
import com.kyle.planner.ui.model.CalendarMessages
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** The two faces of the Today tab. */
internal enum class TodayMode(
    val label: String,
    val tag: String,
) {
    LIST("List", CalendarTags.MODE_LIST),
    CALENDAR("Calendar", CalendarTags.MODE_CALENDAR),
}

internal enum class CalendarView(
    val label: String,
) {
    MONTH("Month"),
    WEEK("Week"),
    DAY("Day"),
}

private const val WEEK = 7
private const val LONG_TITLE_MAX_SCALE = 1.3f

/** The switches in a row that they share with the title, and their shares of a row of their own. */
private val MODE_WIDTH = 204.dp // with the one Undo / Redo button beside its switch
private val VIEW_WIDTH = 176.dp
private const val MODE_SHARE = 17f
private const val VIEW_SHARE = 19f

/** A segmented switch without the check marks, so that the labels keep their room at large fonts. */
@Composable
internal fun <T> Switcher(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    tag: (T) -> String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    margin: Dp = 16.dp,
    padding: Dp = 4.dp,
    onSelect: (T) -> Unit,
) {
    val size = cappedLabelSize()
    SingleChoiceSegmentedButtonRow(modifier.padding(horizontal = margin, vertical = 2.dp)) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                modifier = Modifier.testTag(tag(option)),
                icon = {},
                contentPadding = PaddingValues(horizontal = padding),
            ) { Text(label(option), maxLines = 1, fontSize = size) }
        }
    }
}

/**
 * The calendar: month, week and day. [date] is the selected day; [dayView] is its Day view. A day opened from the month
 * or week goes back there with Back.
 */
@Composable
internal fun CalendarScreen(
    host: DayHost,
    view: CalendarView,
    date: LocalDate,
    onView: (CalendarView) -> Unit,
    onDate: (LocalDate) -> Unit,
    dialogOpen: Boolean,
    frame: CalendarFrame,
    dayView: @Composable () -> Unit,
) {
    var cameFrom by rememberSaveable { mutableStateOf<CalendarView?>(null) }
    val openDay = { day: LocalDate ->
        onDate(day)
        cameFrom = view
        onView(CalendarView.DAY)
    }
    SystemBackHandler(view == CalendarView.DAY && cameFrom != null) {
        cameFrom?.let(onView)
        cameFrom = null
    }
    val focus = remember { FocusRequester() }
    // keys reach the calendar again after a dialog closes
    LaunchedEffect(view, dialogOpen) { if (!dialogOpen) focus.requestFocus() }
    Column(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { handleKey(it, date, host.today, onDate) }
            .focusRequester(focus)
            .focusable(),
    ) {
        val short = frame.layout.short
        Controls(
            frame,
            day = view == CalendarView.DAY,
            viewSwitch = { modifier ->
                Switcher(
                    CalendarView.entries,
                    view,
                    { it.label },
                    { CalendarTags.calendarView(it.name) },
                    modifier,
                    frame.layout.switchMargin,
                    frame.layout.switchPadding,
                ) {
                    cameFrom = null
                    onView(it)
                }
            },
            title = { PeriodTitle(view, date, host.today, onDate, short, it) },
        )
        when (view) {
            CalendarView.DAY -> dayView()
            else -> Grid(host, view, date, openDay, short)
        }
    }
}

/** The rows above the month, week or day: stacked when there is height for that, else shared. */
@Composable
private fun Controls(
    frame: CalendarFrame,
    day: Boolean,
    viewSwitch: @Composable (Modifier) -> Unit,
    title: @Composable (Modifier) -> Unit,
) {
    if (!frame.layout.short) {
        viewSwitch(Modifier.fillMaxWidth())
        if (!day) title(Modifier)
        return
    }
    val wide = frame.layout == CalendarLayout.SHORT_WIDE
    Row(verticalAlignment = Alignment.CenterVertically) {
        frame.modeSwitch(if (wide) Modifier.width(MODE_WIDTH) else Modifier.weight(MODE_SHARE))
        viewSwitch(if (wide) Modifier.width(VIEW_WIDTH) else Modifier.weight(VIEW_SHARE))
        if (wide) {
            if (day) frame.dayBar(Modifier.weight(1f)) else title(Modifier.weight(1f))
        }
    }
    if (!wide && !day) title(Modifier)
}

/** Left and right step a day, up and down a week, T goes to today. */
private fun handleKey(
    event: KeyEvent,
    date: LocalDate,
    today: LocalDate,
    onDate: (LocalDate) -> Unit,
): Boolean {
    val modified = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed
    if (event.type != KeyEventType.KeyDown || modified) return false
    val to =
        when (event.key) {
            Key.DirectionLeft -> date.minus(1, DateTimeUnit.DAY)
            Key.DirectionRight -> date.plus(1, DateTimeUnit.DAY)
            Key.DirectionUp -> date.minus(WEEK, DateTimeUnit.DAY)
            Key.DirectionDown -> date.plus(WEEK, DateTimeUnit.DAY)
            Key.T -> today
            else -> return false
        }
    onDate(to)
    return true
}

@Composable
private fun Grid(
    host: DayHost,
    view: CalendarView,
    date: LocalDate,
    openDay: (LocalDate) -> Unit,
    short: Boolean,
) {
    val month = view == CalendarView.MONTH
    val (from, to) = if (month) CalendarGrid.monthRange(date) else weekOf(date)
    val options = LocalViewOptions.current
    val withDeleted = options.showDeleted
    val range by rememberFlow<CalendarRange?>(null, host.env, from, to, withDeleted) {
        host.env.planning.calendar
            .observe(from, to, withDeleted)
    }
    val add = { day: LocalDate, start: LocalTime?, minutes: Int? -> host.dialog(addDialog(day, start, minutes)) }
    Box(Modifier.fillMaxSize()) {
        range?.hiding(options)?.let { shown ->
            if (month) {
                // a range still loading for another month is not drawn as this one
                if (shown.days.size > WEEK) MonthView(shown, date, openDay) { add(it, null, null) }
            } else if (shown.days.size == WEEK) {
                WeekView(shown, date, weekActions(host, openDay, add), short)
            }
        }
        FloatingActionButton(
            onClick = { add(date, null, null) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag(UiTags.FAB),
        ) { Icon(PlannerIcons.add, "Add on ${Dates.longDate(date)}") }
    }
}

/** The moved and deleted rows the switches leave out (D25). */
internal fun CalendarRange.hiding(options: ViewOptions): CalendarRange =
    copy(
        days =
            days.map { day ->
                day.copy(ghosts = day.ghosts.filter { if (it.ghost == Ghost.MOVED) options.showMoved else options.showDeleted })
            },
    )

/** The quick add sheet with the day, and the time when it came from the grid, filled in. */
internal fun addDialog(
    date: LocalDate,
    start: LocalTime?,
    minutes: Int?,
): TodayDialog.QuickAdd {
    val time = start?.let { Format.time(it) }.orEmpty()
    // the tapped weekday is ready for a weekday habit, so that it starts on this date
    val draft = QuickAddDraft(start = time, minutes = minutes?.toString().orEmpty(), repeat = RepeatDraft(weekdays = setOf(date.dayOfWeek)))
    return TodayDialog.QuickAdd(draft, date, fromPlan = true)
}

@Composable
private fun PeriodTitle(
    view: CalendarView,
    date: LocalDate,
    today: LocalDate,
    onDate: (LocalDate) -> Unit,
    short: Boolean,
    modifier: Modifier,
) {
    val month = view == CalendarView.MONTH
    val long = LocalDensity.current.fontScale <= LONG_TITLE_MAX_SCALE
    val step = { by: Int -> onDate(date.plus(by, if (month) DateTimeUnit.MONTH else DateTimeUnit.WEEK)) }
    val style = MaterialTheme.typography.titleMedium
    // in a shared row neither text may push the row taller
    val shown = if (short) style.copy(fontSize = cappedSize(style.fontSize), lineHeight = TextUnit.Unspecified) else style
    val measurer = rememberTextMeasurer()
    val todaySize = if (short) cappedSize(MaterialTheme.typography.labelLarge.fontSize) else TextUnit.Unspecified
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { step(-1) }, modifier = Modifier.testTag(CalendarTags.CAL_PREV)) {
            Icon(PlannerIcons.chevronLeft, if (month) "Previous month" else "Previous week")
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            // the month is shortened rather than cut off ("Decembe...")
            val fits = !month || measurer.measure(Dates.monthTitle(date), shown).size.width <= constraints.maxWidth
            Text(
                when {
                    !month && long -> Dates.weekTitle(date.isoWeekStart())
                    !month -> Dates.monthDay(date.isoWeekStart())
                    long && fits -> Dates.monthTitle(date)
                    else -> Dates.monthShortTitle(date)
                },
                modifier = Modifier.fillMaxWidth().testTag(CalendarTags.CAL_TITLE),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = shown,
            )
        }
        IconButton(onClick = { step(1) }, modifier = Modifier.testTag(CalendarTags.CAL_NEXT)) {
            Icon(PlannerIcons.chevronRight, if (month) "Next month" else "Next week")
        }
        TextButton(onClick = { onDate(today) }, modifier = Modifier.testTag(CalendarTags.CAL_TODAY)) {
            Text("Today", maxLines = 1, fontSize = todaySize)
        }
    }
}

internal fun weekActions(
    host: DayHost,
    openDay: (LocalDate) -> Unit,
    add: (LocalDate, LocalTime?, Int?) -> Unit,
    tick: ((CalendarLine, Boolean) -> Unit)? = null,
): WeekActions =
    WeekActions(
        openDay = openDay,
        openItem = host.openItem,
        ghost = { host.dialog(TodayDialog.Hidden(it)) },
        add = add,
        drop = { line, to, start, minutes -> host.actions.run { drop(host, line, to, start, minutes) } },
        resize = { line, minutes -> resizeLine(host, line, minutes) },
        tick = tick,
    )

/** Drops [line] on [to] and says what happened; a move to another day offers Undo. */
private suspend fun drop(
    host: DayHost,
    line: CalendarLine,
    to: LocalDate,
    start: LocalTime?,
    minutes: Int?,
) {
    val from = line.occurrence.date
    val planning = host.env.planning
    // a new time on the same day, for a repeating item: which days?
    if (line.repeats && from == to && start != null) {
        askRetime(host, line, start, minutes)
        return
    }
    when (val outcome = planning.calendar.drop(line.item.id, from, to, start, minutes)) {
        CalendarMove.Unchanged, CalendarMove.Retimed -> Unit
        CalendarMove.Skipped -> host.actions.say(CalendarMessages.SKIPPED)
        is CalendarMove.ToDay ->
            when (outcome.result) {
                is MoveResult.Moved ->
                    host.actions.offerUndo(Messages.moved(outcome.result, to)) {
                        if (!planning.days.undoMove(line.item.id, from)) host.actions.say("Can't undo")
                    }
                MoveResult.AlreadyOnTarget -> host.actions.say(CalendarMessages.onePerDay(line.item.title, to))
                else -> host.actions.say(Messages.moved(outcome.result, to))
            }
    }
}
