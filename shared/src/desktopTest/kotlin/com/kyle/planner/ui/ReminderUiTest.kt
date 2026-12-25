@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.ReminderMessages
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WAIT_MS = 15_000L

/** A phone that answers the permission request with [allow]. */
private class FakePhone(
    var allow: Boolean = true,
    override var notificationsBlocked: Boolean = false,
    override var exactAlarmsBlocked: Boolean = false,
) : ReminderPlatform {
    val opened = mutableListOf<String>()
    var asked = 0

    override fun requestNotifications(onResult: (Boolean) -> Unit) {
        asked++
        onResult(allow)
    }

    override fun openNotificationSettings() {
        opened += "notifications"
    }

    override fun openExactAlarmSettings() {
        opened += "exact"
    }
}

private class ReminderScreen(
    val ui: ComposeUiTest,
    phone: ReminderPlatform?,
) {
    private val folder = Files.createTempDirectory("reminder-ui")
    private val ids = AtomicInteger()
    private val driver = JvmDriverFactory(folder.resolve("planner.db")).create()
    val env =
        AppEnv(Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "r-${ids.incrementAndGet()}" }), { TimeZone.UTC })
    val task = runBlocking { Commands.quickAdd(env, QuickAddDraft(title = "Call", start = "09:00"), THU) }

    init {
        ui.setContent {
            CompositionLocalProvider(LocalReminderPlatformOverride provides phone) { App(darkTheme = false) { env } }
        }
    }

    fun close() = driver.close()

    fun reminder() = runBlocking { env.planner.items.get(task.id) }?.reminderMinutesBefore

    private fun count(tag: String) = ui.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size

    fun await(tag: String) = ui.waitUntil("shown: $tag", WAIT_MS) { count(tag) > 0 }

    fun awaitText(text: String) =
        ui.waitUntil("shown: $text", WAIT_MS) {
            ui.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

    fun exists(tag: String) = count(tag) > 0

    fun tap(tag: String) {
        await(tag)
        val node = ui.onAllNodesWithTag(tag).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        ui.waitForIdle()
    }

    fun type(
        tag: String,
        text: String,
    ) {
        await(tag)
        val node = ui.onAllNodesWithTag(tag).onFirst()
        runCatching { node.performScrollTo() }
        node.performTextInput(text)
        ui.waitForIdle()
    }

    fun openReminder() {
        tap(RowTags.row(task.id))
        tap(UiTags.option("reminder"))
    }

    fun awaitReminder(minutes: Int?) = ui.waitUntil("reminder $minutes", WAIT_MS) { reminder() == minutes }
}

private fun onScreen(
    phone: ReminderPlatform?,
    body: ReminderScreen.() -> Unit,
) = runDesktopComposeUiTest(width = 420, height = 900) {
    val screen = ReminderScreen(this, phone)
    try {
        screen.body()
    } finally {
        screen.close()
    }
}

/** T-023 on screen: the setting on the item page, the permission on first use and the notes in Settings. */
class ReminderUiTest {
    @Test
    fun aReminderIsOffByDefaultAndCanBeSetChangedAndSwitchedOff() {
        val phone = FakePhone()
        onScreen(phone) {
            tap(RowTags.row(task.id))
            awaitText("Off")
            assertEquals(null, reminder())
            assertEquals(0, phone.asked, "nothing is asked before a reminder is switched on")

            tap(UiTags.option("reminder"))
            tap(UiTags.option("reminder_10"))
            awaitReminder(10)
            awaitText("10 min before")
            assertEquals(1, phone.asked)

            tap(UiTags.option("reminder"))
            tap(UiTags.option("reminder_0"))
            awaitReminder(0)
            awaitText("At start")

            tap(UiTags.option("reminder"))
            type(UiTags.REMINDER_MINUTES, "90")
            tap(UiTags.SAVE)
            awaitReminder(90)

            tap(UiTags.option("reminder"))
            tap(UiTags.option("reminder_off"))
            awaitReminder(null)
            assertEquals(3, phone.asked, "switching off asks for nothing")
        }
    }

    @Test
    fun aDeniedPermissionStillSavesAndSaysWhatToDo() =
        onScreen(FakePhone(allow = false)) {
            openReminder()
            tap(UiTags.option("reminder_5"))
            awaitReminder(5)
            awaitText(ReminderMessages.NOTIFICATIONS_OFF)
        }

    @Test
    fun settingsSaysWhenRemindersAreBlockedOrMayBeLate() {
        val phone = FakePhone(notificationsBlocked = true, exactAlarmsBlocked = true)
        onScreen(phone) {
            tap(UiTags.NAV_SETTINGS)
            awaitText("Reminders may arrive late")
            awaitText("Reminders cannot show")
            tap(UiTags.REMINDER_NOTIFICATIONS)
            tap(UiTags.REMINDER_EXACT)
            assertEquals(listOf("notifications", "exact"), phone.opened)
        }
    }

    @Test
    fun theDesktopHasTheSettingOnTheItemButNoRemindersSection() =
        onScreen(null) {
            openReminder()
            tap(UiTags.option("reminder_15"))
            awaitReminder(15)
            tap(UiTags.BACK)
            tap(UiTags.NAV_SETTINGS)
            await(UiTags.IMPORT)
            assertEquals(false, exists(UiTags.REMINDER_EXACT))
        }
}
