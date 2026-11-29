package com.prateek.datatoolkit.features.datacleaning.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.ui.dp

/** A title, a caption and a checkbox on one line. */
internal class ToggleRow(val view: LinearLayout, val checkBox: CheckBox)

/** Builders for the form controls that Data Cleaning creates in code, in the app's style. */
internal class FormViews(private val context: Context) {
    fun card(): LinearLayout {
        return vertical().apply {
            setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14))
            background = drawable(R.drawable.bg_input_field)
            layoutParams = matchWidth(topMargin = 10)
        }
    }

    fun vertical(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = matchWidth()
        }
    }

    fun horizontal(topMargin: Int = 0): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = matchWidth(topMargin)
        }
    }

    /** Places [view] under a caption in a column that shares a row with other columns. */
    fun addColumn(row: LinearLayout, caption: String, view: View, weight: Float = 1f) {
        val column = vertical().apply {
            layoutParams = weighted(weight).apply {
                marginStart = context.dp(4)
                marginEnd = context.dp(4)
            }
        }

        column.addView(captionLabel(caption))
        column.addView(view)
        row.addView(column)
    }

    fun label(
        text: String,
        colorId: Int,
        sizeSp: Float,
        isBold: Boolean = false
    ): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(color(colorId))
            textSize = sizeSp

            if (isBold) {
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            }
        }
    }

    fun captionLabel(text: String): TextView {
        return label(text, R.color.text_secondary, 10.5f, isBold = true)
    }

    fun spinner(options: List<String>): Spinner {
        return Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
            background = drawable(R.drawable.bg_input_field)
            setPopupBackgroundResource(R.drawable.bg_input_field)
            layoutParams = matchWidth(topMargin = 4)
        }
    }

    fun input(hint: String): EditText {
        return EditText(context).apply {
            this.hint = hint
            setTextColor(color(R.color.text_primary))
            textSize = 13f
            background = drawable(R.drawable.bg_input_field)
            layoutParams = matchWidth()
        }
    }

    fun checkBox(text: String = ""): CheckBox {
        return CheckBox(context).apply {
            this.text = text
            textSize = 12.5f
            buttonTintList = ContextCompat.getColorStateList(context, R.color.primary)
        }
    }

    fun toggleRow(title: String, caption: String): ToggleRow {
        val row = horizontal()
        val texts = vertical().apply {
            layoutParams = weighted(1f)
        }

        texts.addView(label(title, R.color.text_primary, 13.5f, isBold = true))
        texts.addView(label(caption, R.color.text_secondary, 11f))

        val checkBox = checkBox()
        row.addView(texts)
        row.addView(checkBox)

        return ToggleRow(row, checkBox)
    }

    fun divider(): View {
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                context.dp(1)
            ).apply {
                topMargin = context.dp(10)
                bottomMargin = context.dp(10)
            }

            setBackgroundColor(color(R.color.stroke))
        }
    }

    fun matchWidth(topMargin: Int = 0): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            this.topMargin = context.dp(topMargin)
        }
    }

    fun weighted(weight: Float): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
    }

    fun color(id: Int): Int {
        return ContextCompat.getColor(context, id)
    }

    private fun drawable(id: Int): Drawable? {
        return ContextCompat.getDrawable(context, id)
    }
}
