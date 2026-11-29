package com.prateek.datatoolkit.features.datacleaning.domain

import com.prateek.datatoolkit.core.math.MathEngine

/**
 * Runs the per-row cleaning steps in order:
 * cells, calculated columns, missing values, then row removal.
 */
internal class RowCleaner(
    private val options: CleaningOptions,
    private val columns: List<ColumnPlan>,
    private val stats: CleaningStats
) {
    private val cellCleaner = CellCleaner(options, stats)
    private val columnIndexByName: Map<String, Int> = firstIndexByName()

    /** Returns the cleaned row, or null if the row has to be removed. */
    fun clean(row: List<String>, rowIndex: Int): List<String>? {
        val cells = ArrayList(row)

        // Short rows are padded, so every column of the header can be addressed safely.
        while (cells.size < columns.size) {
            cells.add("")
        }

        var removeForInvalid = false

        for (column in columns) {
            if (column.isSkipped) {
                continue
            }

            val result = cellCleaner.clean(cells[column.index], rowIndex, column)
            cells[column.index] = result.value
            removeForInvalid = removeForInvalid || result.removeRow
        }

        applyCalculations(cells, rowIndex)
        val removeForMissing = handleMissingValues(cells)

        if (options.removeEmptyRows && cells.all { it.isBlank() }) {
            stats.emptyRowsRemoved++
            return null
        }

        if (removeForInvalid) {
            stats.rowsRemovedForInvalidValues++
            return null
        }

        if (removeForMissing) {
            stats.rowsRemovedForMissingValues++
            return null
        }

        return cells
    }

    /**
     * Sets calculated columns, for example Amount = Quantity × Unit Price. This runs after all
     * cells are cleaned, so both source values are already normalized. Columns are processed left
     * to right.
     */
    private fun applyCalculations(cells: MutableList<String>, rowIndex: Int) {
        for (column in columns) {
            if (column.isSkipped) {
                continue
            }

            val calculation = column.rule?.calculatedFrom ?: continue
            val indexA = columnIndexByName[calculation.sourceColumnA] ?: continue
            val indexB = columnIndexByName[calculation.sourceColumnB] ?: continue
            val existing = cells[column.index]

            if (!calculation.overwriteExisting && existing.isNotBlank()) {
                continue
            }

            val a = MathEngine.parseNumber(cells[indexA]) ?: continue
            val b = MathEngine.parseNumber(cells[indexB]) ?: continue
            val result = MathEngine.apply(a, calculation.operator, b) ?: continue
            val formatted = MathEngine.formatNumber(result, calculation.decimals)

            if (formatted.isBlank()) {
                continue
            }

            if (formatted != existing) {
                val source = "${calculation.sourceColumnA} ${calculation.operator.symbol} " +
                    calculation.sourceColumnB

                stats.logChange(rowIndex, column.name, existing, formatted, "calculated: $source")
                stats.calculatedCellsFilled++
            }

            cells[column.index] = formatted
        }
    }

    /** Handles blank cells and returns true if the row has to be removed because of one. */
    private fun handleMissingValues(cells: MutableList<String>): Boolean {
        var removeRow = false

        for (column in columns) {
            if (column.isSkipped || cells[column.index].isNotBlank()) {
                continue
            }

            stats.missingValuesFound++

            when (options.missingValueStrategy) {
                MissingValueStrategy.FILL -> {
                    val fill = column.rule?.fillMissingWith ?: options.fillMissingWith

                    if (fill != null) {
                        cells[column.index] = fill
                        stats.cellsFilled++
                        stats.missingValuesFilled++
                    }
                }

                MissingValueStrategy.FLAG -> stats.missingValuesFlagged++

                MissingValueStrategy.REMOVE_ROW -> {
                    val required = options.requiredColumns

                    if (required.isEmpty() || column.name in required) {
                        removeRow = true
                    }
                }

                MissingValueStrategy.NONE -> Unit
            }
        }

        return removeRow
    }

    private fun firstIndexByName(): Map<String, Int> {
        val result = HashMap<String, Int>()

        for (column in columns) {
            result.putIfAbsent(column.name, column.index)
        }

        return result
    }
}
