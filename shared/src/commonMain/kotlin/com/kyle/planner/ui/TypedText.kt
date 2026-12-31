package com.kyle.planner.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.ui.model.AppEnv
import kotlinx.datetime.LocalDate

/** A name or notes typed on a repeating item whose question waits; it is not in the database until answered. */
internal data class TypedText(
    val target: SeriesTarget,
    val field: ItemText,
    val value: String,
) {
    fun isAbout(
        other: SeriesTarget,
        of: ItemText,
    ): Boolean = target.itemId == other.itemId && target.date == other.date && field == of

    private fun saved(): List<String> =
        listOf(target.itemId, target.title, target.date.toString(), target.onDay.toString(), field.name, value)

    companion object {
        private const val PARTS = 6
        private const val TITLE = 1
        private const val DATE = 2
        private const val ON_DAY = 3
        private const val FIELD = 4
        private const val VALUE = 5

        fun save(questions: List<TypedText>): List<String> = questions.flatMap { it.saved() }

        fun restore(saved: List<String>): List<TypedText> =
            saved.chunked(PARTS).map {
                val target = SeriesTarget(it.first(), it[TITLE], LocalDate.parse(it[DATE]), it[ON_DAY].toBoolean())
                TypedText(target, ItemText.valueOf(it[FIELD]), it[VALUE])
            }
    }
}

/** Asks which days a typed name or notes are for; [cancel] runs when the question is dropped. */
internal fun askText(
    env: AppEnv,
    actions: UiActions,
    typed: TypedText,
    cancel: () -> Unit,
) {
    val target = typed.target
    val value = typed.value
    val change = if (typed.field == ItemText.TITLE) SeriesValues(title = value) else SeriesValues(notes = value)
    val prompt =
        if (typed.field == ItemText.TITLE) {
            changePrompt(target, "Change name", "${target.title} → $value")
        } else {
            changePrompt(target, "Change notes", target.title)
        }
    askChange(env, actions, target, change, prompt, cancel = cancel, typed = typed)
}

/**
 * The screen's [UiActions]. A typed name or notes waiting for its days is saved with the screen's state, so that the
 * question comes back when the screen is made again (rotation, or Android ending the app in the background).
 */
@Composable
internal fun rememberUiActions(
    env: AppEnv,
    snackbar: SnackbarHostState,
): UiActions {
    val scope = rememberCoroutineScope()
    val saver =
        listSaver<UiActions, String>(
            save = { actions -> TypedText.save(actions.questions.mapNotNull { it.typed }) },
            restore = { saved ->
                UiActions(scope, snackbar).also { actions -> TypedText.restore(saved).forEach { askText(env, actions, it) {} } }
            },
        )
    return rememberSaveable(saver = saver) { UiActions(scope, snackbar) }
}
