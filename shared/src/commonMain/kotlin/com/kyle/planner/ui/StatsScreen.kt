@file:OptIn(ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.Item
import com.kyle.planner.planning.Completion
import com.kyle.planner.planning.DayPlan
import com.kyle.planner.planning.StatsSummary
import com.kyle.planner.planning.Streak
import com.kyle.planner.planning.StreakUnit
import com.kyle.planner.planning.isoWeekEnd
import com.kyle.planner.planning.isoWeekStart
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.doneCount
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val BAR_AREA = 140
private const val BAR_FRACTION = 0.8f
private const val CONTRAST_OFFSET = 0.05f
private const val MIN_ALPHA = 0.15f
private const val MIN_BAR = 0.01f
private const val PERCENT = 100f
private const val WEEK = 7
private const val FILL = 0.85f

/** The Stats tab: today and this week at a glance, minutes per day and item, streaks and a month calendar. */
@Composable
fun StatsScreen(env: AppEnv) {
    val today by rememberFlow<LocalDate?>(null, env) { env.planning.days.observeTodayDate() }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Stats") }, windowInsets = WindowInsets(0, 0, 0, 0)) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        val day = today ?: return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Overview(env, day)
            LastSevenDays(env, day)
            Streaks(env)
            Calendar(env, day)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Overview(
    env: AppEnv,
    today: LocalDate,
) {
    val stats = env.planning.stats
    val lastStart = today.isoWeekStart().minus(WEEK, DateTimeUnit.DAY)
    val day by rememberFlow<DayPlan?>(null, env, today) { env.planning.days.observeDay(today) }
    val todaySummary by rememberFlow<StatsSummary?>(null, env, today) { stats.observeSummary(today, today) }
    val week by rememberFlow<StatsSummary?>(null, env, today) {
        stats.observeSummary(today.isoWeekStart(), today.isoWeekEnd())
    }
    val lastWeek by rememberFlow<StatsSummary?>(null, env, lastStart) {
        stats.observeSummary(lastStart, lastStart.isoWeekEnd())
    }
    SectionHeader("Overview", inset = false)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatCard(
            "Today",
            Messages.doneOf(day?.let { doneCount(it) }),
            todaySummary?.let { Format.minutes(it.minutes) },
            Modifier.weight(1f),
        )
        StatCard(
            "This week",
            Format.percent(week?.completion?.percent),
            compare(week?.completion, lastWeek?.completion),
            Modifier.weight(1f),
        )
    }
}

private fun compare(
    now: Completion?,
    before: Completion?,
): String {
    val b = before?.percent ?: return "Last week: —"
    val a = now?.percent ?: return "Last week: " + Format.percent(b)
    return (if (a >= b) "+" else "−") + abs(a - b) + " pts vs last week"
}

@Composable
private fun StatCard(
    title: String,
    value: String,
    note: String?,
    modifier: Modifier,
) {
    Surface(modifier, RoundedCornerShape(12.dp), MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(value, Modifier.testTag(UiTags.stat(title)), style = MaterialTheme.typography.headlineMedium)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LastSevenDays(
    env: AppEnv,
    today: LocalDate,
) {
    val from = today.minus(WEEK - 1, DateTimeUnit.DAY)
    val summary by rememberFlow<StatsSummary?>(null, env, today) { env.planning.stats.observeSummary(from, today) }
    val items by rememberFlow<List<Item>>(emptyList(), env) { env.planner.items.observeAll() }
    val s = summary ?: return
    SectionHeader("Minutes, last 7 days", inset = false)
    val days = (0 until WEEK).map { from.plus(it, DateTimeUnit.DAY) }
    val most = max(days.maxOf { s.minutesByDay[it] ?: 0L }, 1L)
    Row(Modifier.fillMaxWidth().height(BAR_AREA.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        days.forEach { d ->
            val m = s.minutesByDay[d] ?: 0L
            Column(
                Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = Dates.shortDate(d) + ": " + Format.minutes(m) },
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(if (m > 0) m.toString() else "", style = MaterialTheme.typography.labelSmall)
                Box(Modifier.fillMaxWidth().fillMaxHeight(max(m.toFloat() / most * BAR_FRACTION, MIN_BAR)).padding(vertical = 2.dp)) {
                    Surface(Modifier.fillMaxSize(), RoundedCornerShape(4.dp), MaterialTheme.colorScheme.primary) {}
                }
                Text(Dates.dayLetter(d.dayOfWeek), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    ItemMinutes(s.minutesByItem, items)
}

@Composable
private fun ItemMinutes(
    minutes: Map<String, Long>,
    items: List<Item>,
) {
    val titles = items.associate { it.id to it.title }
    val rows = minutes.filterValues { it > 0 }.toList().sortedByDescending { it.second }
    SectionHeader("Minutes by item, last 7 days", inset = false)
    if (rows.isEmpty()) {
        Text(
            "No time logged yet — start a timer on any item.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }
    rows.forEach { (id, m) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(titles[id] ?: "Deleted item", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(Format.minutes(m), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Streaks(env: AppEnv) {
    val streaks by rememberFlow<Map<String, Streak>>(emptyMap(), env) { env.planning.stats.observeStreaks() }
    val items by rememberFlow<List<Item>>(emptyList(), env) { env.planner.items.observeAll() }
    val titles = items.associate { it.id to it.title }
    SectionHeader("Streaks", inset = false)
    if (streaks.isEmpty()) {
        Text(
            "— Repeating items show their streaks here.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }
    streaks.entries.sortedByDescending { it.value.count }.forEach { (id, s) ->
        val unit = if (s.unit == StreakUnit.WEEKS) "week" else "day"
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(UiTags.stat("streak_$id"))) {
            Text(titles[id] ?: "", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${s.count} $unit" + (if (s.count == 1) "" else "s"), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Calendar(
    env: AppEnv,
    today: LocalDate,
) {
    var month by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf<LocalDate?>(null) }
    val shown = month ?: LocalDate(today.year, today.month, 1)
    val grid = Dates.monthGrid(shown)
    val first = grid.first().filterNotNull().first()
    val last = grid.last().filterNotNull().last()
    val byDay by rememberFlow<Map<LocalDate, Completion>>(emptyMap(), env, first, last) {
        env.planning.stats.observeCalendar(first, last)
    }
    SectionHeader(Dates.monthTitle(shown), inset = false) {
        Row {
            IconButton(onClick = { month = shown.minus(1, DateTimeUnit.MONTH) }) { Icon(PlannerIcons.chevronLeft, "Previous month") }
            IconButton(onClick = { month = shown.plus(1, DateTimeUnit.MONTH) }) { Icon(PlannerIcons.chevronRight, "Next month") }
        }
    }
    Row {
        DayOfWeek.entries.forEach {
            Text(
                Dates.dayLetter(it),
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
    grid.forEach { week ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            week.forEach { d -> CalendarCell(d, d == today, d?.let { byDay[it]?.percent }, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun CalendarCell(
    date: LocalDate?,
    isToday: Boolean,
    pct: Int?,
    modifier: Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val color = if (pct == null) Color.Transparent else primary.copy(alpha = pct * FILL / PERCENT + MIN_ALPHA)
    val shape = RoundedCornerShape(6.dp)
    val border = if (isToday) Modifier.border(2.dp, MaterialTheme.colorScheme.tertiary, shape) else Modifier
    if (date == null) {
        Box(modifier.aspectRatio(1f))
        return
    }
    val description = Dates.shortDate(date) + (if (isToday) " (today)" else "") + ": " + Format.percent(pct)
    Surface(modifier.aspectRatio(1f).then(border).semantics { contentDescription = description }, shape, color) {
        Box(contentAlignment = Alignment.Center) {
            Text(date.day.toString(), color = readableOn(color), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** The text colour (on-surface or surface) with the better contrast against [tint] drawn over the surface. */
@Composable
private fun readableOn(tint: Color): Color {
    val colors = MaterialTheme.colorScheme
    val background = tint.compositeOver(colors.surface).luminance()

    fun contrast(text: Color): Float {
        val l = text.luminance()
        return (max(l, background) + CONTRAST_OFFSET) / (min(l, background) + CONTRAST_OFFSET)
    }
    return if (contrast(colors.onSurface) >= contrast(colors.surface)) colors.onSurface else colors.surface
}
