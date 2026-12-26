package com.kyle.planner.android

import android.content.Context
import com.kyle.planner.ui.model.AppEnv
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Keeps the alarms and the notifications on screen in step with the database. A failure is never logged (user content)
 * and never crashes the app.
 */
object ReminderWork {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Reschedules now and after every change, for as long as the process lives. */
    fun follow(
        context: Context,
        env: AppEnv,
    ) {
        scope.launch {
            quietly {
                env.planning.reminders
                    .observeChanges()
                    .collect { reschedule(context, env) }
            }
        }
    }

    /** Reschedules once, unless the database is not ready for it. */
    fun refresh(context: Context) {
        scope.launch { quietly { Env.getIfCurrent(context)?.let { reschedule(context, it) } } }
    }

    suspend fun reschedule(
        context: Context,
        env: AppEnv,
    ) {
        quietly {
            val alarms = AndroidAlarms(context)
            env.planning.reminders.reschedule(alarms, alarms)
        }
        // a line ticked, skipped, moved or deleted takes its notification with it (D61)
        quietly { env.planning.reminders.dismissOutdated(ReminderNotifications.shown(context)) }
    }

    /**
     * Runs [block] and drops what it throws: the next change, start, alarm or top-up schedules again, and the app shows
     * a database it cannot open when it is opened.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            // nothing to do: see above
        }
    }
}
