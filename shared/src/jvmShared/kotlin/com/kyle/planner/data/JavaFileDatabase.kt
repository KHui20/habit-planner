package com.kyle.planner.data

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Arrays

internal actual fun fileBackedDatabase(path: String): DatabaseFile = JavaFileDatabase(Path.of(path))

/**
 * [DatabaseFile] on `java.nio.file`, compiled for both Android and desktop (`src/jvmShared`). Every file it writes is
 * first written under a temporary name, flushed to disk and then renamed over its target, so a kill or a full disk
 * leaves either the old file or the new one, never a half-written file.
 */
@Suppress("TooManyFunctions") // the small file operations of [DatabaseFile] plus their atomic helpers
internal class JavaFileDatabase(
    private val file: Path,
) : DatabaseFile {
    override val name: String = file.fileName.toString()

    private fun sibling(fileName: String): Path = file.resolveSibling(fileName)

    override fun exists(): Boolean = Files.exists(file)

    override fun hasBackups(): Boolean =
        Files.list(file.toAbsolutePath().parent).use { names ->
            names.anyMatch { it.fileName.toString().startsWith("$name.bak-v") && !it.fileName.toString().endsWith(TMP) }
        }

    override fun backup(backupName: String) {
        val target = sibling(backupName)
        // A previous copy of the same version is kept as `.prev` instead of being overwritten.
        if (Files.isRegularFile(target)) moveReplacing(target, sibling("$backupName.prev"))
        for (suffix in SIDECARS) {
            val source = sibling(name + suffix)
            if (Files.exists(source)) {
                copyReplacing(source, sibling(backupName + suffix))
            } else {
                Files.deleteIfExists(
                    sibling(
                        backupName + suffix,
                    ),
                )
            }
        }
        copyReplacing(file, target)
    }

    override fun restore(backupName: String) {
        val backup = sibling(backupName)
        if (!Files.exists(backup)) throw NoSuchFileException(backup.toString())
        // 1. stage everything under temporary names: a failure here leaves the database as it was
        val stagedMain = copyToTemp(backup)
        val stagedSidecars = SIDECARS.filter { Files.exists(sibling(backupName + it)) }.map { it to copyToTemp(sibling(backupName + it)) }
        // 2. swap: stale journal/wal files of the damaged database must never be applied to the restored one
        for (suffix in SIDECARS + SHM) Files.deleteIfExists(sibling(name + suffix))
        for ((suffix, staged) in stagedSidecars) moveReplacing(staged, sibling(name + suffix))
        moveReplacing(stagedMain, file)
        // 3. verify
        if (!Arrays.equals(Files.readAllBytes(file), Files.readAllBytes(backup))) {
            throw IOException("restored file differs from $backupName")
        }
    }

    override fun writeMarker(text: String) {
        val temp = sibling(name + MARKER + TMP)
        Files.write(temp, text.toByteArray())
        sync(temp)
        moveReplacing(temp, sibling(name + MARKER))
    }

    override fun readMarker(): String? = sibling(name + MARKER).takeIf { Files.exists(it) }?.let { String(Files.readAllBytes(it)) }

    override fun clearMarker() {
        Files.deleteIfExists(sibling(name + MARKER))
    }

    private fun copyToTemp(source: Path): Path {
        val temp = sibling(source.fileName.toString() + TMP)
        Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING)
        sync(temp)
        return temp
    }

    private fun copyReplacing(
        source: Path,
        target: Path,
    ) = moveReplacing(copyToTemp(source), target)

    private fun moveReplacing(
        source: Path,
        target: Path,
    ) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sync(path: Path) = FileChannel.open(path, StandardOpenOption.WRITE).use { it.force(true) }

    private companion object {
        /** Files SQLite may leave beside the database; backed up with it. `-shm` is rebuilt and only deleted. */
        val SIDECARS = listOf("-wal", "-journal")
        const val SHM = "-shm"
        const val TMP = ".tmp"
        const val MARKER = ".migrating"
    }
}
