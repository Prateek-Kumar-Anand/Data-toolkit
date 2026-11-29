package com.prateek.datatoolkit.features.datacleaning.domain

import com.prateek.datatoolkit.core.table.DigestSet

/**
 * Removes duplicate rows as they stream past, in up to three passes: exact match, then a match
 * ignoring case and spacing, then near-duplicate (similarity) match.
 *
 * The similarity pass compares every row with every other row, so it only runs when at most
 * [MAX_SIMILARITY_ROWS] rows remain. Above that it is skipped and reported.
 */
internal class RowDeduplicator(
    private val options: CleaningOptions,
    header: List<String>,
    private val emit: (row: List<String>, rowIndex: Int) -> Unit
) {
    private class PendingRow(val cells: List<String>, val index: Int)

    private val keyIndices: List<Int> = options.dedupeKeyColumns.mapNotNull { name ->
        header.indexOf(name).takeIf { it >= 0 }
    }

    private val exactRows = DigestSet()
    private val normalizedRows = DigestSet()
    private val pending = ArrayList<PendingRow>()

    var exactRemoved = 0
        private set

    var fuzzyRemoved = 0
        private set

    var similaritySkipped = false
        private set

    fun add(cells: List<String>, rowIndex: Int) {
        if (!options.removeDuplicateRows) {
            emit(cells, rowIndex)
            return
        }

        if (!exactRows.add(keyOf(cells))) {
            exactRemoved++
            return
        }

        if (options.fuzzyDedupe && !normalizedRows.add(normalizedKeyOf(cells))) {
            fuzzyRemoved++
            return
        }

        if (!options.fuzzySimilarityDedupe || similaritySkipped) {
            emit(cells, rowIndex)
            return
        }

        pending.add(PendingRow(cells, rowIndex))

        if (pending.size > MAX_SIMILARITY_ROWS) {
            similaritySkipped = true
            pending.forEach { emit(it.cells, it.index) }
            pending.clear()
        }
    }

    /** Must be called after the last row. */
    fun finish() {
        val keptKeys = ArrayList<String>(pending.size)

        for (row in pending) {
            val key = normalizedKeyOf(row.cells).joinToString(" ")

            val isDuplicate = keptKeys.any {
                StringSimilarity.ratio(it, key) >= options.fuzzySimilarityThreshold
            }

            if (isDuplicate) {
                fuzzyRemoved++
            } else {
                keptKeys.add(key)
                emit(row.cells, row.index)
            }
        }

        pending.clear()
    }

    private fun keyOf(cells: List<String>): List<String> {
        if (keyIndices.isEmpty()) {
            return cells
        }

        return keyIndices.map { cells.getOrElse(it) { "" } }
    }

    private fun normalizedKeyOf(cells: List<String>): List<String> {
        return keyOf(cells).map { it.trim().lowercase() }
    }

    private companion object {
        const val MAX_SIMILARITY_ROWS = 2_000
    }
}
