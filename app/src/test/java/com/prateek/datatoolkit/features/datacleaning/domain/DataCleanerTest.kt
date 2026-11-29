package com.prateek.datatoolkit.features.datacleaning.domain

import com.prateek.datatoolkit.core.table.asTableSource
import org.junit.Assert.assertEquals
import org.junit.Test

class DataCleanerTest {
    @Test
    fun trimsSpacesAndRemovesDuplicateAndEmptyRows() {
        val rows = listOf(
            listOf("Name", "City"),
            listOf("  Asha  ", "New   Delhi"),
            listOf("Asha", "New Delhi"),
            listOf("", "")
        )

        val (cleaned, report) = DataCleaner.clean(rows, CleaningOptions())

        assertEquals(listOf(listOf("Name", "City"), listOf("Asha", "New Delhi")), cleaned)
        assertEquals(1, report.duplicatesRemoved)
        assertEquals(1, report.emptyRowsRemoved)
    }

    @Test
    fun shortRowsAreHandled() {
        val rows = listOf(listOf("A", "B", "C"), listOf("1"))

        val (cleaned, _) = DataCleaner.clean(rows, CleaningOptions(fillMissingWith = "NA"))

        assertEquals(listOf("1", "NA", "NA"), cleaned[1])
    }

    @Test
    fun streamsALargeTableAndReportsProgress() {
        val source = com.prateek.datatoolkit.core.table.TableSource { onRow ->
            onRow(listOf("Id"))

            for (number in 0 until 100_000) {
                onRow(listOf(number.toString()))
            }
        }
        var written = 0
        var progressCalls = 0

        val report = DataCleaner.clean(source, CleaningOptions(), { progressCalls++ }) {
            written++
        }

        assertEquals(100_000, report.rowsOut)
        assertEquals(100_001, written)
        assertEquals(true, progressCalls > 0)
    }

    @Test
    fun anEmptyTableGivesAnEmptyReport() {
        val report = DataCleaner.clean(emptyList<List<String>>().asTableSource(), CleaningOptions()) {}

        assertEquals(0, report.rowsIn)
    }
}
