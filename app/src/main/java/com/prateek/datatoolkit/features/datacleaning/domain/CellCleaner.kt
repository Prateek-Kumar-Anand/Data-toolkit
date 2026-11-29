package com.prateek.datatoolkit.features.datacleaning.domain

/**
 * Cleans a single cell: find/replace, whitespace and case, then the normalizer that matches the
 * column's type.
 *
 * A normalizer either produces a value it is sure about, or leaves the cell unchanged and reports
 * the problem. It never guesses.
 */
internal class CellCleaner(
    private val options: CleaningOptions,
    private val stats: CleaningStats
) {
    private val replacer = TextReplacer(options.replaceRules, stats)

    /** Collects the result for one cell, including whether its row has to be removed. */
    class Result(val value: String, val removeRow: Boolean)

    private class CellContext(val rowIndex: Int, val column: ColumnPlan) {
        var removeRow = false
    }

    fun clean(raw: String, rowIndex: Int, column: ColumnPlan): Result {
        val context = CellContext(rowIndex, column)
        var value = normalizeText(raw, column)

        if (value.isNotBlank()) {
            value = normalizeByType(value, context)
            checkNumericRange(value, context)
        }

        return Result(value, context.removeRow)
    }

    private fun normalizeText(raw: String, column: ColumnPlan): String {
        var value = replacer.apply(raw, column.name)

        if (options.removeUnwantedChars) {
            val lengthBefore = value.length

            value = value.filter {
                it.isLetterOrDigit() || it.isWhitespace() || it in ALLOWED_PUNCTUATION
            }

            stats.unwantedCharsRemoved += lengthBefore - value.length
        }

        if (options.trimWhitespace) {
            value = value.trim()
        }

        if (options.collapseInnerSpaces) {
            value = value.replace(WHITESPACE_RUN, " ")
        }

        // Changing the case of an email, date or amount could change its meaning, so case
        // standardization applies to plain text columns only.
        if (column.type == ColumnType.TEXT) {
            value = applyCase(value, column.caseMode)
        }

        return value
    }

    private fun normalizeByType(value: String, context: CellContext): String {
        return when (context.column.type) {
            ColumnType.EMAIL -> normalizeEmail(value, context)
            ColumnType.PHONE -> normalizePhone(value, context)
            ColumnType.DATE -> normalizeDate(value, context)
            ColumnType.CURRENCY -> normalizeCurrency(value, context)
            ColumnType.BOOLEAN -> normalizeBoolean(value, context)
            else -> value
        }
    }

    private fun normalizeEmail(value: String, context: CellContext): String {
        if (!options.normalizeEmails) {
            return value
        }

        val cleaned = value.trim().lowercase()

        if (TypeDetector.matches(ColumnType.EMAIL, cleaned)) {
            log(context, value, cleaned, "email normalized")
            return cleaned
        }

        stats.invalidEmails++
        markInvalid(context, value, "invalid email format")
        return blankIfRequested(value, context, "invalid email blanked")
    }

    private fun normalizePhone(value: String, context: CellContext): String {
        if (!options.normalizePhones) {
            return value
        }

        val normalized = PhoneNormalizer.normalize(value)

        if (normalized != null) {
            if (normalized != value) {
                stats.phonesNormalized++
                log(context, value, normalized, "phone normalized to 10 digits")
            }

            return normalized
        }

        stats.invalidPhones++
        markInvalid(context, value, "not a valid 10-digit phone number")
        return blankIfRequested(value, context, "invalid phone blanked")
    }

    private fun normalizeDate(value: String, context: CellContext): String {
        if (!options.standardizeDates) {
            return value
        }

        val normalized = DateNormalizer.normalize(value, options.dateOrderHint)

        if (normalized != null) {
            if (normalized != value) {
                stats.datesStandardized++
                log(context, value, normalized, "date standardized to YYYY-MM-DD")
            }

            return normalized
        }

        stats.datesUnparseable++
        markInvalid(context, value, "unrecognized date format")
        return blankIfRequested(value, context, "unparseable date blanked")
    }

    private fun normalizeCurrency(value: String, context: CellContext): String {
        if (!options.cleanCurrency) {
            return value
        }

        val normalized = CurrencyNormalizer.normalize(value)

        if (normalized == null) {
            stats.invalidNumericValues++
            markInvalid(context, value, "not a valid currency amount")
            return value
        }

        if (normalized != value) {
            stats.currencyCellsCleaned++
            log(context, value, normalized, "currency cleaned to numeric")
        }

        return normalized
    }

    private fun normalizeBoolean(value: String, context: CellContext): String {
        if (!options.normalizeBooleans) {
            return value
        }

        val normalized = BooleanNormalizer.normalize(value, options.booleanOutputFormat)

        if (normalized == null) {
            markInvalid(context, value, "unrecognized boolean value")
            return value
        }

        if (normalized != value) {
            stats.booleansNormalized++
            log(context, value, normalized, "boolean normalized")
        }

        return normalized
    }

    /** Checks numbers, and cleaned amounts, against the column's expected range. */
    private fun checkNumericRange(value: String, context: CellContext) {
        val type = context.column.type
        val isNumeric = type == ColumnType.NUMBER || type == ColumnType.CURRENCY

        if (!isNumeric || !options.validateNumericRanges) {
            return
        }

        val number = value.toDoubleOrNull() ?: return
        val (min, max) = context.column.range
        val isBelow = min != null && number < min
        val isAbove = max != null && number > max

        if (!isBelow && !isAbove) {
            return
        }

        stats.invalidNumericValues++

        val lowest = min?.let(::formatLimit) ?: "-∞"
        val highest = max?.let(::formatLimit) ?: "∞"
        val reason = "out of expected range ($lowest..$highest)"

        markInvalid(context, value, reason, ColumnType.NUMBER)
    }

    private fun markInvalid(
        context: CellContext,
        value: String,
        reason: String,
        type: ColumnType = context.column.type
    ) {
        stats.addInvalidCell(InvalidCell(context.rowIndex, context.column.name, value, type, reason))

        if (context.column.invalidAction == InvalidAction.REMOVE_ROW) {
            context.removeRow = true
        }
    }

    private fun blankIfRequested(value: String, context: CellContext, reason: String): String {
        if (context.column.invalidAction != InvalidAction.BLANK) {
            return value
        }

        log(context, value, "", reason)
        return ""
    }

    private fun log(context: CellContext, before: String, after: String, reason: String) {
        stats.logChange(context.rowIndex, context.column.name, before, after, reason)
    }

    private fun formatLimit(value: Double): String {
        return if (value == Math.floor(value) && !value.isInfinite()) {
            value.toLong().toString()
        } else {
            value.toString()
        }
    }

    private fun applyCase(value: String, mode: CaseMode): String {
        return when (mode) {
            CaseMode.LOWER -> value.lowercase()
            CaseMode.UPPER -> value.uppercase()
            CaseMode.TITLE -> value.split(" ").joinToString(" ", transform = ::capitalizeWord)
            CaseMode.NONE -> value
        }
    }

    private fun capitalizeWord(word: String): String {
        if (word.isEmpty()) {
            return word
        }

        return word[0].uppercase() + word.drop(1).lowercase()
    }

    private companion object {
        // Kept by "remove unwanted characters", along with letters, digits and whitespace.
        const val ALLOWED_PUNCTUATION = ".,;:!?()'\"-_/@%&$#*+"

        val WHITESPACE_RUN = Regex("\\s+")
    }
}
