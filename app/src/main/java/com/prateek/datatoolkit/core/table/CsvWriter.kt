package com.prateek.datatoolkit.core.table

import com.prateek.datatoolkit.core.security.CsvSafety

/**
 * Writes rows as CSV, one at a time.
 *
 * @param protectFormulas set to true for files the user will open in a spreadsheet app, so that
 * cells starting with `=`, `@` and similar cannot run as formulas. Set to false for internal
 * working files, where the data must be stored exactly as it is.
 */
class CsvWriter(
    private val output: Appendable,
    private val protectFormulas: Boolean = true
) {
    private var isFirstRow = true

    fun writeRow(row: List<String>) {
        if (!isFirstRow) {
            output.append('\n')
        }

        isFirstRow = false

        // A single empty cell would look like a blank line, so it is written as "".
        if (row.size == 1 && row[0].isEmpty()) {
            output.append("\"\"")
            return
        }

        row.forEachIndexed { index, value ->
            if (index > 0) {
                output.append(',')
            }

            val safeValue = if (protectFormulas) {
                CsvSafety.sanitizeCell(value)
            } else {
                value
            }
            output.append(escape(safeValue))
        }
    }

    private fun escape(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }

        if (!needsQuotes) {
            return value
        }

        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}
