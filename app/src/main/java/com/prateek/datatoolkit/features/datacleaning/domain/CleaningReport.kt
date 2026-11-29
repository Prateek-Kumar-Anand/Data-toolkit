package com.prateek.datatoolkit.features.datacleaning.domain

data class CleaningReport(
    val rowsIn: Int,
    val rowsOut: Int,
    val duplicatesRemoved: Int, // exact + normalized-fuzzy + similarity-fuzzy, combined
    val emptyRowsRemoved: Int,
    val cellsFilled: Int,

    // Duplicates (breakdown)
    val exactDuplicatesRemoved: Int = 0,
    val fuzzyDuplicatesRemoved: Int = 0, // normalized-equality + similarity matches, combined
    val similarityDedupeSkipped: Boolean = false, // true if the table was too large to run the O(n^2) pass

    val unwantedCharsRemoved: Int = 0,
    val replacementsMade: Int = 0,
    val calculatedCellsFilled: Int = 0, // Basic Calculations: cells set/overwritten by a column formula
    val detectedTypes: Map<String, ColumnType> = emptyMap(),
    val invalidCells: List<InvalidCell> = emptyList(), // a sample; see invalidCellCount
    val invalidCellCount: Int = invalidCells.size,
    val replaceRulesStopped: Boolean = false, // true if a pathologically slow regex was disabled

    // Semantic cleaning results
    val invalidEmails: Int = 0,
    val invalidPhones: Int = 0,
    val phonesNormalized: Int = 0,
    val datesStandardized: Int = 0,
    val datesUnparseable: Int = 0,
    val currencyCellsCleaned: Int = 0,
    val invalidNumericValues: Int = 0,
    val booleansNormalized: Int = 0,

    // Missing values
    val missingValuesFound: Int = 0,
    val missingValuesFilled: Int = 0,
    val missingValuesFlagged: Int = 0,
    val rowsRemovedForMissingValues: Int = 0,
    val rowsRemovedForInvalidValues: Int = 0,

    // Human-readable per-cell change log, "Row N, Column: "before" -> "after" (reason)",
    // capped at MAX_CHANGE_LOG_ENTRIES so a huge table doesn't blow up memory/UI.
    val changeLog: List<String> = emptyList()
)
