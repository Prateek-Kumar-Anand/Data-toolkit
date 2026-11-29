package com.prateek.datatoolkit.core.table

import java.io.Reader
import java.io.StringReader

/**
 * Converts between text formats and tables.
 *
 * [source] streams a file of any size. The `parse...` and `to...Text` helpers hold the whole
 * table in memory and are meant for small inputs only.
 */
object TableCodec {
    /** Streams a text-based table. XLSX is binary and is read by the Excel feature instead. */
    fun source(format: DataFormat, open: () -> Reader): TableSource {
        return when (format) {
            DataFormat.CSV -> TableSource { onRow ->
                open().use { CsvReader.read(it, onRow) }
            }

            DataFormat.JSON -> JsonTableSource(open)

            DataFormat.TXT -> textLines(open)

            DataFormat.XLSX -> throw IllegalArgumentException("XLSX is not a text format")
        }
    }

    fun parseCsvText(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        CsvReader.read(StringReader(text)) { rows.add(it) }
        return rows
    }

    fun toCsvText(rows: List<List<String>>): String {
        val text = StringBuilder()
        val writer = CsvWriter(text)
        rows.forEach(writer::writeRow)
        return text.toString()
    }

    /** Treats each non-empty line as one row in a single "Text" column. */
    private fun textLines(open: () -> Reader): TableSource {
        return TableSource { onRow ->
            var hasHeader = false

            open().buffered().useLines { lines ->
                lines.filter { it.isNotEmpty() }.forEach { line ->
                    if (!hasHeader) {
                        onRow(listOf("Text"))
                        hasHeader = true
                    }

                    onRow(listOf(line.removePrefix("﻿")))
                }
            }
        }
    }
}
