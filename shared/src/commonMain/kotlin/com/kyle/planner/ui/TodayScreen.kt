@file:OptIn(ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.planning.DayLine
import com.kyle.planner.planning.DayPlan
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import com.kyle.planner.ui.model.nestUnderParents
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private const val FAB_CLEARANCE = 96
private const val LONG_DATE_MAX_SCALE = 1.3f

/** Saves a nullable [LocalDate] across configuration changes as ISO text ("" for none). */
val LocalDateSaver: Saver<LocalDate?, String> =
    Saver(
        save = { it?.toString() ?: "" },
        restore = { if (it.isEmpty()) null else LocalDate.parse(it) },
    )

/**
 * The Today tab: the shown day starts at today and follows the logical day when it rolls over (unless the user
 * paged to another date).
 */
@Composable
fun TodayScreen(
    env: AppEnv,
    onOpenItem: (String, LocalDate) -> Unit,
) {
    val today by rememberFlow<LocalDate?>(null, env) { env.planning.days.observeTodayDate() }
    var shown by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf<LocalDate?>(null) }
    var followed by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(today) {
        val now = today ?: return@LaunchedEffect
        if (shown == null || shown == followed) shown = now
        followed = now
    }
    var dialog by remember { mutableStateOf<TodayDialog?>(null) }
    var mode by rememberSaveable { mutableStateOf(TodayMode.LIST) }
    var view by rememberSaveable { mutableStateOf(CalendarView.MONTH) }
    // the calendar has its own selected day, so that browsing it leaves the list where it was
    var picked by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf<LocalDate?>(null) }
    val date = shown
    val current = today
    if (date == null || current == null) return
    val host = DayHost(env, LocalActions.current, current, onOpenItem) { dialog = it }
    val calendarDate = picked ?: date
    val calendar = mode == TodayMode.CALENDAR
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val layout = if (calendar) CalendarLayout.of(maxWidth, maxHeight) else CalendarLayout.TALL
        val modeSwitch: @Composable (Modifier) -> Unit = { modifier ->
            // the top bar of the Today tab, list and calendar alike
            Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                val grow = Modifier.weight(1f)
                Switcher(TodayMode.entries, mode, { it.label }, { it.tag }, grow, layout.switchMargin, layout.switchPadding) {
                    if (it == TodayMode.CALENDAR && mode != it) picked = date
                    mode = it
                }
                UndoRedoButtons(compact = layout.short)
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (!layout.short) modeSwitch(Modifier.fillMaxWidth())
            if (calendar) {
                val frame = CalendarFrame(layout, modeSwitch, calendarDayBar(host, calendarDate) { picked = it })
                CalendarPane(host, view, calendarDate, { view = it }, { picked = it }, dialog != null, frame)
            } else {
                DayScaffold(host, date, { shown = it }) { dialog = it }
            }
        }
    }
    val day = if (calendar) calendarDate else date
    ShownDialog(host, day, dialog, { if (calendar) picked = it else shown = it }) { dialog = null }
}

@Composable
private fun ShownDialog(
    host: DayHost,
    date: LocalDate,
    dialog: TodayDialog?,
    onShow: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    when (dialog) {
        null -> Unit
        is TodayDialog.MoveTo, is TodayDialog.EditTime, is TodayDialog.CopyTo, is TodayDialog.LogTime ->
            LineDialogs(host, dialog, onDismiss)
        is TodayDialog.Hidden -> HiddenLineDialog(host, dialog.line, onDismiss)
        else -> DayDialogs(host, date, dialog, onShow, onDismiss)
    }
}

@Composable
internal fun DayScaffold(
    host: DayHost,
    date: LocalDate,
    onShow: (LocalDate) -> Unit,
    bar: Boolean = true,
    onDialog: (TodayDialog) -> Unit,
) {
    val env = host.env
    val plan by rememberFlow<DayPlan?>(null, date) { env.planning.days.observeDay(date) }
    val anyItems by rememberFlow<List<com.kyle.planner.domain.Item>?>(null, env) { env.planner.items.observeAll() }
    val options = LocalViewOptions.current
    val deleted by rememberDeletedLines(env, date, options.showDeleted)
    Scaffold(
        topBar = {
            if (bar) {
                TopAppBar(
                    title = { DayTitle(date, host.today, onShow) { onDialog(TodayDialog.PickDay) } },
                    actions = { DayMenu(date, host.today, onShow, onDialog) },
                    windowInsets = WindowInsets(0, 0, 0, 0),
                )
            }
        },
        // without a bar the insets would be added a second time; the app has already made room for them
        contentWindowInsets = if (bar) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { onDialog(TodayDialog.QuickAdd(QuickAddDraft())) },
                modifier = Modifier.testTag(UiTags.FAB),
            ) { Icon(PlannerIcons.add, "Add task or habit") }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            // "Moved to" lines are left out unless "Show moved" is on (D25)
            val shownPlan = plan?.let { if (options.showMoved) it else it.withoutMoved() }
            if (shownPlan != null) {
                CascadeRow(shownPlan.cascadeTimes) { on ->
                    host.actions.run { env.planning.timeline.setCascade(date, on) }
                }
                if (shownPlan.isEmpty) {
                    if (anyItems?.isEmpty() == true) {
                        FirstLaunchHint {
                            onDialog(TodayDialog.QuickAdd(QuickAddDraft(kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY))))
                        }
                    } else {
                        EmptyState(
                            "Nothing planned",
                            "Tap + to add a task or habit, or add one from your Plan.",
                            Modifier.testTag(UiTags.EMPTY),
                        )
                    }
                } else {
                    DayContent(host, shownPlan)
                }
                DeletedSection(host, deleted)
                Spacer(Modifier.height(FAB_CLEARANCE.dp))
            }
        }
    }
}

