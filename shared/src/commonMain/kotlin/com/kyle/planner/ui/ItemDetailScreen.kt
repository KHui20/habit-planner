@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.data.Writer
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.planning.Crumb
import com.kyle.planner.planning.ItemDetail
import com.kyle.planner.planning.Series
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Messages
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

private const val SAVE_DELAY_MS = 600L
private const val BOTTOM_SPACE = 32

/**
 * One item's page: breadcrumb, title and notes (saved as you type), "Add to <day>", properties, subtasks, time
 * and history. Leaves by itself when the item is gone (deleted here, from a page above or on another device).
 */
@Composable
fun ItemDetailScreen(
    env: AppEnv,
    ref: DetailRef,
    onBack: () -> Unit,
    onOpen: (String, LocalDate) -> Unit,
    onOpenProject: (String) -> Unit,
) {
    // Paired with the page it was read for: "not found" for this page is told apart from "still loading".
    val loaded by rememberFlow<Pair<DetailRef, ItemDetail?>?>(null, env, ref) {
        env.planning.backlog
            .observeItem(ref.itemId, ref.date)
            .map { ref to it }
    }
    val detail = loaded?.second
    var dialog by remember { mutableStateOf<DetailDialog?>(null) }
    // held by the page, not the dialog: the answer to the permission request arrives after the dialog has closed
    val phone = reminderPlatform()
    // The effect judges exactly the value it is keyed on. Reading the state inside it could mix a load that has just
    // arrived with an older "no item", and close a page whose item exists.
    val current = loaded
    LaunchedEffect(current) {
        if (current?.first == ref && current.second == null) onBack()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                // beside Back and three buttons the word has little room on a small screen: it grows to 1.3x at most
                title = {
                    Text(
                        if (detail?.item?.kind == ItemKind.HABIT) "Habit" else "Task",
                        maxLines = 1,
                        fontSize = cappedSize(MaterialTheme.typography.titleLarge.fontSize),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag(UiTags.BACK)) { Icon(PlannerIcons.back, "Back") }
                },
                actions = {
                    UndoRedoButtons()
                    val repeats = detail?.let { Series.repeatsOn(it.schedules, ref.date) } == true
                    DetailMenu(env, ref.itemId, repeats) { dialog = it }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )
        },
    ) { padding ->
        val d = detail ?: return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Breadcrumb(d.breadcrumb, onOpenProject) { onOpen(it, ref.date) }
            TextFields(env, d, ref.date)
            DayButtons(env, d, ref.date) { dialog = it }
            Properties(env, d, ref.date) { dialog = it }
            Subtasks(env, d, ref.date, { onOpen(it, ref.date) }) { dialog = it }
            TimeAndHistory(env, d, ref.date)
            Spacer(Modifier.height(BOTTOM_SPACE.dp))
        }
        dialog?.let { DetailDialogs(env, d, ref.date, it, phone) { dialog = null } }
    }
}

@Composable
private fun DetailMenu(
    env: AppEnv,
    itemId: String,
    repeats: Boolean,
    onDialog: (DetailDialog) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val actions = LocalActions.current
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(UiTags.DETAIL_MENU)) {
            Icon(PlannerIcons.more, "More actions")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Delete…") },
                onClick = {
                    open = false
                    if (repeats) {
                        onDialog(DetailDialog.DeleteRepeating)
                    } else {
                        actions.run { onDialog(DetailDialog.Delete(env.planner.items.descendantCount(itemId))) }
                    }
                },
                modifier = Modifier.testTag(UiTags.option("Delete…")),
            )
        }
    }
}

