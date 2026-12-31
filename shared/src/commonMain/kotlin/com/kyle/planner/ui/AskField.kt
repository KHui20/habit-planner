package com.kyle.planner.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.autoSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import com.kyle.planner.ui.model.AppEnv

/** What is typed in a field, and the text it last agreed on: what differs from that has not been asked about. */
private class Typed(
    val text: MutableState<String>,
    val agreed: MutableState<String>,
) {
    /** The text to ask about, or null when there is nothing new; a blank name is never one. */
    fun unasked(
        field: ItemText,
        stored: String,
    ): String? {
        val value = if (field == ItemText.TITLE) text.value.trim() else text.value
        val blankName = field == ItemText.TITLE && value.isEmpty()
        if (text.value == agreed.value || value == stored || blankName) return null
        agreed.value = text.value
        return value
    }

    fun reset(stored: String) {
        text.value = stored
        agreed.value = stored
    }
}

/**
 * The name or notes of a repeating item: nothing is written while typing. Leaving the field or the page asks which
 * days the new text is for (D70), and Cancel puts the old text back.
 */
@Composable
internal fun AskField(
    env: AppEnv,
    target: SeriesTarget,
    field: ItemText,
    stored: String,
) {
    val focus = LocalFocusManager.current
    val key = target.itemId + "_" + field.name + "_" + target.date
    // saved as copies: what the screen that is being left does to these must not reach the saved state
    val text = rememberSaveable(key, stateSaver = autoSaver()) { mutableStateOf(stored) }
    val agreed = rememberSaveable(key + "_agreed", stateSaver = autoSaver()) { mutableStateOf(stored) }
    val typed = remember(key) { Typed(text, agreed) }
    var focused by remember(key) { mutableStateOf(false) }
    val ask = rememberQuestion(env, target, field, typed, stored)
    val waiting = LocalActions.current.questions.firstOrNull { it.typed?.isAbout(target, field) == true }
    // a question that came back with the screen has lost the field it was asked from
    SideEffect { waiting?.cancel = { typed.reset(stored) } }
    LaunchedEffect(key, stored) {
        if (text.value == agreed.value && waiting == null) typed.reset(stored)
    }
    OutlinedTextField(
        value = text.value,
        onValueChange = { text.value = it },
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(field.tag)
                .onFocusChanged {
                    if (focused && !it.isFocused) ask()
                    focused = it.isFocused
                },
        label = { Text(field.label) },
        singleLine = field.single,
        keyboardOptions = if (field.single) KeyboardOptions(imeAction = ImeAction.Done) else KeyboardOptions.Default,
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

/** Asks about what was typed, if anything; also run when the page is left and before Undo and Redo. */
@Composable
private fun rememberQuestion(
    env: AppEnv,
    target: SeriesTarget,
    field: ItemText,
    typed: Typed,
    stored: String,
): () -> Boolean {
    val actions = LocalActions.current
    val pending = LocalPendingEdits.current
    val current by rememberUpdatedState(stored)
    val about by rememberUpdatedState(target)
    val ask: () -> Boolean =
        remember(typed) {
            {
                val value = typed.unasked(field, current)
                if (value != null) {
                    askText(env, actions, TypedText(about, field, value)) { typed.reset(current) }
                }
                value != null
            }
        }
    DisposableEffect(typed) {
        val remove = pending.addQuestion(ask)
        onDispose {
            remove()
            ask()
        }
    }
    return ask
}
