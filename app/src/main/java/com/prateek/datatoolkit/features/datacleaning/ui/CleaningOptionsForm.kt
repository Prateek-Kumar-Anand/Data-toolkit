package com.prateek.datatoolkit.features.datacleaning.ui

import android.widget.ArrayAdapter
import android.widget.Spinner
import com.prateek.datatoolkit.databinding.ActivityDataCleaningBinding
import com.prateek.datatoolkit.features.datacleaning.domain.BooleanFormat
import com.prateek.datatoolkit.features.datacleaning.domain.CaseMode
import com.prateek.datatoolkit.features.datacleaning.domain.CleaningOptions
import com.prateek.datatoolkit.features.datacleaning.domain.ColumnRule
import com.prateek.datatoolkit.features.datacleaning.domain.DateOrderHint
import com.prateek.datatoolkit.features.datacleaning.domain.InvalidAction
import com.prateek.datatoolkit.features.datacleaning.domain.MissingValueStrategy
import com.prateek.datatoolkit.features.datacleaning.domain.ReplaceRule

/**
 * The global option controls of the screen: fills the drop-downs and reads the choices back as
 * [CleaningOptions]. Each list below pairs a label with its value, so the two cannot drift apart.
 */
internal class CleaningOptionsForm(private val binding: ActivityDataCleaningBinding) {
    private val caseModes = listOf(
        "None" to CaseMode.NONE,
        "lower case" to CaseMode.LOWER,
        "UPPER CASE" to CaseMode.UPPER,
        "Title Case" to CaseMode.TITLE
    )

    private val missingStrategies = listOf(
        "Leave blank" to MissingValueStrategy.NONE,
        "Fill with text below" to MissingValueStrategy.FILL,
        "Flag only (don't change)" to MissingValueStrategy.FLAG,
        "Remove the row" to MissingValueStrategy.REMOVE_ROW
    )

    private val invalidActions = listOf(
        "Flag only (don't change)" to InvalidAction.FLAG,
        "Blank the cell" to InvalidAction.BLANK,
        "Remove the row" to InvalidAction.REMOVE_ROW
    )

    private val dateOrders = listOf(
        "Auto (day first)" to DateOrderHint.AUTO,
        "Day first (DD-MM-YYYY)" to DateOrderHint.DAY_FIRST,
        "Month first (MM-DD-YYYY)" to DateOrderHint.MONTH_FIRST
    )

    private val booleanFormats = listOf(
        "Yes / No" to BooleanFormat.YES_NO,
        "True / False" to BooleanFormat.TRUE_FALSE,
        "1 / 0" to BooleanFormat.ONE_ZERO
    )

    fun bind() {
        fill(binding.spinnerCaseMode, caseModes)
        fill(binding.spinnerMissingValues, missingStrategies)
        fill(binding.spinnerInvalidAction, invalidActions)
        fill(binding.spinnerDateOrder, dateOrders)
        fill(binding.spinnerBooleanFormat, booleanFormats)
    }

    fun read(columnRules: Map<String, ColumnRule>, replaceRules: List<ReplaceRule>): CleaningOptions {
        val dedupeKeys = binding.etDedupeKeys.text.toString()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        return CleaningOptions(
            trimWhitespace = binding.cbTrim.isChecked,
            collapseInnerSpaces = binding.cbCollapse.isChecked,
            removeDuplicateRows = binding.cbDedupe.isChecked,
            standardizeCase = selected(binding.spinnerCaseMode, caseModes),
            removeEmptyRows = binding.cbEmptyRows.isChecked,
            removeUnwantedChars = binding.cbUnwantedChars.isChecked,
            fillMissingWith = binding.etFillMissing.text.toString().ifBlank { null },
            dedupeKeyColumns = dedupeKeys,
            fuzzyDedupe = binding.cbFuzzyDedupe.isChecked,
            fuzzySimilarityDedupe = binding.cbSimilarityDedupe.isChecked,
            columnRules = columnRules,
            replaceRules = replaceRules,
            flagInvalidCells = binding.cbFlagInvalid.isChecked,
            dateOrderHint = selected(binding.spinnerDateOrder, dateOrders),
            booleanOutputFormat = selected(binding.spinnerBooleanFormat, booleanFormats),
            invalidAction = selected(binding.spinnerInvalidAction, invalidActions),
            missingValueStrategy = selected(binding.spinnerMissingValues, missingStrategies)
        )
    }

    private fun <T> fill(spinner: Spinner, options: List<Pair<String, T>>) {
        spinner.adapter = ArrayAdapter(
            spinner.context,
            android.R.layout.simple_spinner_dropdown_item,
            options.map { it.first }
        )
    }

    private fun <T> selected(spinner: Spinner, options: List<Pair<String, T>>): T {
        val position = spinner.selectedItemPosition.coerceIn(options.indices)
        return options[position].second
    }
}
