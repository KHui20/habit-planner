package com.kyle.planner.data

import java.nio.file.Path
import java.nio.file.Paths

/** Where the desktop app keeps its database: the user's application-data directory. */
object DesktopPaths {
    const val DATA_DIR_VARIABLE = "PLANNER_DATA_DIR"
    const val DATABASE_FILE = "planner.db"

    /** The directory for [osName]: `%APPDATA%\Planner`, `~/Library/Application Support/Planner` or `$XDG_DATA_HOME/planner`. */
    fun appDataDir(
        osName: String,
        home: String,
        env: (String) -> String?,
    ): Path {
        env(DATA_DIR_VARIABLE)?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
        val os = osName.lowercase()
        return when {
            "win" in os -> {
                val roaming = env("APPDATA")?.takeIf { it.isNotBlank() } ?: Paths.get(home, "AppData", "Roaming").toString()
                Paths.get(roaming, "Planner")
            }
            "mac" in os -> Paths.get(home, "Library", "Application Support", "Planner")
            else -> Paths.get(env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: Paths.get(home, ".local", "share").toString(), "planner")
        }
    }

    /** The database file of this machine. */
    fun databaseFile(): Path =
        appDataDir(System.getProperty("os.name").orEmpty(), System.getProperty("user.home").orEmpty(), System::getenv)
            .resolve(DATABASE_FILE)
}