@Composable
internal fun DayTitle(
    date: LocalDate,
    today: LocalDate,
    onShow: (LocalDate) -> Unit,
    short: Boolean = false,
    onPick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onShow(date.minus(1, DateTimeUnit.DAY)) }, modifier = Modifier.testTag(UiTags.DAY_PREV)) {
            Icon(PlannerIcons.chevronLeft, "Previous day")
        }
        val pick = Modifier.weight(1f).clickable(onClickLabel = "Pick a date", onClick = onPick)
        val title = MaterialTheme.typography.titleLarge
        // a short screen has room for one line only, and the text must not push its row taller
        val shortTitle = title.copy(fontSize = cappedSize(title.fontSize), lineHeight = TextUnit.Unspecified)
        Column(if (short) pick.heightIn(min = TAP.dp) else pick.padding(vertical = 4.dp), verticalArrangement = Arrangement.Center) {
            Text(
                Dates.dayTitle(date, today),
                modifier = Modifier.testTag(UiTags.DAY_TITLE),
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                style = if (short) shortTitle else title,
            )
            if (!short) {
                Text(
                    if (LocalDensity.current.fontScale > LONG_DATE_MAX_SCALE) Dates.shortDate(date) else Dates.longDate(date),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        IconButton(onClick = { onShow(date.plus(1, DateTimeUnit.DAY)) }, modifier = Modifier.testTag(UiTags.DAY_NEXT)) {
            Icon(PlannerIcons.chevronRight, "Next day")
        }
    }
}

@Composable
internal fun DayMenu(
    date: LocalDate,
    today: LocalDate,
    onShow: (LocalDate) -> Unit,
    onDialog: (TodayDialog) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    if (date != today) TextButton(onClick = { onShow(today) }) { Text("Today") }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(UiTags.DAY_MENU)) {
            Icon(PlannerIcons.more, "Day actions")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Copy day to…") },
                onClick = {
                    open = false
                    onDialog(TodayDialog.CopyDay)
                },
            )
            DropdownMenuItem(
                text = { Text("Copy week to…") },
                onClick = {
                    open = false
                    onDialog(TodayDialog.CopyWeek)
                },
            )
        }
    }
}

@Composable
private fun CascadeRow(
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Cascade times", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Changing a time shifts the items after it",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.testTag(UiTags.CASCADE))
    }
}

@Composable
private fun FirstLaunchHint(onAdd: () -> Unit) {
    EmptyState(
        "Add your first habit",
        "Habits repeat on the days you choose. Tasks are one-offs, or wait in your Plan until you schedule them.",
        Modifier.testTag(UiTags.FIRST_HINT),
    ) { Button(onClick = onAdd) { Text("Add a habit") } }
}

@Composable
private fun DayContent(
    host: DayHost,
    plan: DayPlan,
) {
    val running = plan.lines.any { it.timer.running }
    val now by rememberNow(host.env, running)
    val move = { line: DayLine, to: Int ->
        host.actions.run {
            host.env.planning.timeline
                .moveTo(line.item.id, plan.date, to)
        }
    }
    if (plan.timed.isNotEmpty()) {
        SectionHeader("Schedule", inset = false)
        ReorderableColumn(plan.timed, { it.item.id }, { from, to ->
            // the timeline counts places without the moved-away lines
            val others = plan.timed.filterIndexed { i, _ -> i != from }
            move(plan.timed[from], others.take(to).count { !it.readOnly })
        }) { line, handle ->
            DayRow(host, line, 0, now, handle)
        }
    }
    if (plan.untimed.isNotEmpty()) {
        SectionHeader("Checklist", inset = false)
        val nested = nestUnderParents(plan.untimed)
        ReorderableColumn(nested, { it.first.item.id }, { from, to ->
            val target = nested[to].first.item.id
            move(nested[from].first, plan.untimed.takeWhile { it.item.id != target }.count { !it.readOnly })
        }) { (line, depth), handle ->
            DayRow(host, line, depth, now, handle)
        }
    }
    if (plan.missed.isNotEmpty()) {
        SectionHeader("Missed", inset = false)
        plan.missed.forEach { line ->
            MissedRow(line, plan.today) {
                host.actions.run {
                    host.env.planning.days
                        .moveToDate(line.item.id, line.occurrence.date, plan.today)
                }
            }
        }
    }
}

private fun DayPlan.withoutMoved(): DayPlan = copy(timed = timed.filterNot { it.readOnly }, untimed = untimed.filterNot { it.readOnly })

@Composable
private fun MissedRow(
    line: DayLine,
    today: LocalDate,
    onMove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(line.item.title, style = MaterialTheme.typography.bodyLarge)
            Text(
                "From " + Dates.dayTitle(line.occurrence.date, today),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        TextButton(onClick = onMove, modifier = Modifier.testTag(RowTags.missedMove(line.item.id))) { Text("Move to today") }
    }
    HorizontalDivider()
}
