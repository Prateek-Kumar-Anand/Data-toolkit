package com.prateek.datatoolkit.features.datacleaning.data

import com.prateek.datatoolkit.core.table.CsvWriter
import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * Writes rows into a working CSV file and collects what the screen needs to know about them:
 * the header, the row count, the column widths and a short preview.
 */
internal class TableFileBuilder(
    private val file: File,
    private val previewRows: Int,
    private val maxRows: Int = Int.MAX_VALUE
) : Closeable {
    private var output = file.bufferedWriter()
    private var writer = CsvWriter(output, protectFormulas = false)

    var header: List<String> = emptyList()
        private set

    /** The number of data rows, not counting the header. */
    var rowCount = 0
        private set

    val preview = ArrayList<List<String>>()
    val columnWidths = ArrayList<Int>()

    private var hasHeader = false

    fun add(row: List<String>) {
        if (!hasHeader) {
            hasHeader = true
            header = row.toList()
        } else {
            if (rowCount >= maxRows) {
                throw IOException("This file has more than $maxRows rows. Split it into smaller files.")
            }

            rowCount++
        }

        writer.writeRow(row)
        measure(row)

        // The header plus the first rows.
        if (preview.size <= previewRows) {
            preview.add(row.map { it.take(PREVIEW_CELL_CHARS) })
        }
    }

    /** Discards everything written so far, for readers that have to start over. */
    fun restart() {
        output.close()
        output = file.bufferedWriter()
        writer = CsvWriter(output, protectFormulas = false)
        header = emptyList()
        hasHeader = false
        rowCount = 0
        preview.clear()
        columnWidths.clear()
    }

    override fun close() {
        output.close()
    }

    private fun measure(row: List<String>) {
        row.forEachIndexed { index, value ->
            if (index == columnWidths.size) {
                columnWidths.add(value.length)
            } else if (value.length > columnWidths[index]) {
                columnWidths[index] = value.length
            }
        }
    }

    private companion object {
        const val PREVIEW_CELL_CHARS = 80
    }
}
