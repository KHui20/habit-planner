package com.kyle.planner.ui

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T-024: where an export file goes, on either platform. */
class ExportFilesTest {
    private val folder: File = Files.createTempDirectory("export").toFile()

    @Test
    fun theCsvSuffixIsAddedOnlyWhenItIsMissing() {
        assertEquals("log.csv", withCsvSuffix(File(folder, "log")).name)
        assertEquals("log.CSV", withCsvSuffix(File(folder, "log.CSV")).name)
        assertEquals("log.txt.csv", withCsvSuffix(File(folder, "log.txt")).name)
    }

    @Test
    fun anExistingFileIsReplacedOnlyAfterAYes() {
        val old = File(folder, "log.csv").apply { writeText("old") }
        val asked = mutableListOf<File>()

        // asked about the name that will be written, suffix included
        assertNull(saveTarget(File(folder, "log")) { asked.add(it).let { false } })
        assertEquals(old, saveTarget(old) { true })
        assertEquals(File(folder, "new.csv"), saveTarget(File(folder, "new")) { error("nothing to replace") })
        assertEquals(listOf(old), asked)
    }

    @Test
    fun savingReplacesTheFileAndLeavesNoPartBehind() {
        val target = File(folder, "log.csv").apply { writeText("old") }

        assertEquals(ExportResult.Saved(target.absolutePath), save(target, "new".encodeToByteArray()))

        assertEquals("new", target.readText())
        assertEquals(listOf("log.csv"), folder.list().orEmpty().toList())
    }

    @Test
    fun aFailedSaveSaysSo() {
        val notThere = File(File(folder, "no such folder"), "log.csv")
        val aFolder = File(folder, "taken.csv").apply { File(this, "inside").mkdirs() }

        assertEquals(ExportResult.Failed, save(notThere, byteArrayOf(1)))
        assertEquals(ExportResult.Failed, save(aFolder, byteArrayOf(1)))
        assertEquals(listOf("taken.csv"), folder.list().orEmpty().toList())
    }

    @Test
    fun theCacheKeepsOnlyTheLatestExport() {
        val directory = File(folder, "exports")
        replaceExport(directory, "one.csv", byteArrayOf(1))

        val file = replaceExport(directory, "two.csv", byteArrayOf(2))

        assertEquals(listOf("two.csv"), directory.list().orEmpty().toList())
        assertContentEquals(byteArrayOf(2), file.readBytes())
    }
}
