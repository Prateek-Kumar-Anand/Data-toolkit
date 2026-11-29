package com.prateek.datatoolkit.features.datacleaning.domain

/**
 * Applies the user's find/replace rules.
 *
 * A user-typed regular expression can be extremely slow on certain input, and Java's regex engine
 * has no timeout. Each match therefore has a time limit, and once slow matches have used up the
 * total budget, regex rules are switched off for the rest of the run. Normal, fast matches do not
 * count against the budget, so large files are processed completely.
 */
internal class TextReplacer(
    private val rules: List<ReplaceRule>,
    private val stats: CleaningStats
) {
    private val compiled = HashMap<ReplaceRule, Regex?>()
    private var slowNanosUsed = 0L

    fun apply(value: String, columnName: String): String {
        var result = value

        for (rule in rules) {
            if (rule.column != null && rule.column != columnName) {
                continue
            }

            val before = result

            result = if (rule.isRegex) {
                replaceRegex(result, rule)
            } else {
                result.replace(rule.find, rule.replaceWith, ignoreCase = rule.ignoreCase)
            }

            if (result != before) {
                stats.replacementsMade++
            }
        }

        return result
    }

    private fun replaceRegex(value: String, rule: ReplaceRule): String {
        val regex = compiled.getOrPut(rule) {
            val regexOptions = if (rule.ignoreCase) {
                setOf(RegexOption.IGNORE_CASE)
            } else {
                emptySet()
            }
            runCatching { Regex(rule.find, regexOptions) }.getOrNull()
        }

        if (regex == null) {
            return value
        }

        if (slowNanosUsed >= TOTAL_SLOW_BUDGET_NANOS) {
            stats.replaceRulesStopped = true
            return value
        }

        val start = System.nanoTime()
        val input = DeadlineCharSequence(value, start + PER_MATCH_BUDGET_NANOS)
        val result = runCatching { regex.replace(input, rule.replaceWith) }.getOrDefault(value)
        val elapsed = System.nanoTime() - start

        if (elapsed >= SLOW_MATCH_NANOS) {
            slowNanosUsed += elapsed
        }

        return result
    }

    /** Aborts a running regex match after the deadline, by throwing from [get]. */
    private class DeadlineCharSequence(
        private val inner: CharSequence,
        private val deadlineNanos: Long
    ) : CharSequence {
        private var reads = 0

        override val length: Int
            get() {
                return inner.length
            }

        override fun get(index: Int): Char {
            reads++

            if ((reads and 0x3FFF) == 0 && System.nanoTime() > deadlineNanos) {
                throw IllegalStateException("regex time budget exceeded")
            }

            return inner[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
            return DeadlineCharSequence(inner.subSequence(startIndex, endIndex), deadlineNanos)
        }

        override fun toString(): String {
            return inner.toString()
        }
    }

    private companion object {
        const val PER_MATCH_BUDGET_NANOS = 500_000_000L
        const val SLOW_MATCH_NANOS = 10_000_000L
        const val TOTAL_SLOW_BUDGET_NANOS = 4_000_000_000L
    }
}
