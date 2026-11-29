package com.prateek.datatoolkit.features.datacleaning.domain

/** Lightweight, dependency-free detection/validation for common column data types. */
object TypeDetector {
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val URL_REGEX = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

    private val DATE_REGEX = Regex(
        "^\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}$" +
            "|^\\d{1,2}[\\s-]+[A-Za-z]{3,9}[\\s,-]+\\d{2,4}$" +
            "|^[A-Za-z]{3,9}[\\s,]+\\d{1,2},?\\s+\\d{2,4}$",
        RegexOption.IGNORE_CASE
    )

    private val NUMBER_REGEX = Regex("^-?\\d+([.,]\\d+)?$")
    private val PHONE_REGEX = Regex("^\\+?[\\d\\s().-]{7,15}$")

    private val CURRENCY_REGEX = Regex(
        "^\\(?[₹$€£]\\s?-?\\d[\\d,]*(\\.\\d+)?\\)?$" +
            "|^\\(?-?\\d[\\d,]*(\\.\\d+)?\\)?\\s?(INR|USD|EUR|GBP|Rs\\.?)$",
        RegexOption.IGNORE_CASE
    )

    private val BOOLEAN_REGEX = Regex("^(yes|no|y|n|true|false|t|f)$", RegexOption.IGNORE_CASE)

    // Order matters: more specific patterns are checked before very permissive ones (e.g. a
    // date or boolean value should never get misread as a generic "number" or "phone").
    private val CHECKS = listOf(
        ColumnType.EMAIL to EMAIL_REGEX,
        ColumnType.URL to URL_REGEX,
        ColumnType.DATE to DATE_REGEX,
        ColumnType.BOOLEAN to BOOLEAN_REGEX,
        ColumnType.CURRENCY to CURRENCY_REGEX,
        ColumnType.NUMBER to NUMBER_REGEX,
        ColumnType.PHONE to PHONE_REGEX
    )

    const val SAMPLE_SIZE = 50

    /** Samples up to 50 non-blank values and picks the type at least 80% of them match. */
    fun detect(values: List<String>): ColumnType {
        val sample = values.map { it.trim() }.filter { it.isNotEmpty() }.take(SAMPLE_SIZE)
        if (sample.isEmpty()) {
            return ColumnType.TEXT
        }

        val best = CHECKS
            .map { (type, regex) -> type to sample.count { regex.matches(it) }.toDouble() / sample.size }
            .filter { it.second >= 0.8 }
            .maxByOrNull { it.second }
        return best?.first ?: ColumnType.TEXT
    }

    fun matches(type: ColumnType, value: String): Boolean {
        return when (type) {
            ColumnType.TEXT -> true
            ColumnType.EMAIL -> EMAIL_REGEX.matches(value.trim())
            ColumnType.URL -> URL_REGEX.matches(value.trim())
            ColumnType.DATE -> DATE_REGEX.matches(value.trim())
            ColumnType.NUMBER -> NUMBER_REGEX.matches(value.trim())
            ColumnType.PHONE -> PHONE_REGEX.matches(value.trim())
            ColumnType.CURRENCY -> CURRENCY_REGEX.matches(value.trim())
            ColumnType.BOOLEAN -> BOOLEAN_REGEX.matches(value.trim())
        }
    }
}
