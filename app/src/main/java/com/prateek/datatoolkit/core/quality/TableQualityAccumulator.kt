package com.prateek.datatoolkit.core.quality

import com.prateek.datatoolkit.core.table.DigestSet

/**
 * Computes the table quality score (completeness, consistency and duplicates) while rows stream
 * past, so a large table never has to be held in memory. Feed the header row first.
 */
class TableQualityAccumulator {
    private val distinctRows = DigestSet()
    private var columnCount = -1
    private var rowCount = 0L
    private var filledCells = 0L
    private var consistentRows = 0L
    private var distinctCount = 0L

    fun add(row: List<String>) {
        if (columnCount < 0) {
            columnCount = row.size
            return
        }

        rowCount++
        filledCells += row.count { it.isNotBlank() }

        if (row.size == columnCount) {
            consistentRows++
        }

        if (distinctRows.add(listOf(row.joinToString("|")))) {
            distinctCount++
        }
    }

    fun score(): Int {
        if (columnCount < 0) {
            return 0
        }

        // Header only: there is nothing to grade.
        if (rowCount == 0L) {
            return 40
        }

        val totalCells = rowCount * columnCount
        val completeness = if (totalCells > 0) {
            filledCells.toDouble() / totalCells
        } else {
            0.0
        }
        val consistency = consistentRows.toDouble() / rowCount
        val duplicateRatio = 1.0 - distinctCount.toDouble() / rowCount

        val score = (completeness * 50) + (consistency * 35) + ((1.0 - duplicateRatio) * 15)
        return score.coerceIn(0.0, 100.0).toInt()
    }
}
