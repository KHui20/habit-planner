package com.kyle.planner.data

import app.cash.sqldelight.db.SqlDriver

/** The database file as [MigrationGuard] sees it. Only this part of D24 is platform code. */
interface DatabaseFile {
    /** File name without folder, e.g. `planner.db`; backups are named `<name>.bak-v<old>`. */
    val name: String

    /** Copies the file (and a leftover `-wal`/`-journal`) next to itself as [backupName], replacing an older copy. */
    fun backup(backupName: String)

    /** Puts the copy made by [backup] back as the database file and removes stale `-wal`/`-journal` files. */
    fun restore(backupName: String)
}

/** The file-backed [DatabaseFile] for [path] on this platform. */
internal expect fun fileBackedDatabase(path: String): DatabaseFile

/** The database could not be opened safely; the app shows an error screen with [message] instead of crashing. */
open class DatabaseOpenException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** A migration threw; [restored] says whether the pre-migration copy was put back (it is, unless the restore itself failed). */
class MigrationFailedException(
    val fromVersion: Long,
    val toVersion: Long,
    val backupName: String,
    val restored: Boolean,
    cause: Throwable,
) : DatabaseOpenException(
        "Upgrading the database from version $fromVersion to $toVersion failed (${cause.message}). " +
            if (restored) {
                "The data was restored from $backupName and is unchanged."
            } else {
                "Restoring failed too; the untouched copy is in $backupName."
            },
        cause,
    )

/**
 * D24 for both platforms: before a migration runs the database file is copied to `<name>.bak-v<old>`; if opening
 * (which migrates) throws, the copy is put back and the failure surfaces as [MigrationFailedException]. A database
 * that is new or already current makes no backup and is not touched.
 */
@Suppress("TooGenericExceptionCaught") // any failure of the migration, whatever its type, must trigger the restore
class MigrationGuard(
    private val file: DatabaseFile,
) {
    /**
     * Opens the database with [open], which must create or migrate the schema, close its own driver when it
     * throws (a restore needs the file free) and not return before the migration has run.
     */
    fun open(
        foundVersion: Long,
        targetVersion: Long,
        open: () -> SqlDriver,
    ): SqlDriver {
        if (foundVersion !in 1 until targetVersion) return open()
        val backupName = "${file.name}.bak-v$foundVersion"
        file.backup(backupName)
        try {
            return open()
        } catch (failure: Exception) {
            val restored =
                try {
                    file.restore(backupName)
                    true
                } catch (restoreFailure: Exception) {
                    failure.addSuppressed(restoreFailure)
                    false
                }
            throw MigrationFailedException(foundVersion, targetVersion, backupName, restored, failure)
        }
    }
}
