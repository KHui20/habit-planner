@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import com.kyle.planner.planning.BacklogNode
import com.kyle.planner.planning.ProjectTree
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.PlanRow
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.planRows
import kotlinx.datetime.LocalDate

private const val FAB_SPACE = 88
private const val INDENT = 20

/** The Plan tab: the project tree (an "Inbox" of unscheduled tasks first), then habits. */
@Composable
fun PlanScreen(
    env: AppEnv,
    onOpenItem: (String, LocalDate) -> Unit,
) {
    val trees by rememberFlow<List<ProjectTree>?>(null, env) { env.planning.backlog.observeTree() }
    val items by rememberFlow<List<Item>>(emptyList(), env) { env.planner.items.observeAll() }
    val schedules by rememberFlow<List<Schedule>>(emptyList(), env) { env.planner.schedules.observeAll() }
    val today by rememberFlow<LocalDate?>(null, env) { env.planning.days.observeTodayDate() }
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
    var dialog by remember { mutableStateOf<PlanDialog?>(null) }
    val actions = LocalActions.current
    val day = today ?: return
    val habits = remember(items) { items.filter { it.kind == ItemKind.HABIT && it.parentId == null } }
    val host =
        PlanHost(env, actions, day, { onOpenItem(it, day) }) { action ->
            when (action) {
                is PlanAction.Toggle -> expanded = if (action.id in expanded) expanded - action.id else expanded + action.id
                is PlanAction.Subtask -> dialog = PlanDialog.AddSubtask(action.item)
                is PlanAction.ToDate -> dialog = PlanDialog.AddToDate(action.item)
                is PlanAction.NewTask -> dialog = PlanDialog.NewTask(action.projectId)
            }
        }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Plan") },
                actions = { TextButton(onClick = { dialog = PlanDialog.NewProject }) { Text("New project") } },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = PlanDialog.NewTask(null) },
                icon = { Icon(PlannerIcons.add, null) },
                text = { Text("New task") },
                modifier = Modifier.testTag(UiTags.FAB),
            )
        },
    ) { padding ->
        val rules = schedules.filter { it.endDate == null || it.endDate >= day }.associate { it.itemId to it.rule }
        val titles = items.associate { it.id to it.title }
        val rows =
            trees?.let { planRows(it, habits, expanded.toSet(), { h -> Format.repeat(rules[h.id]) }) { id -> titles[id] } }
        if (rows != null) {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(rows, key = { it.key }) { row -> PlanRowView(host, row) }
                item { Spacer(Modifier.height(FAB_SPACE.dp)) }
            }
        }
    }
    dialog?.let { PlanDialogs(env, it, day) { dialog = null } }
}

@Composable
private fun PlanRowView(
    host: PlanHost,
    row: PlanRow,
) {
    when (row) {
        is PlanRow.Header -> ProjectHeader(row.project, row.empty) { host.act(PlanAction.NewTask(row.project?.id)) }
        is PlanRow.Node -> NodeRow(host, row, row.node)
        PlanRow.HabitsHeader -> SectionHeader("Habits", inset = false)
        is PlanRow.Habit -> HabitRow(row.item, row.repeat) { host.open(row.item.id) }
    }
}

