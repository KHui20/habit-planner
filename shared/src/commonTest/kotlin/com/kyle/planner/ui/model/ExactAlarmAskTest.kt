package com.kyle.planner.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** T-023, D58: when the one-time "Alarms & reminders" prompt shows. */
class ExactAlarmAskTest {
    @Test
    fun onlyAnUnansweredPhoneThatBlocksExactAlarmsIsAsked() {
        assertEquals(ExactAlarmAsk.ASK, ExactAlarmAsk.decide(answered = false, exactAlarmsBlocked = true))
        assertEquals(ExactAlarmAsk.SETTLE, ExactAlarmAsk.decide(answered = false, exactAlarmsBlocked = false))
        assertEquals(ExactAlarmAsk.NOTHING, ExactAlarmAsk.decide(answered = false, exactAlarmsBlocked = null))
        for (blocked in listOf(true, false, null)) {
            assertEquals(ExactAlarmAsk.NOTHING, ExactAlarmAsk.decide(answered = true, exactAlarmsBlocked = blocked))
        }
    }
}
