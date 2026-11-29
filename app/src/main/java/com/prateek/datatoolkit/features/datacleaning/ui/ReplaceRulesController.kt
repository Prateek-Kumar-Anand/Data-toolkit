package com.prateek.datatoolkit.features.datacleaning.ui

import android.util.TypedValue
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.ui.dp
import com.prateek.datatoolkit.features.datacleaning.domain.ReplaceRule

/** Builds the find and replace rule cards and reads them back as [ReplaceRule]s. */
internal class ReplaceRulesController(private val container: LinearLayout) {
    private val context = container.context
    private val views = FormViews(context)
    private val rows = ArrayList<Row>()

    /** The controls of one rule card. */
    private class Row(
        val find: EditText,
        val replace: EditText,
        val regex: CheckBox,
        val ignoreCase: CheckBox,
        val column: Spinner
    )

    fun addRule(columns: List<String>) {
        val card = views.card()

        val header = views.horizontal()
        val title = context.getString(R.string.cleaning_rule, (rows.size + 1).toString())
        header.addView(
            views.label(title, R.color.text_secondary, 11.5f, isBold = true),
            views.weighted(1f)
        )
        val removeButton = removeButton()
        header.addView(removeButton)
        card.addView(header)

        val fields = views.horizontal(topMargin = 8)
        val find = views.input(context.getString(R.string.cleaning_find_hint))
        val replace = views.input(context.getString(R.string.cleaning_replace_hint))
        fields.addView(find, views.weighted(1f).apply { marginEnd = context.dp(6) })
        fields.addView(replace, views.weighted(1f).apply { marginStart = context.dp(6) })
        card.addView(fields)

        val checks = views.horizontal(topMargin = 2)
        val regex = views.checkBox(context.getString(R.string.cleaning_regex))
        val ignoreCase = views.checkBox(context.getString(R.string.cleaning_ignore_case))
        checks.addView(regex)
        checks.addView(ignoreCase)
        card.addView(checks)

        val column = views.spinner(
            listOf(context.getString(R.string.cleaning_all_columns)) + columns.take(MAX_COLUMN_OPTIONS)
        )
        card.addView(column, views.matchWidth(topMargin = 6))

        val row = Row(find, replace, regex, ignoreCase, column)
        rows.add(row)
        container.addView(card)

        removeButton.setOnClickListener {
            container.removeView(card)
            rows.remove(row)
        }
    }

    fun collect(): List<ReplaceRule> {
        return rows.mapNotNull { row ->
            val find = row.find.text.toString()

            if (find.isEmpty()) {
                return@mapNotNull null
            }

            // Position 0 is "All columns".
            val columnName = if (row.column.selectedItemPosition <= 0) {
                null
            } else {
                row.column.selectedItem as? String
            }

            ReplaceRule(
                find = find,
                replaceWith = row.replace.text.toString(),
                isRegex = row.regex.isChecked,
                ignoreCase = row.ignoreCase.isChecked,
                column = columnName
            )
        }
    }

    private fun removeButton(): TextView {
        val label = context.getString(R.string.cleaning_remove)

        return views.label(label, R.color.error, 12f, isBold = true).apply {
            setPadding(context.dp(6), context.dp(2), context.dp(6), context.dp(2))
            isClickable = true
            isFocusable = true

            val value = TypedValue()
            context.theme.resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,
                value,
                true
            )
            setBackgroundResource(value.resourceId)
        }
    }

    private companion object {
        const val MAX_COLUMN_OPTIONS = 500
    }
}
