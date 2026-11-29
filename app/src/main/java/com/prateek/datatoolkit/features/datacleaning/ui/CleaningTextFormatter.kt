package com.prateek.datatoolkit.features.datacleaning.ui

import com.prateek.datatoolkit.core.quality.QualityScorer
import com.prateek.datatoolkit.core.table.TableCodec
import com.prateek.datatoolkit.features.datacleaning.data.CleanedData
import com.prateek.datatoolkit.features.datacleaning.data.Dataset
import com.prateek.datatoolkit.features.datacleaning.domain.CleaningReport

/** Turns cleaning data into the text shown on screen. */
internal object CleaningTextFormatter {
    private const val SHOWN_COLUMNS = 20
    private const val SHOWN_INVALID_CELLS = 8
    private const val SHOWN_CHANGES = 15

    /** Summary and first rows of a loaded file. */
    fun datasetSummary(dataset: Dataset): String {
        return buildString {
            appendLine(
                "Loaded \"${dataset.name}\" (${dataset.format.name})  •  " +
                    "${dataset.rowCount} rows, ${dataset.header.size} columns"
            )
            append("Detected columns: ${dataset.header.take(SHOWN_COLUMNS).joinToString(", ")}")

            if (dataset.header.size > SHOWN_COLUMNS) {
                append(", … (${dataset.header.size - SHOWN_COLUMNS} more)")
            }

            appendLine()
            appendLine()
            appendLine("Preview:")

            dataset.preview.forEach { row ->
                appendLine(row.take(SHOWN_COLUMNS).joinToString(" | "))
            }

            val hiddenRows = dataset.rowCount + 1 - dataset.preview.size

            if (hiddenRows > 0) {
                append("... ($hiddenRows more rows)")
            }
        }
    }

    /** The first cleaned rows, as CSV. */
    fun outputPreview(data: CleanedData): String {
        val text = TableCodec.toCsvText(data.preview)
        val hiddenRows = data.report.rowsOut + 1 - data.preview.size

        if (hiddenRows <= 0) {
            return text
        }

        return "$text\n\n… $hiddenRows more rows. Export to get the full file."
    }

    fun report(data: CleanedData): String {
        val report = data.report

        return buildString {
            append("Rows: ${report.rowsIn} → ${report.rowsOut}  |  ")
            appendLine("Quality: ${data.quality}/100 (${QualityScorer.label(data.quality)})")
            appendLine()
            appendRemovedRows(report)
            appendValidation(report)
            appendCleanup(report)
            appendInvalidCells(report)
            appendChanges(report)
        }.trimEnd()
    }

    private fun StringBuilder.appendRemovedRows(report: CleaningReport) {
        appendLine("DUPLICATES & ROWS REMOVED")
        appendLine("• Exact duplicates removed: ${report.exactDuplicatesRemoved}")
        append("• Fuzzy/near-duplicate rows removed: ${report.fuzzyDuplicatesRemoved}")

        if (report.similarityDedupeSkipped) {
            append("  (near-duplicate pass skipped - table too large)")
        }

        appendLine()
        appendLine("• Empty rows removed: ${report.emptyRowsRemoved}")
        appendLine("• Rows removed (invalid values): ${report.rowsRemovedForInvalidValues}")
        appendLine("• Rows removed (missing values): ${report.rowsRemovedForMissingValues}")
        appendLine()
    }

    private fun StringBuilder.appendValidation(report: CleaningReport) {
        appendLine("VALIDATION")
        appendLine("• Invalid emails: ${report.invalidEmails}")
        appendLine(
            "• Invalid phone numbers: ${report.invalidPhones}  " +
                "(${report.phonesNormalized} normalized to 10 digits)"
        )
        appendLine(
            "• Dates standardized to YYYY-MM-DD: ${report.datesStandardized}  " +
                "(${report.datesUnparseable} unrecognized)"
        )
        appendLine("• Currency values cleaned to numeric: ${report.currencyCellsCleaned}")
        appendLine("• Out-of-range numeric values: ${report.invalidNumericValues}")
        appendLine("• Yes/No/True/False values normalized: ${report.booleansNormalized}")
        appendLine()
        appendLine("MISSING VALUES")
        appendLine(
            "• Blank cells found: ${report.missingValuesFound}  |  " +
                "filled: ${report.missingValuesFilled}  |  flagged: ${report.missingValuesFlagged}"
        )
        appendLine()
    }

    private fun StringBuilder.appendCleanup(report: CleaningReport) {
        appendLine("OTHER CLEANUP")
        appendLine(
            "• Blanks filled (general): ${report.cellsFilled}  |  " +
                "Unwanted chars stripped: ${report.unwantedCharsRemoved}  |  " +
                "Replacements made: ${report.replacementsMade}"
        )

        if (report.calculatedCellsFilled > 0) {
            appendLine("• Calculated cells (Basic Calculations): ${report.calculatedCellsFilled}")
        }

        if (report.replaceRulesStopped) {
            appendLine("⚠ A regex rule was too slow and was switched off partway through.")
        }

        if (report.detectedTypes.isNotEmpty()) {
            val types = report.detectedTypes.entries
                .take(SHOWN_COLUMNS)
                .joinToString(", ") { "${it.key}=${it.value}" }

            appendLine()
            appendLine("Detected column types: $types")
        }
    }

    private fun StringBuilder.appendInvalidCells(report: CleaningReport) {
        if (report.invalidCellCount == 0) {
            return
        }

        appendLine()
        appendLine("⚠ ${report.invalidCellCount} value(s) flagged:")

        report.invalidCells.take(SHOWN_INVALID_CELLS).forEach { cell ->
            val reason = cell.reason.ifBlank { "expected ${cell.expectedType}" }
            appendLine("• Row ${cell.rowIndex + 1}, ${cell.column}: \"${cell.value.take(80)}\" - $reason")
        }

        val hidden = report.invalidCellCount - SHOWN_INVALID_CELLS

        if (hidden > 0) {
            appendLine("...and $hidden more")
        }
    }

    private fun StringBuilder.appendChanges(report: CleaningReport) {
        if (report.changeLog.isEmpty()) {
            return
        }

        appendLine()
        appendLine("CHANGES MADE (sample)")

        report.changeLog.take(SHOWN_CHANGES).forEach { change ->
            appendLine("• ${change.take(200)}")
        }

        if (report.changeLog.size > SHOWN_CHANGES) {
            append("...and ${report.changeLog.size - SHOWN_CHANGES} more change(s)")
        }
    }
}
