@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kyle.planner.data.TrashGroup
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import com.kyle.planner.planning.BacklogNode
import com.kyle.planner.planning.ProjectTree
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.DevicePrefs
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.PlanRow
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.datetime.LocalDate

private const val FAB_SPACE = 88
private const val INDENT = 20
private const val PLAN_TITLE = "Plan"
private const val NEW_PROJECT = "New project"

/** What the top bar holds besides its words: 48 dp buttons (Undo, Redo, Back), and its own and the text button's padding. */
private const val BAR_BUTTON = 48
private const val BAR_BUTTONS = 2
private const val BAR_BUTTONS_WITH_BACK = 3
private const val BAR_PADDING = 48

/**
 * The Plan tab: the project tree (an "Inbox" of unscheduled tasks first), then habits. Opened from an item's path it
 * starts scrolled to the project [focus] and has a back arrow ([onBack]).
 */
@Composable
fun PlanScreen(
    env: AppEnv,
    onOpenItem: (String, LocalDate) -> Unit,
    focus: String? = null,
    onBack: (() -> Unit)? = null,
) {
    val trees by rememberFlow<List<ProjectTree>?>(null, env) { env.planning.backlog.observeTree() }
    val loadedItems by rememberFlow<List<Item>?>(null, env) { env.planner.items.observeAll() }
    val schedules by rememberFlow<List<Schedule>>(emptyList(), env) { env.planner.schedules.observeAll() }
    val today by rememberFlow<LocalDate?>(null, env) { env.planning.days.observeTodayDate() }
    val trash by rememberTrash(env, LocalViewOptions.current.showDeleted)
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
    var dialog by remember { mutableStateOf<PlanDialog?>(null) }
    val folds = remember(env) { ProjectFolds(env.devicePrefs) }
    val actions = LocalActions.current
    val day = today ?: return
    // waited for, so that no row changes height after the list has scrolled to [focus]
    val items = loadedItems ?: return
    val habits = remember(items) { items.filter { it.kind == ItemKind.HABIT && it.parentId == null } }
    val host =
        PlanHost(env, actions, day, { onOpenItem(it, day) }) { action ->
            when (action) {
                is PlanAction.Toggle -> expanded = expanded.toggled(action.id)
                is PlanAction.Fold -> folds.toggle(action.projectId)
                is PlanAction.Subtask -> dialog = PlanDialog.AddSubtask(action.item)
                is PlanAction.ToDate -> dialog = PlanDialog.AddToDate(action.item)
                is PlanAction.NewTask -> {
                    // a task added to a folded list would be invisible
                    action.projectId?.let(folds::show)
                    dialog = PlanDialog.NewTask(action.projectId)
                }
                is PlanAction.EditProject -> dialog = PlanDialog.EditProject(action.project)
                is PlanAction.DeleteProject ->
                    actions.run { dialog = PlanDialog.DeleteProject(action.project, env.planner.projects.contents(action.project.id)) }
            }
        }
    Scaffold(
        topBar = { PlanTopBar(onBack) { dialog = PlanDialog.NewProject } },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = PlanDialog.NewTask(null) },
                icon = { Icon(PlannerIcons.add, null) },
                text = { Text("New task") },
                modifier = Modifier.testTag(UiTags.FAB),
            )
        },
    ) { padding ->
        val rowsOf = rowBuilder(items, schedules, day, expanded.toSet(), folds.hidden)
        trees?.let { loaded ->
            PlanList(host, loaded, habits, rowsOf, focus, trash, Modifier.padding(padding))
        }
    }
    dialog?.let { PlanDialogs(env, it, day, folds::show) { dialog = null } }
}

/** "New project" moves to a row of its own when beside the title it would squeeze it (small screen, large text). */
@Composable
private fun PlanTopBar(
    onBack: (() -> Unit)?,
    onNewProject: () -> Unit,
) {
    val newProject: @Composable () -> Unit = { TextButton(onClick = onNewProject) { Text(NEW_PROJECT) } }
    BoxWithConstraints {
        val measurer = rememberTextMeasurer()
        val typography = MaterialTheme.typography
        val words =
            measurer.measure(PLAN_TITLE, typography.titleLarge).size.width +
                measurer.measure(NEW_PROJECT, typography.labelLarge).size.width
        val buttons = if (onBack != null) BAR_BUTTONS_WITH_BACK else BAR_BUTTONS
        val oneRow = (BAR_PADDING + BAR_BUTTON * buttons).dp + with(LocalDensity.current) { words.toDp() } <= maxWidth
        Column {
            TopAppBar(
                title = { Text(PLAN_TITLE, maxLines = 1, softWrap = false) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack, modifier = Modifier.testTag(UiTags.BACK)) { Icon(PlannerIcons.back, "Back") }
                    }
                },
                actions = {
                    UndoRedoButtons()
                    if (oneRow) newProject()
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )
            if (!oneRow) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { newProject() }
        }
    }
}