@Composable
private fun Breadcrumb(
    crumbs: List<Crumb>,
    onOpenProject: (String) -> Unit,
    onOpenItem: (String) -> Unit,
) {
    if (crumbs.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        crumbs.forEachIndexed { index, crumb ->
            if (index > 0) {
                Text("›", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val open = if (crumb.isProject) onOpenProject else onOpenItem
            TextButton(onClick = { open(crumb.id) }, modifier = Modifier.testTag(UiTags.crumb(crumb.id))) { Text(crumb.title) }
        }
    }
}

@Composable
private fun TextFields(
    env: AppEnv,
    d: ItemDetail,
    date: LocalDate,
) {
    val items = env.planner.items
    val id = d.item.id
    val writer = env.planner.writer
    val repeating = d.seriesTarget(date)
    // the page is reused from one item to the next: each item gets fields of its own
    key(id, date, repeating != null) {
        if (repeating != null) {
            AskField(env, repeating, ItemText.TITLE, d.shown.title)
            AskField(env, repeating, ItemText.NOTES, d.shown.notes)
        } else {
            AutoSaveField(writer, id, ItemText.TITLE, d.item.title, { items.get(id)?.title }) { text ->
                if (text.isNotBlank()) items.update(id) { it.copy(title = text.trim()) }
            }
            AutoSaveField(writer, id, ItemText.NOTES, d.item.notes, { items.get(id)?.notes }) { text ->
                items.update(id) { it.copy(notes = text) }
            }
        }
    }
}

/**
 * A text field that writes to the database 600 ms after the last key press, and when it leaves the screen or Undo is
 * asked for. The autosaves of one visit are one Undo step. After an Undo or Redo it shows what [read] finds.
 */
@Composable
private fun AutoSaveField(
    writer: Writer,
    itemId: String,
    field: ItemText,
    stored: String,
    read: suspend () -> String?,
    save: suspend (String) -> Unit,
) {
    val actions = LocalActions.current
    val pending = LocalPendingEdits.current
    val key = itemId + "_" + field.name
    var text by rememberSaveable(key) { mutableStateOf(stored) }
    // what was last handed to the database: later text that differs from it still has to be written
    var saved by rememberSaveable(key + "_saved") { mutableStateOf(stored) }
    val visit = remember(key) { Any() }
    // Fixed when the field is made for this item: text still unsaved must never go through another item's save.
    val saver = remember(key) { save }
    val flush: suspend () -> Unit =
        remember(key) {
            suspend {
                val typed = text
                val before = saved
                if (typed != before) {
                    // Noted before the write, and the write is not cancellable: a key press cancels the autosave that
                    // is under way, and what is typed back meanwhile must still count as a change.
                    saved = typed
                    var written = false
                    try {
                        withContext(NonCancellable) { writer.asOneStep(visit) { saver(typed) } }
                        written = true
                    } finally {
                        if (!written && saved == typed) saved = before
                    }
                }
            }
        }
    LaunchedEffect(key, text) {
        if (text != saved) {
            delay(SAVE_DELAY_MS)
            flush()
        }
    }
    val history by writer.history.state.collectAsState()
    var replays by remember(key) { mutableStateOf(writer.history.state.value.replays) }
    LaunchedEffect(key, history.replays) {
        if (history.replays != replays) {
            read()?.let {
                text = it
                saved = it
            }
            replays = history.replays
        }
    }
    DisposableEffect(key) {
        val remove = pending.add(flush)
        onDispose {
            remove()
            if (text != saved) actions.run { flush() }
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth().testTag(field.tag),
        label = { Text(field.label) },
        singleLine = field.single,
    )
}

@Composable
private fun DayButtons(
    env: AppEnv,
    d: ItemDetail,
    date: LocalDate,
    onDialog: (DetailDialog) -> Unit,
) {
    val actions = LocalActions.current
    val today by rememberFlow(date, env) { env.planning.days.observeTodayDate() }
    val title = Dates.dayTitle(date, today)
    val label = if (',' in title) title else title.lowercase()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                actions.run {
                    val added = env.planning.backlog.addToDay(d.item.id, date)
                    actions.say(Messages.added(added != null, date))
                }
            },
            modifier = Modifier.testTag(UiTags.addToday(d.item.id)),
        ) { Text("Add to $label") }
        OutlinedButton(onClick = { onDialog(DetailDialog.AddToDate) }) { Text("Add to date…") }
    }
}
