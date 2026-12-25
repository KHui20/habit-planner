package com.kyle.planner.data

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import java.io.File

/**
 * SQLite database in the app's private storage. The driver creates or migrates the schema when it first opens the file;
 * [MigrationGuard] copies the file to `<name>.bak-v<old>` before that and restores it if the migration throws or the process
 * died during it (D24). The framework runs the migration and the version update in one transaction.
 */
class AndroidDriverFactory internal constructor(
    private val file: DatabaseFile,
    private val readVersion: () -> Long,
    private val open: () -> SqlDriver,
) : DriverFactory {
    constructor(context: Context, name: String = DB_FILE_NAME) : this(
        fileBackedDatabase(context.getDatabasePath(name).path),
        { storedVersion(context.getDatabasePath(name)) },
        { openAndMigrate(context, name) },
    )

    override fun create(): SqlDriver = MigrationGuard(file).create(PlannerDatabase.Schema.version, readVersion) { open() }

    /**
     * Whether [create] would open an existing database as it is: nothing to create, upgrade or recover. For code that
     * runs in the background (the reminder receivers), which leaves all of those to the app itself. Never throws.
     */
    fun isCurrent(): Boolean =
        runCatching { file.exists() && file.readMarker() == null && readVersion() == PlannerDatabase.Schema.version }
            .getOrDefault(false)

    companion object {
        const val DB_FILE_NAME = "planner.db"

        /**
         * `PRAGMA user_version` of an existing file read without migrating it; 0 for a missing or empty file.
         * Opened read-write (but never created): after a process was killed during a write, SQLite leaves a hot rollback
         * journal, and only a read-write connection can roll it back; a read-only one fails with SQLITE_READONLY_ROLLBACK
         * on every launch. The error handler does nothing, so a damaged file is never deleted by this check.
         */
        private fun storedVersion(path: File): Long {
            if (!path.exists() || path.length() == 0L) return 0L
            return SQLiteDatabase
                .openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE, DatabaseErrorHandler { })
                .use { it.version.toLong() }
        }

        /** Opens the file and forces the first query, because the driver would otherwise migrate lazily on first use. */
        @Suppress("TooGenericExceptionCaught") // close the half-open driver on any failure, then rethrow it unchanged
        private fun openAndMigrate(
            context: Context,
            name: String,
        ): SqlDriver {
            val driver = AndroidSqliteDriver(PlannerDatabase.Schema, context, name)
            try {
                driver.executeQuery(null, "PRAGMA user_version", { cursor -> QueryResult.Value(cursor.next().value) }, 0)
            } catch (failure: Exception) {
                driver.close()
                throw failure
            }
            return driver
        }
    }
}
