package com.kyle.planner.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.kyle.planner.AppInfo
import com.kyle.planner.data.DesktopPaths
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.domain.time.SystemTimeZoneProvider
import com.kyle.planner.ui.App
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.FileDevicePrefs
import kotlin.time.Clock

private const val WINDOW_WIDTH = 480
private const val WINDOW_HEIGHT = 860

/** The desktop entry point: one window running the shared [App] over a database file in the user's app-data directory. */
fun main() =
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = AppInfo.NAME,
            state = rememberWindowState(size = DpSize(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)),
        ) {
            App(createEnv = {
                val database = DesktopPaths.databaseFile()
                val driver = JvmDriverFactory(database).create()
                AppEnv(
                    Planner(driver, Clock.System, SystemTimeZoneProvider),
                    devicePrefs = FileDevicePrefs(database.resolveSibling(FileDevicePrefs.FILE_NAME)),
                )
            })
        }
    }
