package com.kyle.planner.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.kyle.planner.ui.App

/** The only activity: edge-to-edge, hosting the shared [App] over the process-wide [Env]. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val context = applicationContext
        setContent { App(createEnv = { Env.get(context) }) }
    }

    override fun onDestroy() {
        if (isFinishing) Env.closed()
        super.onDestroy()
    }

    /** Coming back may follow a change the app is not told of, such as exact alarms being allowed or withdrawn. */
    override fun onResume() {
        super.onResume()
        ReminderWork.refresh(applicationContext)
    }
}
