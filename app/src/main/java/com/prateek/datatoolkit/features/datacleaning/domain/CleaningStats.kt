package com.prateek.datatoolkit.features.datacleaning.domain

/**
 * Counters collected while cleaning. The change log and the list of invalid cells are capped
 * samples, so a huge table cannot fill up the memory.
 */
internal class CleaningStats {
    var rowsIn = 0
    var rowsOut = 0
    var cellsFilled = 0
    var unwantedCharsRemoved = 0
    var replacementsMade = 0
    var calculatedCellsFilled = 0
    var phonesNormalized = 0
    var datesStandardized = 0
    var datesUnparseable = 0
    var currencyCellsCleaned = 0
    var booleansNormalized = 0
    var invalidEmails = 0
    var invalidPhones = 0
    var invalidNumericValues = 0
    var missingValuesFound = 0
    var missingValuesFilled = 0
    var missingValuesFlagged = 0
    var emptyRowsRemoved = 0
    var rowsRemovedForInvalidValues = 0
    var rowsRemovedForMissingValues = 0
    var invalidCellCount = 0
    var replaceRulesStopped = false

    val changeLog = ArrayList<String>()
    val invalidCells = ArrayList<InvalidCell>()

    fun logChange(rowIndex: Int, column: String, before: String, after: String, reason: String) {
        if (before == after || changeLog.size >= MAX_CHANGE_LOG_ENTRIES) {
            return
        }

        changeLog.add("Row ${rowIndex + 1}, $column: \"$before\" → \"$after\" ($reason)")
    }

    fun addInvalidCell(cell: InvalidCell) {
        invalidCellCount++

        if (invalidCells.size < MAX_INVALID_CELL_SAMPLES) {
            invalidCells.add(cell)
        }
    }

    private companion object {
        const val MAX_CHANGE_LOG_ENTRIES = 500
        const val MAX_INVALID_CELL_SAMPLES = 200
    }
}
