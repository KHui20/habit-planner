package com.kyle.planner.desktop

import androidx.compose.material3.Text
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.kyle.planner.AppInfo

// PLACEHOLDER (T-019 WP1): WP3 restores the real desktop entry point.
fun main() =
    application {
        Window(onCloseRequest = ::exitApplication, title = AppInfo.NAME) {
            Text("${AppInfo.NAME} ${AppInfo.VERSION}")
        }
    }
