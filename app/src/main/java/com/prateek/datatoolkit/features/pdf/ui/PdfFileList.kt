package com.prateek.datatoolkit.features.pdf.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.ui.formatSize
import com.prateek.datatoolkit.databinding.ItemPdfFileBinding
import com.prateek.datatoolkit.features.pdf.data.PdfInput

/** Shows the selected files, with buttons to reorder and remove them. */
internal class PdfFileList(
    private val container: LinearLayout,
    private val onMove: (input: PdfInput, offset: Int) -> Unit,
    private val onRemove: (input: PdfInput) -> Unit
) {
    fun show(files: List<PdfInput>, canReorder: Boolean, isEnabled: Boolean) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(container.context)

        files.forEachIndexed { index, input ->
            val row = ItemPdfFileBinding.inflate(inflater, container, false)

            row.tvPosition.text = (index + 1).toString()
            row.tvName.text = input.name
            row.tvDetails.text = details(input)

            val reorderVisibility = if (canReorder) {
                View.VISIBLE
            } else {
                View.GONE
            }
            row.btnUp.visibility = reorderVisibility
            row.btnDown.visibility = reorderVisibility

            setEnabled(row.btnUp, isEnabled && index > 0)
            setEnabled(row.btnDown, isEnabled && index < files.lastIndex)
            setEnabled(row.btnRemove, isEnabled)

            row.btnUp.setOnClickListener { onMove(input, -1) }
            row.btnDown.setOnClickListener { onMove(input, 1) }
            row.btnRemove.setOnClickListener { onRemove(input) }

            container.addView(row.root)
        }
    }

    private fun details(input: PdfInput): String {
        val size = formatSize(input.sizeBytes)
        val pages = input.pageCount ?: return size
        val label = container.resources.getQuantityString(R.plurals.pdf_pages, pages, pages)

        return "$label  •  $size"
    }

    private fun setEnabled(view: View, isEnabled: Boolean) {
        view.isEnabled = isEnabled
        view.alpha = if (isEnabled) {
            1f
        } else {
            0.3f
        }
    }
}
