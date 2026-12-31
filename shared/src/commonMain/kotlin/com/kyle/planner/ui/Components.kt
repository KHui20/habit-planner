@file:Suppress("MatchingDeclarationName")

package com.kyle.planner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyle.planner.ui.model.AppEnv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlin.time.Instant

/**
 * Runs UI actions off the composition: a refused action ([IllegalArgumentException] / [IllegalStateException] from the
 * planning layer) shows its message in the snackbar instead of crashing.
 */
class UiActions(
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
) {
    fun run(block: suspend () -> Unit) {
        scope.launch {
            val problem =
                try {
                    block()
                    null
                } catch (e: IllegalArgumentException) {
                    e.message
                } catch (e: IllegalStateException) {
                    e.message
                }
            if (problem != null) snackbar.showSnackbar(problem)
        }
    }

    /** "Which days?" questions that wait for an answer, first come first asked (D70). */
    internal val questions = mutableStateListOf<SeriesQuestion>()

    internal fun ask(question: SeriesQuestion) {
        questions += question
    }

    fun say(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    /** [message] instead of whatever is showing. */
    fun replace(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    /** [message] with an Undo button that runs [undo]; it replaces whatever is showing. */
    fun offerUndo(
        message: String,
        undo: suspend () -> Unit,
    ) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) run(undo)
        }
    }
}

val LocalActions = compositionLocalOf<UiActions> { error("UiActions not provided") }

/** Database flows are collected off the main thread. */
fun <T> offMain(flow: Flow<T>): Flow<T> = flow.flowOn(Dispatchers.Default)

/** Collects the flow built by [flow] (rebuilt when [keys] change) as state, starting at [initial]. */
@Composable
fun <T> rememberFlow(
    initial: T,
    vararg keys: Any?,
    flow: () -> Flow<T>,
): State<T> {
    val source = remember(*keys) { offMain(flow()) }
    return source.collectAsState(initial)
}

private const val TICK_MS = 1000L

/** The clock's now, refreshed every second while [ticking] (a running timer is on screen). */
@Composable
fun rememberNow(
    env: AppEnv,
    ticking: Boolean,
): State<Instant> {
    val now = remember { mutableStateOf(env.planner.dayClock.now()) }
    LaunchedEffect(ticking) {
        while (ticking) {
            delay(TICK_MS)
            now.value = env.planner.dayClock.now()
        }
    }
    return now
}

@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    inset: Boolean = true,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = if (inset) 16.dp else 0.dp, top = 16.dp, end = if (inset) 8.dp else 0.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        trailing()
    }
}

@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        action()
    }
}

@Composable
fun Badge(
    text: String,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
) {
    Surface(shape = RoundedCornerShape(6.dp), color = container) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
        )
    }
}

private const val PRIORITY_MEDIUM = 2
private const val PRIORITY_HIGH = 3

/** Badge colour of a priority: high is tertiary, medium primary, the rest neutral. */
@Composable
fun priorityColor(priority: Int): Color =
    when (priority) {
        PRIORITY_MEDIUM -> MaterialTheme.colorScheme.primaryContainer
        PRIORITY_HIGH -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
