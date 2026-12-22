package com.kyle.planner.data

import app.cash.sqldelight.db.SqlDriver

/**
 * The database file as [MigrationGuard] sees it. Only this part of D24 is platform code. Every operation that writes a
 * file must be atomic: after a kill or a full disk the file is either the old one or the new one, never a mix.
 */
interface DatabaseFile {
    /** File name without folder, e.g. `planner.db`; backups are named `<name>.bak-v<old>`. */
    val name: String

    /** Whether the database file itself exists. */
    fun exists(): Boolean

    /** Whether any `<name>.bak-v*` file exists. */
    fun hasBackups(): Boolean

    /**
     * Copies the file (and a leftover `-wal`/`-journal`) next to itself as [backupName]. An older copy with that name
     * is kept as `<backupName>.prev`, never overwritten in place.
     */
    fun backup(backupName: String)

    /**
     * Puts the copy [backupName] back as the database file: staged under a temporary name, stale `-wal`/`-journal`
     * files removed, renamed into place, then compared byte for byte with the copy. Throws if anything fails.
     */
    fun restore(backupName: String)

    /** Writes the "migration in progress" marker atomically; [text] is the version being migrated from. */
    fun writeMarker(text: String)

    /** The marker text, or null when no migration is marked as in progress. */
    fun readMarker(): String?

    fun clearMarker()
}

/** The file-backed [DatabaseFile] for [path] on this platform. */
internal expect fun fileBackedDatabase(path: String): DatabaseFile

/** The database could not be opened safely; the app shows an error screen with [message] instead of crashing. */
open class DatabaseOpenException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** What state the database file is in after a failed upgrade. */
enum class MigrationOutcome {
    /** The backup copy could not be made, so the upgrade never started and the database was not touched. */
    NOT_STARTED,

    /** The upgrade failed and the backup was put back and checked to be identical. */
    RESTORED,

    /** The upgrade failed and putting the backup back failed too; the backup is kept and is restored at the next start. */
    RESTORE_FAILED,
}

/** An upgrade could not be completed; [outcome] says in what state that left the database file. */
class MigrationFailedException(
    val fromVersion: Long,
    val toVersion: Long,
    val backupName: String,
    val outcome: MigrationOutcome,
    cause: Throwable,
) : DatabaseOpenException(
        "Upgrading the database from version $fromVersion to $toVersion failed (${cause.message}). " +
            when (outcome) {
                MigrationOutcome.NOT_STARTED -> "The backup copy $backupName could not be made, so the upgrade was not started."
                MigrationOutcome.RESTORED -> "The database was put back from $backupName and checked to be identical to it."
                MigrationOutcome.RESTORE_FAILED ->
                    "Putting the database back from $backupName failed too. $backupName is kept and will be put " +
                        "back the next time the app starts."
            },
        cause,
    ) {
    val restored: Boolean get() = outcome == MigrationOutcome.RESTORED
}

/**
 * D24 for both platforms.
 *
 * Before a migration runs, the database file is copied to `<name>.bak-v<old>` and a marker file records that a migration
 * is in progress. The marker is removed only after the migration succeeded. If the migration throws, the copy is put
 * back and the failure surfaces as [MigrationFailedException]. If the process dies or the restore fails, the marker is
 * still there: [recover] (run first at every start, before anything opens the database) puts the copy back. Nothing
 * writes user data between the marker being written and removed, so restoring from the marker never loses data.
 *
 * A database that is new or already current gets no backup and no marker and is not touched. A missing database file
 * beside a backup is never replaced by an empty database; it is reported instead.
 */
@Suppress("TooGenericExceptionCaught", "ThrowsCount") // every failure must reach restore or the error screen
class MigrationGuard(
    private val file: DatabaseFile,
) {
    /** Finishes an interrupted or failed migration. Call before reading the version or opening the database. */
    fun recover() {
        val marker = file.readMarker()
        if (marker == null) {
            if (!file.exists() && file.hasBackups()) {
                throw DatabaseOpenException(
                    "The database file ${file.name} is missing, but backup copies (${file.name}.bak-v*) exist. " +
                        "An empty database was not created; the backup copies were left as they are.",
                )
            }
            return
        }
        val old = marker.trim().toLongOrNull()
        val backupName = "${file.name}.bak-v$old"
        if (old == null) throw DatabaseOpenException("The migration marker of ${file.name} is unreadable; nothing was changed.")
        try {
            file.restore(backupName)
            file.clearMarker()
        } catch (failure: Exception) {
            throw DatabaseOpenException(
                "The previous upgrade of the database was interrupted, and putting it back from $backupName failed " +
                    "(${failure.message}). $backupName is kept and the app will try again at the next start.",
                failure,
            )
        }
    }

    /**
     * Opens the database with [open], which must create or migrate the schema in one transaction, close its own driver
     * when it throws (a restore needs the file free) and not return before the migration has run.
     */
    fun open(
        foundVersion: Long,
        targetVersion: Long,
        open: () -> SqlDriver,
    ): SqlDriver {
        recover()
        if (foundVersion !in 1 until targetVersion) return open()
        val backupName = "${file.name}.bak-v$foundVersion"
        try {
            file.backup(backupName)
            file.writeMarker(foundVersion.toString())
        } catch (failure: Exception) {
            // the database itself was not written; a half-written marker cannot exist (atomic), so nothing is pending
            runCatching { file.clearMarker() }
            throw MigrationFailedException(foundVersion, targetVersion, backupName, MigrationOutcome.NOT_STARTED, failure)
        }
        val driver =
            try {
                open()
            } catch (failure: Exception) {
                throw restoreAfter(failure, foundVersion, targetVersion, backupName)
            }
        try {
            file.clearMarker()
        } catch (failure: Exception) {
            runCatching { driver.close() }
            throw restoreAfter(failure, foundVersion, targetVersion, backupName)
        }
        return driver
    }

    private fun restoreAfter(
        failure: Exception,
        from: Long,
        to: Long,
        backupName: String,
    ): MigrationFailedException {
        val outcome =
            try {
                file.restore(backupName)
                file.clearMarker()
                MigrationOutcome.RESTORED
            } catch (restoreFailure: Exception) {
                failure.addSuppressed(restoreFailure)
                MigrationOutcome.RESTORE_FAILED
            }
        return MigrationFailedException(from, to, backupName, outcome, failure)
    }

    /** Both factories: recover first, read the version (any failure becomes the error screen), then [open]. */
    fun create(
        targetVersion: Long,
        readVersion: () -> Long,
        open: (foundVersion: Long) -> SqlDriver,
    ): SqlDriver {
        recover()
        val found =
            try {
                readVersion()
            } catch (failure: Exception) {
                throw DatabaseOpenException(
                    "The database could not be read (${failure.message}). Nothing was deleted or changed by this check.",
                    failure,
                )
            }
        return open(found, targetVersion) { open(found) }
    }
}
