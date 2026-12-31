package com.kyle.planner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyle.planner.planning.SeriesScope
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.TrashMessages
import kotlinx.datetime.LocalDate

private const val TARGET = 48
private const val TITLE_LINES = 2

internal val SeriesScope.label: String
    get() =
        when (this) {
            SeriesScope.THIS_ONE -> "This one"
            SeriesScope.THIS_AND_FOLLOWING -> "This and following"
            SeriesScope.ALL -> "All in series"
        }

/** One row of [WhichDaysDialog]: a choice and what it means here. */
internal data class DayChoice(
    val scope: SeriesScope,
    val detail: String,
)

/** What a [WhichDaysDialog] says; the first of [choices] is selected when it opens. */
internal data class WhichDaysPrompt(
    val title: String,
    val subtitle: String,
    val choices: List<DayChoice>,
    val confirm: String,
    val footer: String? = null,
)

/**
 * Which days of a repeating item something is about: one radio row per choice, then Cancel or [prompt]'s confirm.
 * It does not close itself.
 */
@Composable
internal fun WhichDaysDialog(
    prompt: WhichDaysPrompt,
    onConfirm: (SeriesScope) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf(prompt.choices.first().scope) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(prompt.title, maxLines = TITLE_LINES, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(prompt.subtitle, Modifier.padding(bottom = 8.dp))
                prompt.choices.forEach { choice -> ChoiceRow(choice, choice.scope == chosen) { chosen = choice.scope } }
                prompt.footer?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(chosen) }) { Text(prompt.confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ChoiceRow(
    choice: DayChoice,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TARGET.dp)
            .testTag(UiTags.option(choice.scope.label))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(choice.scope.label, style = MaterialTheme.typography.bodyLarge)
            Text(choice.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * A change to a repeating item that waits for its days: [apply] does it, [cancel] puts back what was typed. [typed]
 * is set for a typed name or notes, the questions that outlive the screen (see [rememberUiActions]).
 */
internal class SeriesQuestion(
    val prompt: WhichDaysPrompt,
    val apply: suspend (SeriesScope) -> Unit,
    var cancel: () -> Unit = {},
    val typed: TypedText? = null,
)

/** The question first in line, over whatever screen is showing. */
@Composable
internal fun SeriesQuestions(actions: UiActions) {
    val question = actions.questions.firstOrNull() ?: return
    key(question) {
        WhichDaysDialog(question.prompt, { scope ->
            actions.questions.remove(question)
            actions.run { question.apply(scope) }
        }) {
            actions.questions.remove(question)
            question.cancel()
        }
    }
}

/** "Delete…" on a repeating item from the day [date]: asks which days, and deletes them. */
@Composable
internal fun SeriesDeleteDialog(
    env: AppEnv,
    itemId: String,
    title: String,
    date: LocalDate,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    val prompt by produceState<WhichDaysPrompt?>(null, itemId, date) { value = deletePrompt(env, itemId, title, date) }
    prompt?.let { shown ->
        WhichDaysDialog(shown, { scope ->
            onDismiss()
            actions.run {
                val done =
                    when (scope) {
                        SeriesScope.THIS_ONE -> env.planning.series.removeOne(itemId, date)
                        SeriesScope.THIS_AND_FOLLOWING -> env.planning.series.removeFollowing(itemId, date)
                        SeriesScope.ALL -> {
                            env.planner.items.delete(itemId)
                            true
                        }
                    }
                if (!done) actions.say(TrashMessages.NOTHING_THERE)
            }
        }, onDismiss)
    }
}

private suspend fun deletePrompt(
    env: AppEnv,
    itemId: String,
    title: String,
    date: LocalDate,
): WhichDaysPrompt {
    val series = env.planning.series
    val details =
        mapOf(
            SeriesScope.THIS_ONE to TrashMessages.onlyThisOne(date),
            SeriesScope.THIS_AND_FOLLOWING to TrashMessages.thisAndFollowing(date, series.tickedFrom(itemId, date)),
            SeriesScope.ALL to TrashMessages.wholeSeries(env.planner.items.descendantCount(itemId)),
        )
    return WhichDaysPrompt(
        title = "Delete “$title”?",
        subtitle = TrashMessages.repeats(series.ruleOn(itemId, date)),
        choices = SeriesScope.entries.map { DayChoice(it, details.getValue(it)) },
        confirm = "Delete",
        footer = "Logged time stays in Stats.",
    )
}
