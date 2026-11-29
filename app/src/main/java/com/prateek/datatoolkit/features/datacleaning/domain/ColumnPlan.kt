package com.prateek.datatoolkit.features.datacleaning.domain

/** Everything that is decided once per column, before any row is cleaned. */
internal class ColumnPlan(
    val index: Int,
    val name: String,
    val type: ColumnType,
    val rule: ColumnRule?,
    options: CleaningOptions
) {
    val isSkipped: Boolean = rule?.skip == true
    val invalidAction: InvalidAction = rule?.invalidAction ?: options.invalidAction
    val caseMode: CaseMode = rule?.standardizeCase ?: options.standardizeCase
    val range: Pair<Double?, Double?> = numericRange(name, rule)

    /**
     * Built-in range checks by column name (for example "Age" is 0..120), which can be overridden
     * per column. Unknown column names are not range checked.
     */
    private fun numericRange(columnName: String, rule: ColumnRule?): Pair<Double?, Double?> {
        if (rule?.numericMin != null || rule?.numericMax != null) {
            return rule.numericMin to rule.numericMax
        }

        val name = columnName.lowercase()

        fun nameContains(vararg words: String): Boolean {
            return words.any { it in name }
        }

        return when {
            nameContains("age") -> 0.0 to 120.0

            nameContains("salary", "income", "wage", "price", "amount", "cost", "fee", "revenue") -> {
                0.0 to null
            }

            nameContains("percent", "%") -> 0.0 to 100.0

            nameContains("quantity", "qty", "count", "stock") -> 0.0 to null

            else -> null to null
        }
    }
}
