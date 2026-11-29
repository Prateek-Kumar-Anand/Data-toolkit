package com.prateek.datatoolkit.features.datacleaning.ui

import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.math.MathEngine
import com.prateek.datatoolkit.core.ui.dp
import com.prateek.datatoolkit.features.datacleaning.domain.CalculatedColumnRule
import com.prateek.datatoolkit.features.datacleaning.domain.CaseMode
import com.prateek.datatoolkit.features.datacleaning.domain.ColumnRule
import com.prateek.datatoolkit.features.datacleaning.domain.ColumnType

/**
 * Builds one "per-column rules" card for each column and reads the cards back as [ColumnRule]s.
 *
 * Only the first [MAX_CARDS] columns get a card: building thousands of views for a very wide
 * table would freeze the screen.
 */
internal class ColumnRulesController(private val container: LinearLayout) {
    private val context = container.context
    private val views = FormViews(context)
    private val cards = ArrayList<Card>()
    private var renderedColumns: List<String> = emptyList()

    /** The controls of one column's card. */
    private class Card(
        val columnName: String,
        val skip: CheckBox,
        val case: Spinner,
        val type: Spinner,
        val fill: EditText,
        val calculation: CalculationControls
    )

    private class CalculationControls(
        val enabled: CheckBox,
        val columnA: Spinner,
        val operator: Spinner,
        val columnB: Spinner,
        val onlyIfBlank: CheckBox
    )

    fun render(columns: List<String>) {
        if (columns == renderedColumns) {
            return
        }

        renderedColumns = columns
        container.removeAllViews()
        cards.clear()

        columns.take(MAX_CARDS).forEach { column ->
            addCard(column, columns)
        }

        if (columns.size > MAX_CARDS) {
            val note = context.getString(R.string.cleaning_columns_limited, MAX_CARDS, columns.size)

            container.addView(
                views.label(note, R.color.text_secondary, 12f).apply {
                    setPadding(0, context.dp(10), 0, 0)
                }
            )
        }
    }

    fun collect(): Map<String, ColumnRule> {
        return cards.associate { card ->
            val rule = ColumnRule(
                skip = card.skip.isChecked,
                // Position 0 is "Default" or "Auto-detect", which means no override.
                standardizeCase = CASE_MODES.getOrNull(card.case.selectedItemPosition - 1),
                expectedType = COLUMN_TYPES.getOrNull(card.type.selectedItemPosition - 1),
                fillMissingWith = card.fill.text.toString().ifBlank { null },
                calculatedFrom = collectCalculation(card.calculation)
            )

            card.columnName to rule
        }
    }

    private fun addCard(column: String, allColumns: List<String>) {
        val card = views.card()

        card.addView(
            views.label(column, R.color.primary, 12.5f, isBold = true).apply {
                setBackgroundResource(R.drawable.bg_pill_muted)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
        )

        val skip = views.toggleRow(
            context.getString(R.string.cleaning_skip_column),
            context.getString(R.string.cleaning_skip_column_caption)
        )
        card.addView(skip.view, views.matchWidth(topMargin = 12))
        card.addView(views.divider())

        val overrides = views.horizontal()
        val case = views.spinner(listOf("Default", "None", "lower", "UPPER", "Title Case"))
        val type = views.spinner(
            listOf("Auto-detect", "Text (no validation)", "Number", "Email", "Phone", "URL", "Date")
        )
        views.addColumn(overrides, context.getString(R.string.cleaning_case_override), case)
        views.addColumn(overrides, context.getString(R.string.cleaning_type), type)
        card.addView(overrides)

        val fill = views.input(context.getString(R.string.cleaning_fill_column_hint))
        card.addView(fill, views.matchWidth(topMargin = 10))
        card.addView(views.divider())

        val calculation = addCalculationControls(card, allColumns.filter { it != column })

        container.addView(card)
        cards.add(Card(column, skip.checkBox, case, type, fill, calculation))
    }

    /** "Set this column from Column A [operator] Column B". */
    private fun addCalculationControls(card: LinearLayout, otherColumns: List<String>): CalculationControls {
        val enable = views.toggleRow(
            context.getString(R.string.cleaning_calculate_column),
            context.getString(R.string.cleaning_calculate_column_caption)
        )
        card.addView(enable.view)

        val options = listOf(context.getString(R.string.cleaning_select_column)) + otherColumns
        val columnA = views.spinner(options)
        val operator = views.spinner(OPERATORS.map { it.symbol })
        val columnB = views.spinner(options)

        val row = views.horizontal(topMargin = 8)
        views.addColumn(row, context.getString(R.string.cleaning_column_a), columnA)
        views.addColumn(row, context.getString(R.string.cleaning_operator), operator, weight = 0.6f)
        views.addColumn(row, context.getString(R.string.cleaning_column_b), columnB)
        card.addView(row)

        val onlyIfBlank = views.toggleRow(
            context.getString(R.string.cleaning_only_empty),
            context.getString(R.string.cleaning_only_empty_caption)
        )
        card.addView(onlyIfBlank.view, views.matchWidth(topMargin = 8))

        return CalculationControls(enable.checkBox, columnA, operator, columnB, onlyIfBlank.checkBox)
    }

    /** Returns null unless the toggle is on and both source columns are selected. */
    private fun collectCalculation(controls: CalculationControls): CalculatedColumnRule? {
        if (!controls.enabled.isChecked) {
            return null
        }

        val columnA = selectedColumn(controls.columnA) ?: return null
        val columnB = selectedColumn(controls.columnB) ?: return null
        val position = controls.operator.selectedItemPosition

        return CalculatedColumnRule(
            sourceColumnA = columnA,
            operator = OPERATORS.getOrElse(position) { MathEngine.Operator.MULTIPLY },
            sourceColumnB = columnB,
            overwriteExisting = !controls.onlyIfBlank.isChecked
        )
    }

    /** Position 0 is the "select" placeholder. */
    private fun selectedColumn(spinner: Spinner): String? {
        if (spinner.selectedItemPosition <= 0) {
            return null
        }

        return spinner.selectedItem as? String
    }

    private companion object {
        const val MAX_CARDS = 40

        val CASE_MODES = listOf(CaseMode.NONE, CaseMode.LOWER, CaseMode.UPPER, CaseMode.TITLE)

        val COLUMN_TYPES = listOf(
            ColumnType.TEXT,
            ColumnType.NUMBER,
            ColumnType.EMAIL,
            ColumnType.PHONE,
            ColumnType.URL,
            ColumnType.DATE
        )

        // Multiply comes first because "quantity × price" is the most common formula.
        val OPERATORS = listOf(
            MathEngine.Operator.MULTIPLY,
            MathEngine.Operator.ADD,
            MathEngine.Operator.SUBTRACT,
            MathEngine.Operator.DIVIDE
        )
    }
}
