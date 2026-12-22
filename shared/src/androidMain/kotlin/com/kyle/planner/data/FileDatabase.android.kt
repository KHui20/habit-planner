package com.kyle.planner.data

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal actual fun fileBackedDatabase(path: String): DatabaseFile = JavaFileDatabase(Path.of(path))

/** [DatabaseFile] on `java.nio.file`; the desktop actual is the same code (kept separate: no shared JVM source set). */
internal class JavaFileDatabase(
    private val file: Path,
) : DatabaseFile {
    override val name: String = file.fileName.toString()

    override fun backup(backupName: String) {
        for (suffix in SUFFIXES) {
            val source = file.resolveSibling(name + suffix)
            val copy = file.resolveSibling(backupName + suffix)
            if (Files.exists(source)) {
                Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Files.deleteIfExists(copy)
            }
        }
    }

    override fun restore(backupName: String) {
        for (suffix in SUFFIXES) {
            val source = file.resolveSibling(backupName + suffix)
            val target = file.resolveSibling(name + suffix)
            if (Files.exists(source)) {
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Files.deleteIfExists(target)
            }
        }
    }

    private companion object {
        /** The database file itself, then the files SQLite may leave beside it. */
        val SUFFIXES = listOf("", "-wal", "-journal")
    }
}
