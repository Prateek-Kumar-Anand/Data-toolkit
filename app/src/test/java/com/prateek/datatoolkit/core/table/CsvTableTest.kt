package com.prateek.datatoolkit.core.table

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CsvTableTest {
    @Test
    fun readsQuotedCellsWithCommasQuotesAndLineBreaks() {
        val rows = TableCodec.parseCsvText("name,note\nAsha,\"a, \"\"b\"\"\nc\"")

        assertEquals(listOf(listOf("name", "note"), listOf("Asha", "a, \"b\"\nc")), rows)
    }

    @Test
    fun detectsSemicolonAndTabDelimiters() {
        assertEquals(listOf("a", "b"), TableCodec.parseCsvText("a;b\n1;2").first())
        assertEquals(listOf("a", "b"), TableCodec.parseCsvText("a\tb\n1\t2").first())
    }

    @Test
    fun skipsBlankLinesAndByteOrderMark() {
        val rows = TableCodec.parseCsvText("﻿a,b\n\n1,2\n")

        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), rows)
    }

    @Test
    fun writtenTextReadsBackUnchanged() {
        val rows = listOf(listOf("a", "b"), listOf("x,y", "line\nbreak"), listOf("", "\"q\""))
        val text = StringBuilder()
        val writer = CsvWriter(text, protectFormulas = false)
        rows.forEach(writer::writeRow)

        assertEquals(rows, TableCodec.parseCsvText(text.toString()))
    }

    @Test
    fun exportedCsvNeutralisesFormulas() {
        assertEquals("'=SUM(A1:A2)", TableCodec.toCsvText(listOf(listOf("=SUM(A1:A2)"))))
    }

    @Test
    fun rejectsACellThatNeverEnds() {
        val unclosed = "a\n\"" + "x".repeat(CsvReader.MAX_CELL_CHARS + 10)

        assertThrows(IOException::class.java) {
            TableCodec.parseCsvText(unclosed)
        }
    }
}