/** Which projects' task lists are folded away on this device; saved as soon as it changes. */
private class ProjectFolds(
    private val prefs: DevicePrefs,
) {
    var hidden by mutableStateOf(prefs.hiddenProjects)
        private set

    fun toggle(projectId: String) = set(if (projectId in hidden) hidden - projectId else hidden + projectId)

    fun show(projectId: String) {
        if (projectId in hidden) set(hidden - projectId)
    }

    private fun set(ids: Set<String>) {
        hidden = ids
        prefs.hiddenProjects = ids
    }
}

/** The scrolling list: the Inbox, the projects (which can be dragged into another order), then the habits. */
@Composable
private fun PlanList(
    host: PlanHost,
    trees: List<ProjectTree>,
    habits: List<Item>,
    rowsOf: (List<ProjectTree>, List<Item>) -> List<PlanRow>,
    focus: String?,
    trash: List<TrashGroup>,
    modifier: Modifier,
) {
    val scroll = rememberScrollState()
    var viewport by remember { mutableStateOf(0f..0f) }
    val focusModifier = scrollToTop(scroll, focus) { viewport.takeIf { it.start < it.endInclusive }?.start }
    val projects = trees.filter { it.project != null }
    Column(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { viewport = it.boundsInWindow().let { b -> b.top..b.bottom } }
            .verticalScroll(scroll),
    ) {
        PlanRows(host, rowsOf(trees.filter { it.project == null }, emptyList()))
        ReorderableColumn(
            projects,
            { it.project?.id.orEmpty() },
            { from, to ->
                val id = projects[from].project?.id.orEmpty()
                host.actions.run { Commands.moveProject(host.env, id, to) }
            },
            DragScroll(scroll) { viewport },
        ) { tree, handle ->
            // opaque, so a dragged project covers what it passes over
            val focused = if (tree.project?.id == focus) focusModifier else Modifier
            Column(focused.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                PlanRows(host, rowsOf(listOf(tree), emptyList()), handle)
            }
        }
        PlanRows(host, rowsOf(emptyList(), habits))
        PlanTrash(host, trash)
        Spacer(Modifier.height(FAB_SPACE.dp))
    }
}

@Composable
private fun PlanRows(
    host: PlanHost,
    rows: List<PlanRow>,
    handle: Modifier = Modifier,
) {
    rows.forEach { row ->
        key(row.key) {
            when (row) {
                is PlanRow.Header -> ProjectHeader(host, row, handle)
                is PlanRow.Node -> NodeRow(host, row, row.node)
                PlanRow.HabitsHeader -> SectionHeader("Habits", inset = false)
                is PlanRow.Habit -> HabitRow(row.item, row.repeat) { host.open(row.item.id) }
            }
        }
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
    onAddedTo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    when (dialog) {
        is PlanDialog.EditProject -> EditProjectDialog(env, dialog.project, onDismiss)
        is PlanDialog.DeleteProject -> DeleteProjectDialog(env, dialog, onDismiss)
        PlanDialog.NewProject ->
            TextPromptDialog(PromptSpec("New project", "Name"), { name -> actions.run { Commands.createProject(env, name) } }, onDismiss)
        is PlanDialog.NewTask -> {
            val projects by rememberFlow<List<Project>>(emptyList(), env) { env.planner.projects.observeAll() }
            QuickAddDialog(
                "New task",
                QuickAddDraft(projectId = dialog.projectId, placeOnDay = false),
                projects,
                { draft ->
                    // the project picked in the dialog may be folded away too
                    draft.projectId?.let(onAddedTo)
                    actions.run { Commands.quickAdd(env, draft, today) }
                },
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
