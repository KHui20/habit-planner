package com.kyle.planner.ui

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** T-024: the file side of the desktop save and of the Android cache, without a dialog. */
class TesterExportFilesTest {
    private val directory: File = Files.createTempDirectory("tester-files").toFile()

    private fun names() = directory.list()!!.sorted()

    @Test
    fun theSuffixIsAddedOnceAndTheReplaceQuestionIsAboutTheFileThatWouldBeWritten() {
        val asked = mutableListOf<File>()
        val no = { file: File ->
            asked.add(file)
            false
        }
        listOf("a" to "a.csv", "b.CSV" to "b.CSV", "c.csv.txt" to "c.csv.txt.csv", "d.xlsx" to "d.xlsx.csv", "e." to "e..csv")
            .forEach { (typed, written) -> assertEquals(File(directory, written), saveTarget(File(directory, typed), no)) }
        assertEquals(emptyList(), asked, "nothing exists, so nothing is asked")

        // "log" is typed while "log.csv" exists: the question has to be about log.csv
        File(directory, "log.csv").writeText("old")
        assertNull(saveTarget(File(directory, "log"), no))
        assertEquals(listOf(File(directory, "log.csv")), asked)
        assertEquals(File(directory, "log.csv"), saveTarget(File(directory, "log")) { true })
        assertEquals("old", File(directory, "log.csv").readText(), "choosing writes nothing")
    }

    @Test
    fun aSaveReplacesTheWholeFileAndLeavesNoPartFile() {
        val target = File(directory, "log.csv")
        target.writeText("a much longer old content than the new one")
        val bytes = byteArrayOf(-17, -69, -65, 'x'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())

        assertEquals(ExportResult.Saved(target.absolutePath), save(target, bytes))

        assertContentEquals(bytes, target.readBytes())
        assertEquals(listOf("log.csv"), names())
    }

    @Test
    fun aFailedSaveIsReportedAndLeavesWhatWasThere() {
        // a directory that is not empty stands where the file should go; a folder that does not exist
        val occupied = File(directory, "taken.csv").apply { mkdir() }
        File(occupied, "keep").writeText("k")

        assertEquals(ExportResult.Failed, save(occupied, byteArrayOf(1)))
        assertEquals(ExportResult.Failed, save(File(directory, "no/such/place.csv"), byteArrayOf(1)))

        assertEquals(listOf("taken.csv"), names())
        assertEquals("k", File(occupied, "keep").readText())
    }

    @Test
    fun theCacheHoldsOnlyTheLatestExportAndSaysWhenItCannotBeWritten() {
        val cache = File(directory, "cache/exports")
        replaceExport(cache, "one.csv", byteArrayOf(1, 2, 3))
        File(cache, "stray").writeText("s")

        val file = replaceExport(cache, "two.csv", byteArrayOf(4))
        assertEquals(listOf("two.csv"), cache.list()!!.toList())
        assertContentEquals(byteArrayOf(4), file.readBytes())

        replaceExport(cache, "two.csv", byteArrayOf(5))
        assertContentEquals(byteArrayOf(5), file.readBytes())

        val blocked = File(directory, "blocked").apply { writeText("a file where the folder should be") }
        assertFailsWith<IOException> { replaceExport(blocked, "x.csv", byteArrayOf(1)) }
    }
}
