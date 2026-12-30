package com.kyle.planner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.planning.DayLine
import com.kyle.planner.ui.model.Dates
import kotlinx.datetime.LocalDate

/**
 * What a tap on a Missed task does: the list shows the task's day, and Back goes back to today's list from there (D68).
 * [onShow] puts a day in the list.
 */
@Composable
internal fun missedOpener(
    date: LocalDate,
    today: LocalDate,
    calendar: Boolean,
    onShow: (LocalDate) -> Unit,
): (LocalDate) -> Unit {
    var fromMissed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(date, today) { if (date == today) fromMissed = false }
    SystemBackHandler(fromMissed && !calendar && date != today) { onShow(today) }
    return { day ->
        onShow(day)
        fromMissed = true
    }
}

/** A task from an earlier day on today's list: a tap shows that day, the button brings it to today. */
@Composable
internal fun MissedRow(
    line: DayLine,
    today: LocalDate,
    onOpen: () -> Unit,
    onMove: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(RowTags.missed(line.item.id))
            .clickable(onClickLabel = "Show its day", onClick = onOpen)
            .padding(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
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
