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
    private var cached: AppEnv? = null
    private val lock = Mutex()

    suspend fun get(context: Context): AppEnv =
        lock.withLock {
            cached
                ?: AppEnv(
                    Planner(AndroidDriverFactory(context).create(), Clock.System, SystemTimeZoneProvider),
                    devicePrefs = SharedDevicePrefs(context),
                ).also { cached = it }
        }
}
