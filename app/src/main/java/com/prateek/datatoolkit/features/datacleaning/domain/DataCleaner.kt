package com.prateek.datatoolkit.features.datacleaning.domain

import com.prateek.datatoolkit.core.table.TableSource
import com.prateek.datatoolkit.core.table.asTableSource

/**
 * The data cleaning pipeline.
 *
 * Rows are streamed from a [TableSource] to an output callback, so memory use stays flat for
 * large files. The input is read twice: once to detect the column types and once to clean.
 *
 * Guiding rule: never guess and overwrite. A value is either normalized with confidence, or left
 * unchanged and reported.
 */
object DataCleaner {
    private const val PROGRESS_INTERVAL = 500

    /**
     * Cleans [source] and passes every output row, header first, to [output].
     *
     * @param onProgress called regularly with the number of data rows processed so far. It may
     * throw (for example a cancellation) to stop the run.
     */
    fun clean(
        source: TableSource,
        options: CleaningOptions,
        onProgress: (rowsDone: Int) -> Unit = {},
        output: (List<String>) -> Unit
    ): CleaningReport {
        val detector = ColumnTypeSampler(onProgress)
        source.forEachRow(detector::add)

        val header = detector.header ?: return CleaningReport(0, 0, 0, 0, 0)
        output(header)

        if (detector.rowCount == 0) {
            return CleaningReport(0, 0, 0, 0, 0)
        }

        val columns = planColumns(header, detector, options)
        val stats = CleaningStats()
        val rowCleaner = RowCleaner(options, columns, stats)

        val deduplicator = RowDeduplicator(options, header) { row, rowIndex ->
            validateUrls(row, rowIndex, columns, options, stats)
            stats.rowsOut++
            output(row)
        }

        var isHeader = true

        source.forEachRow { row ->
            if (isHeader) {
                isHeader = false
                return@forEachRow
            }

            val rowIndex = stats.rowsIn++
            val cleaned = rowCleaner.clean(row, rowIndex)

            if (cleaned != null) {
                deduplicator.add(cleaned, rowIndex)
            }

            if (stats.rowsIn % PROGRESS_INTERVAL == 0) {
                onProgress(stats.rowsIn)
            }
        }

        deduplicator.finish()
        return buildReport(columns, stats, deduplicator)
    }

    /** In-memory version of [clean], for small tables. */
    fun clean(
        rows: List<List<String>>,
        options: CleaningOptions
    ): Pair<List<List<String>>, CleaningReport> {
        val result = ArrayList<List<String>>(rows.size)
        val report = clean(rows.asTableSource(), options) { result.add(it) }
        return result to report
    }

    private fun planColumns(
        header: List<String>,
        sampler: ColumnTypeSampler,
        options: CleaningOptions
    ): List<ColumnPlan> {
        return header.mapIndexed { index, name ->
            val rule = options.columnRules[name]

            // An explicit type chosen by the user always wins over detection.
            val type = when {
                rule?.skip == true -> ColumnType.TEXT
                rule?.expectedType != null -> rule.expectedType
                else -> TypeDetector.detect(sampler.samples(index))
            }

            ColumnPlan(index, name, type, rule, options)
        }
    }

    /** URL is the only detected type without its own normalizer, so it is only validated. */
    private fun validateUrls(
        row: List<String>,
        rowIndex: Int,
        columns: List<ColumnPlan>,
        options: CleaningOptions,
        stats: CleaningStats
    ) {
        if (!options.flagInvalidCells) {
            return
        }

        for (column in columns) {
            if (column.isSkipped || column.type != ColumnType.URL) {
                continue
            }

            val value = row.getOrElse(column.index) { "" }

            if (value.isNotBlank() && !TypeDetector.matches(ColumnType.URL, value)) {
                stats.addInvalidCell(
                    InvalidCell(rowIndex, column.name, value, ColumnType.URL, "invalid URL format")
                )
            }
        }
    }

    private fun buildReport(
        columns: List<ColumnPlan>,
        stats: CleaningStats,
        deduplicator: RowDeduplicator
    ): CleaningReport {
        val detectedTypes = LinkedHashMap<String, ColumnType>()
        columns.forEach { detectedTypes[it.name] = it.type }

        return CleaningReport(
            rowsIn = stats.rowsIn,
            rowsOut = stats.rowsOut,
            duplicatesRemoved = deduplicator.exactRemoved + deduplicator.fuzzyRemoved,
            emptyRowsRemoved = stats.emptyRowsRemoved,
            cellsFilled = stats.cellsFilled,
            exactDuplicatesRemoved = deduplicator.exactRemoved,
            fuzzyDuplicatesRemoved = deduplicator.fuzzyRemoved,
            similarityDedupeSkipped = deduplicator.similaritySkipped,
            unwantedCharsRemoved = stats.unwantedCharsRemoved,
            replacementsMade = stats.replacementsMade,
            calculatedCellsFilled = stats.calculatedCellsFilled,
            detectedTypes = detectedTypes,
            invalidCells = stats.invalidCells,
            invalidCellCount = stats.invalidCellCount,
            replaceRulesStopped = stats.replaceRulesStopped,
            invalidEmails = stats.invalidEmails,
            invalidPhones = stats.invalidPhones,
            phonesNormalized = stats.phonesNormalized,
            datesStandardized = stats.datesStandardized,
            datesUnparseable = stats.datesUnparseable,
            currencyCellsCleaned = stats.currencyCellsCleaned,
            invalidNumericValues = stats.invalidNumericValues,
            booleansNormalized = stats.booleansNormalized,
            missingValuesFound = stats.missingValuesFound,
            missingValuesFilled = stats.missingValuesFilled,
            missingValuesFlagged = stats.missingValuesFlagged,
            rowsRemovedForMissingValues = stats.rowsRemovedForMissingValues,
            rowsRemovedForInvalidValues = stats.rowsRemovedForInvalidValues,
            changeLog = stats.changeLog
        )
    }

    /** First pass: keeps the header and a small sample of non-blank values per column. */
    private class ColumnTypeSampler(private val onProgress: (Int) -> Unit) {
        var header: List<String>? = null
            private set

        var rowCount = 0
            private set

        private var values: List<MutableList<String>> = emptyList()

        fun add(row: List<String>) {
            if (header == null) {
                header = row.toList()
                values = List(row.size) { ArrayList() }
                return
            }

            rowCount++

            values.forEachIndexed { index, samples ->
                if (samples.size < TypeDetector.SAMPLE_SIZE) {
                    val value = row.getOrElse(index) { "" }

                    if (value.isNotBlank()) {
                        samples.add(value)
                    }
                }
            }

            if (rowCount % PROGRESS_INTERVAL == 0) {
                onProgress(0)
            }
        }

        fun samples(index: Int): List<String> {
            return values[index]
        }
    }
}
