package com.kyle.planner.android

import android.content.Context
import com.kyle.planner.data.AndroidDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.domain.time.SystemTimeZoneProvider
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.SharedDevicePrefs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** Builds the app's one [AppEnv] (database included) the first time it is asked for; later calls reuse it. */
object Env {
    @Volatile
    private var cached: AppEnv? = null
    private val lock = Mutex()

    suspend fun get(context: Context): AppEnv = lock.withLock { cached ?: open(context.applicationContext) }

    /**
     * The same for background work, which must never create, upgrade or recover the database: null unless it is already
     * open or can be opened exactly as it is. Under the same lock, so it never runs beside an upgrade by [get].
     */
    suspend fun getIfCurrent(context: Context): AppEnv? =
        lock.withLock {
            cached ?: if (AndroidDriverFactory(context.applicationContext).isCurrent()) open(context.applicationContext) else null
        }

    /** The app was closed, not just rotated or left: Undo history does not outlive it (D28), even if the process does. */
    fun closed() {
        cached
            ?.planner
            ?.writer
            ?.history
            ?.clear()
    }

    private fun open(context: Context): AppEnv =
        AppEnv(
            Planner(AndroidDriverFactory(context).create(), Clock.System, SystemTimeZoneProvider),
            devicePrefs = SharedDevicePrefs(context),
        ).also {
            cached = it
            // every later write (edit, cascade, move, import, restore, purge, day start) reaches the alarms
            ReminderWork.follow(context, it)
        }
}
