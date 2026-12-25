package com.kyle.planner.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogProperties
import com.kyle.planner.ui.model.DevicePrefs
import com.kyle.planner.ui.model.ExactAlarmAsk

/**
 * The one-time prompt of the first start on a phone that would deliver reminders late (D58). Part of the open app only,
 * so it is never over the splash, the upgrade or the "could not open" screen. Unanswered, it comes back after the
 * screen is rebuilt (rotation) or on the next start.
 */
@Composable
internal fun ExactAlarmPrompt(prefs: DevicePrefs) {
    var answered by remember(prefs) { mutableStateOf(prefs.exactAlarmsAsked) }
    if (answered) return
    val phone = reminderPlatform()
    val answer = {
        prefs.exactAlarmsAsked = true
        answered = true
    }
    when (ExactAlarmAsk.decide(answered, phone?.exactAlarmsBlocked)) {
        ExactAlarmAsk.ASK ->
            AlertDialog(
                // "back" is "Not now"; a stray tap beside the dialog is not an answer
                onDismissRequest = answer,
                properties = DialogProperties(dismissOnClickOutside = false),
                title = { Text("Reminders may be late") },
                text = {
                    Text(
                        "To ring on time, turn on “Alarms & reminders” for this app. " +
                            "You can also do this later under Settings › Reminders.",
                        Modifier.testTag(UiTags.EXACT_PROMPT),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            answer()
                            phone?.openExactAlarmSettings()
                        },
                        modifier = Modifier.testTag(UiTags.EXACT_PROMPT_OPEN),
                    ) { Text("Open settings") }
                },
                dismissButton = {
                    TextButton(onClick = answer, modifier = Modifier.testTag(UiTags.EXACT_PROMPT_LATER)) { Text("Not now") }
                },
            )
        ExactAlarmAsk.SETTLE -> LaunchedEffect(Unit) { answer() }
        ExactAlarmAsk.NOTHING -> Unit
    }
}
