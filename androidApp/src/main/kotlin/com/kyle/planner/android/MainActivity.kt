package com.kyle.planner.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Text
import com.kyle.planner.AppInfo

// PLACEHOLDER (T-019 WP1): WP3 restores the real MainActivity (Env + App()).
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { Text("${AppInfo.NAME} ${AppInfo.VERSION}") }
    }
}