@Composable
private fun ProjectHeader(
    project: Project?,
    empty: Boolean,
    onAdd: () -> Unit,
) {
    SectionHeader(project?.name ?: "Inbox", inset = true) {
        TextButton(onClick = onAdd, modifier = Modifier.testTag(UiTags.option("add_task_" + (project?.id ?: "inbox")))) {
            Text("+ Task")
        }
    }
    if (empty) {
        Text(
            if (project == null) "No unscheduled tasks. New tasks without a day land here." else "No unscheduled tasks",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun NodeRow(
    host: PlanHost,
    row: PlanRow.Node,
    node: BacklogNode,
) {
    val item = node.item
    val colors = MaterialTheme.colorScheme
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .testTag(UiTags.node(item.id))
                .clickable(onClickLabel = "Open details") { host.open(item.id) }
                .padding(start = (row.depth * INDENT).dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (node.children.isNotEmpty()) {
                    IconButton(
                        onClick = { host.act(PlanAction.Toggle(item.id)) },
                        modifier = Modifier.testTag(UiTags.toggle(item.id)),
                    ) {
                        Icon(
                            if (row.expanded) PlannerIcons.expandLess else PlannerIcons.expandMore,
                            if (row.expanded) "Hide subtasks" else "Show subtasks",
                        )
                    }
                }
            }
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    item.title,
                    color = if (node.done) colors.onSurfaceVariant else colors.onSurface,
                    textDecoration = if (node.done) TextDecoration.LineThrough else null,
                    style = MaterialTheme.typography.bodyLarge,
                )
                row.parentTitle?.let {
                    Text("in $it", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                NodeBadges(node)
            }
            TextButton(onClick = { host.actions.run { addToday(host, item) } }, modifier = Modifier.testTag(UiTags.addToday(item.id))) {
                Text("Today")
            }
            NodeMenu(host, item)
        }
        HorizontalDivider(Modifier.padding(start = (row.depth * INDENT + 48).dp))
    }
}

private suspend fun addToday(
    host: PlanHost,
    item: Item,
) {
    val added =
        host.env.planning.backlog
            .addToDay(item.id, host.today)
    host.actions.say(if (added != null) "“${item.title}” added to today" else "Already on today")
}

@Composable
private fun NodeBadges(node: BacklogNode) {
    val item = node.item
    val labels =
        listOfNotNull<Pair<String, Color>>(
            Format.priority(item.priority)?.let { it to priorityColor(item.priority) },
            item.dueDate?.let { "Due " + Dates.shortDate(it) to MaterialTheme.colorScheme.surfaceVariant },
            Format.progress(node.progress)?.let { it to MaterialTheme.colorScheme.surfaceVariant },
        )
    if (labels.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEach { (text, color) -> Badge(text, color) }
    }
}

@Composable
private fun NodeMenu(
    host: PlanHost,
    item: Item,
) {
    var open by remember { mutableStateOf(false) }

    @Composable
    fun entry(
        label: String,
        action: () -> Unit,
    ) {
        DropdownMenuItem(
            text = { Text(label) },
            onClick = {
                open = false
                action()
            },
            modifier = Modifier.testTag(UiTags.option(label)),
        )
    }
    Box {
        IconButton(onClick = { open = true }) { Icon(PlannerIcons.more, "More actions for ${item.title}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entry("Add to date…") { host.act(PlanAction.ToDate(item)) }
            entry("Add subtask…") { host.act(PlanAction.Subtask(item)) }
            PRIORITIES.filter { it != item.priority }.forEach { p ->
                entry("Priority: " + (Format.priority(p) ?: "None")) {
                    host.actions.run {
                        host.env.planner.items
                            .update(item.id) { it.copy(priority = p) }
                    }
                }
            }
        }
    }
}

private val PRIORITIES = listOf(0, 1, 2, 3)

@Composable
private fun HabitRow(
    item: Item,
    repeat: String,
    onOpen: () -> Unit,
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Open details", onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(item.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Badge(repeat)
        }
        HorizontalDivider(Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun PlanDialogs(
    env: AppEnv,
    dialog: PlanDialog,
    today: LocalDate,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    when (dialog) {
        PlanDialog.NewProject ->
            TextPromptDialog(PromptSpec("New project", "Name"), { name -> actions.run { Commands.createProject(env, name) } }, onDismiss)
        is PlanDialog.NewTask -> {
            val projects by rememberFlow<List<Project>>(emptyList(), env) { env.planner.projects.observeAll() }
            QuickAddDialog(
                "New task",
                QuickAddDraft(projectId = dialog.projectId, placeOnDay = false),
                projects,
                { draft -> actions.run { Commands.quickAdd(env, draft, today) } },
                onDismiss,
            )
        }
        is PlanDialog.AddSubtask ->
            TextPromptDialog(
                PromptSpec.subtask(dialog.parent.title),
                { title -> actions.run { Commands.addSubtask(env, dialog.parent, title) } },
                onDismiss,
            )
        is PlanDialog.AddToDate ->
            DatePickDialog(today, { date ->
                actions.run {
                    val added = env.planning.backlog.addToDay(dialog.item.id, date)
                    actions.say(Messages.added(added != null, date))
                }
            }, onDismiss)
    }
}
