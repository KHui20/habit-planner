@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.jetbrains.skia.EncodedImageFormat
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Render smoke test: draws the whole [App] over a seeded in-memory database in an off-screen scene, taps each bottom
 * tab and writes a PNG per screen to `build/screenshots`. It proves every screen composes and draws; it does not
 * check what is on them (no Compose UI-test dependency in D8).
 */
class ScreenshotsTest {
    private val today = LocalDate(2026, 12, 24)

    private fun seed(env: AppEnv) =
        runBlocking {
            Commands.quickAdd(
                env,
                QuickAddDraft(
                    title = "Morning run",
                    kind = ItemKind.HABIT,
                    repeat = RepeatDraft(RepeatKind.DAILY),
                    start = "07:00",
                    minutes = "30",
                ),
                today,
            )
            val rent = Commands.quickAdd(env, QuickAddDraft(title = "Pay rent", start = "09:00", minutes = "60"), today)
            val mail = Commands.quickAdd(env, QuickAddDraft(title = "Email Sam", target = "15"), today)
            val parent = Commands.quickAdd(env, QuickAddDraft(title = "Test B"), today)
            val part = Commands.addSubtask(env, parent, "part 1")
            Commands.addSubtask(env, parent, "part 2")
            env.planning.backlog.addToDay(part.id, today)
            env.planning.days.setStatus(rent.id, today, com.kyle.planner.domain.OccurrenceStatus.DONE)
            env.planning.days.startTimer(mail.id, today)
            Commands.logTime(env, rent.id, today, 45)
            val project = Commands.createProject(env, "Research")
            val manuscript = QuickAddDraft(title = "Draft manuscript", projectId = project.id, priority = 3, placeOnDay = false)
            val draft = Commands.quickAdd(env, manuscript, today)
            Commands.addSubtask(env, draft, "Methods section")
            Commands.quickAdd(env, QuickAddDraft(title = "Renew passport", placeOnDay = false), today)
        }

    @Test
    fun everyTabDrawsAndIsSavedAsAPng() {
        val t = TestPlanner("shots")
        val env = AppEnv(t.planner)
        seed(env)
        val width = 480
        val height = 860
        val density = 2f
        val scene = ImageComposeScene(width * 2, height * 2, Density(density)) { App(darkTheme = false, createEnv = { env }) }
        val dir = Paths.get("build", "screenshots")
        Files.createDirectories(dir)
        var nanos = 0L

        fun settle() {
            repeat(SETTLE_FRAMES) {
                scene.render(nanos)
                nanos += FRAME_NANOS
                Thread.sleep(SETTLE_SLEEP_MS)
            }
        }

        fun tap(tab: Int) {
            val at = Offset((tab + 0.5f) * width * density / Tab.entries.size, (height - NAV_CENTER_DP) * density)
            scene.sendPointerEvent(PointerEventType.Press, at)
            scene.sendPointerEvent(PointerEventType.Release, at)
            settle()
        }

        fun save(name: String) {
            val bytes = scene.render(nanos).encodeToData(EncodedImageFormat.PNG)!!.bytes
            Files.write(dir.resolve("$name.png"), bytes)
            assertTrue(bytes.size > MIN_PNG_BYTES, "$name drew almost nothing (${bytes.size} bytes)")
        }
        settle()
        save("today")
        tap(1)
        save("plan")
        tap(2)
        save("stats")
        tap(3)
        save("settings")
        tap(0)
        scene.close()
    }

    private companion object {
        const val SETTLE_FRAMES = 40
        const val FRAME_NANOS = 16_000_000L
        const val SETTLE_SLEEP_MS = 40L
        const val NAV_CENTER_DP = 40f
        const val MIN_PNG_BYTES = 20_000
    }
}
