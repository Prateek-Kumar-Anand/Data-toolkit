package com.prateek.datatoolkit.features.invoice.ui

import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.database.AppDatabase
import com.prateek.datatoolkit.core.database.CacheManager
import com.prateek.datatoolkit.core.database.ProcessedItem
import com.prateek.datatoolkit.core.image.SafeBitmap
import com.prateek.datatoolkit.core.io.CameraCapture
import com.prateek.datatoolkit.core.io.displayNameOf
import com.prateek.datatoolkit.core.storage.OutputStorage
import com.prateek.datatoolkit.core.storage.StoragePermissionHelper
import com.prateek.datatoolkit.core.ui.dp
import com.prateek.datatoolkit.core.ui.enableInnerScroll
import com.prateek.datatoolkit.core.ui.formatDuration
import com.prateek.datatoolkit.databinding.ActivityInvoiceOcrBinding
import com.prateek.datatoolkit.features.excel.data.ExcelCsvHelper
import com.prateek.datatoolkit.features.invoice.domain.CoreInvoiceFields
import com.prateek.datatoolkit.features.invoice.domain.InvoiceLineItem
import com.prateek.datatoolkit.features.invoice.domain.InvoiceParser
import com.prateek.datatoolkit.features.invoice.domain.ParsedInvoice
import com.prateek.datatoolkit.features.ocr.data.OcrHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Invoice & Receipt OCR: photograph or pick invoices/receipts, run the same on-device ML Kit
 * recognizer [OcrHelper] already used by the plain OCR screen, then run [InvoiceParser] over
 * the recognized text to pull out company / invoice number / date / customer / line items /
 * subtotal / tax / total. Every field stays editable before it's added to this session's
 * batch, which can then be exported to Excel/CSV in one go - built for a freelancer
 * processing a stack of client invoices/receipts at once.
 */
class InvoiceOcrActivity : AppCompatActivity() {
    private lateinit var binding: ActivityInvoiceOcrBinding
    private lateinit var cache: CacheManager
    private lateinit var db: AppDatabase

    private val batch = mutableListOf<ParsedInvoice>()

    // Field name -> its live EditText, for whatever this scan detected beyond the seven core
    // boxes above (GSTIN, CGST/SGST, discount, payment mode, table number, ...). Rebuilt on
    // every populateFields()/clearFields() call since the set of fields differs per scan.
    private val extraFieldRows = mutableListOf<Pair<String, EditText>>()

    private val camera = CameraCapture(this, "invoice") { uri -> processSingle(uri) }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            processSingle(uri)
        }
    }

    private val pickBatch = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            processBatch(uris)
        }
    }

    // Auto-save (Downloads/Output/Invoices/) needs WRITE_EXTERNAL_STORAGE on API 24-28 only;
    // see StoragePermissionHelper.
    private val storagePermission = StoragePermissionHelper(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInvoiceOcrBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.etItems.enableInnerScroll()
        cache = CacheManager(this)
        db = AppDatabase.get(this)

        binding.btnCamera.setOnClickListener { camera.launch() }
        binding.btnGallery.setOnClickListener { pickImage.launch("image/*") }
        binding.btnBatchPick.setOnClickListener { pickBatch.launch("image/*") }
        binding.btnAddToBatch.setOnClickListener { addCurrentFieldsToBatch() }
        binding.btnExportCsv.setOnClickListener { exportTo(asXlsx = false) }
        binding.btnExportXlsx.setOnClickListener { exportTo(asXlsx = true) }

        renderBatch()
        renderHistory()
    }

    // ---- Single-image scan: OCR + parse, then let the user review/edit before adding ---------

    private fun processSingle(uri: Uri) {
        setBusy(true)
        clearFields()
        binding.tvStatus.text = getString(R.string.invoice_recognizing_text_2)
        binding.progressBar.max = 100
        binding.progressBar.progress = 0

        lifecycleScope.launch {
            val start = System.currentTimeMillis()

            try {
                val bitmap = withContext(Dispatchers.IO) {
                    SafeBitmap.decode(this@InvoiceOcrActivity, uri)
                } ?: throw IllegalStateException("Could not decode the selected image")

                binding.ivPreview.setImageBitmap(bitmap)

                val results = OcrHelper.recognizeBatch(listOf(bitmap)) { done, total ->
                    binding.progressBar.progress = (done * 100) / total
                    binding.tvStatus.text = getString(R.string.invoice_recognizing_text, (done * 100) / total)
                }
                binding.tvStatus.text = getString(R.string.invoice_parsing_invoice_fields)
                val ocrResult = results.first()
                // Passing the full OcrResult (not just its flattened text) lets the parser
                // detect the item table's structure from where words actually sit on the
                // receipt - see ReceiptTableDetector.
                val parsed = InvoiceParser.parse(ocrResult, sourceLabel = displayNameOf(uri))
                binding.progressBar.progress = 100

                populateFields(parsed)
                val quality = qualityOf(parsed)
                val durationMs = System.currentTimeMillis() - start
                val statusLine = if (parsed.hasAnyDetectedField()) {
                    "Done — review the fields below, then \"Add to Batch\" (detected ${quality}% of key fields)"
                } else {
                    "Recognized the text, but couldn't confidently detect invoice fields — fill them in manually below"
                }
                val notes = buildList {
                    if (parsed.calculatedFields.isNotEmpty()) {
                        val shown = parsed.calculatedFields.take(4).joinToString(", ")
                        val extra = parsed.calculatedFields.size - 4
                        add("Auto-calculated: $shown" + if (extra > 0) " (+$extra more)" else "")
                    }

                    if (parsed.itemsValidationNote.isNotBlank()) {
                        add(parsed.itemsValidationNote)
                    }

                    if (parsed.totalsValidationNote.isNotBlank()) {
                        add(parsed.totalsValidationNote)
                    }
                }
                binding.tvStatus.text = if (notes.isNotEmpty()) {
                    "$statusLine\n${notes.joinToString("\n")}"
                } else {
                    statusLine
                }
                binding.btnAddToBatch.isEnabled = true

                recordScan(uri.toString(), displayNameOf(uri), ocrResult.text, quality, "SUCCESS", durationMs)
            } catch (e: Throwable) {
                binding.tvStatus.text = getString(R.string.invoice_scan_failed, e.message)
                recordScan(
                    uri.toString(),
                    displayNameOf(uri),
                    "",
                    0,
                    "FAILED",
                    System.currentTimeMillis() - start
                )
            } finally {
                setBusy(false)
            }
        }
    }

    // ---- Batch scan: OCR + parse every picked image, adding each straight to the batch -------

    private fun processBatch(uris: List<Uri>) {
        setBusy(true)
        clearFields()
        binding.progressBar.max = 100
        binding.progressBar.progress = 0
        binding.tvStatus.text = getString(R.string.invoice_processing_of_2, uris.size)

        lifecycleScope.launch {
            var added = 0
            // Tracks the previous iteration's decoded bitmap so it can be freed once the
            // ImageView (and OCR) have moved on to the next one - see the recycle() call below.
            var previousBitmap: android.graphics.Bitmap? = null

            for ((index, uri) in uris.withIndex()) {
                val start = System.currentTimeMillis()

                try {
                    val bitmap = withContext(Dispatchers.IO) {
                        SafeBitmap.decode(this@InvoiceOcrActivity, uri)
                    } ?: throw IllegalStateException("Could not decode image ${index + 1}")

                    binding.ivPreview.setImageBitmap(bitmap)
                    // The ImageView now shows `bitmap`, not whatever the previous iteration
                    // decoded, so that one is safe to free. A full-resolution photo can easily be
                    // tens of MB; without this, a batch of many receipts keeps every image decoded
                    // so far alive at once (pending GC) instead of one at a time, and a large
                    // enough batch risks an OutOfMemoryError. The very last bitmap is deliberately
                    // left un-recycled, same as the single-image scan - it's still on screen once
                    // the batch finishes.
                    previousBitmap?.recycle()
                    previousBitmap = bitmap

                    val result = OcrHelper.recognize(bitmap)
                    val parsed = InvoiceParser.parse(result, sourceLabel = displayNameOf(uri))
                    batch.add(parsed)
                    added++
                    recordScan(
                        uri.toString(),
                        displayNameOf(uri),
                        result.text,
                        qualityOf(parsed),
                        "SUCCESS",
                        System.currentTimeMillis() - start
                    )
                } catch (e: Throwable) {
                    recordScan(
                        uri.toString(),
                        displayNameOf(uri),
                        "",
                        0,
                        "FAILED",
                        System.currentTimeMillis() - start
                    )
                }

                val pct = ((index + 1) * 100) / uris.size
                binding.progressBar.progress = pct
                binding.tvStatus.text = getString(R.string.invoice_processing_of, index + 1, uris.size, pct)
            }

            binding.tvStatus.text = getString(R.string.invoice_batch_scan_done_of, added, uris.size)
            renderBatch()
            renderHistory()
            setBusy(false)
        }
    }

    private fun qualityOf(parsed: ParsedInvoice): Int {
        val fields = listOf(
            parsed.company,
            parsed.invoiceNumber,
            parsed.date,
            parsed.customerName,
            parsed.total
        )
        val detected = fields.count { it.isNotBlank() }
        return (detected * 100) / fields.size
    }

    // ---- Card 2: populate / read / clear the editable fields ---------------------------------

    private var lastParsedRawForBatch: ParsedInvoice? = null

    private fun populateFields(parsed: ParsedInvoice) {
        lastParsedRawForBatch = parsed
        binding.etCompany.setText(parsed.company)
        binding.etInvoiceNumber.setText(parsed.invoiceNumber)
        binding.etDate.setText(parsed.date)
        binding.etCustomer.setText(parsed.customerName)
        binding.etItems.setText(itemsToText(parsed.items))
        binding.etSubtotal.setText(parsed.subtotal)
        binding.etTax.setText(parsed.tax)
        binding.etTotal.setText(parsed.total)
        renderExtraFields(parsed.extraFields)
    }

    private fun clearFields() {
        lastParsedRawForBatch = null
        binding.etCompany.setText("")
        binding.etInvoiceNumber.setText("")
        binding.etDate.setText("")
        binding.etCustomer.setText("")
        binding.etItems.setText("")
        binding.etSubtotal.setText("")
        binding.etTax.setText("")
        binding.etTotal.setText("")
        renderExtraFields(linkedMapOf())
        binding.btnAddToBatch.isEnabled = false
    }

    /** Rebuilds the "Other detected fields" section for whatever this scan found beyond the
     *  six core boxes - a different receipt format can mean a different set of rows every
     *  time, so this is built at runtime rather than laid out fixed in XML. */
    private fun renderExtraFields(extra: LinkedHashMap<String, String>) {
        binding.extraFieldsContainer.removeAllViews()
        extraFieldRows.clear()
        binding.tvExtraFieldsLabel.visibility = if (extra.isEmpty()) {
            View.GONE
        } else {
            View.VISIBLE
        }

        for ((label, value) in extra) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                    .apply { topMargin = dp(6) }
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(colorOf(R.color.text_secondary))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.4f)
            })
            val editText = EditText(this).apply {
                setText(value)
                textSize = 13f
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = ContextCompat.getDrawable(
                    this@InvoiceOcrActivity,
                    R.drawable.bg_input_field_focused
                )
                isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.6f)
                    .apply { marginStart = dp(6) }
            }
            row.addView(editText)
            binding.extraFieldsContainer.addView(row)
            extraFieldRows.add(label to editText)
        }
    }

    private fun itemsToText(items: List<InvoiceLineItem>): String {
        return items.joinToString("\n") {
            "${it.description} | ${it.quantity} | ${it.unitPrice} | ${it.amount}"
        }
    }

    /** Parses the "Item | Qty | Unit Price | Amount" text box back into line items. Every
     *  line is mapped strictly by pipe *position* - part 0 is always Item, part 1 always
     *  Quantity, part 2 always Unit Price, part 3 always Amount - regardless of how many
     *  parts a given line has. A line with fewer than 4 parts (typically one the user typed
     *  by hand rather than one [itemsToText] produced) just leaves the missing trailing
     *  column(s) blank; it never reassigns what *is* present to a different column based on
     *  the count, since which column got skipped would be a guess (e.g. a hand-typed
     *  "Coffee | 3.50" is Item + Qty with Unit Price/Amount blank - not Item + Amount, even
     *  though the latter also reads naturally - because inferring that from the count alone
     *  is exactly the kind of shifting this format needs to avoid). Quantity/Unit Price/
     *  Amount are also validated as numeric here, via the same [InvoiceParser.parseNumericValue]
     *  contract the OCR-driven [ReceiptTableDetector] path uses: a part that isn't a
     *  plausible number is left blank rather than kept as-is or moved to another cell. Row
     *  order matches the text box exactly, top to bottom. */
    private fun textToItems(text: String): List<InvoiceLineItem> {
        return text.lines().map { it.trim() }.filter { it.isNotBlank() }.map { line ->
            val parts = line.split("|").map { it.trim() }
            val qty = parts.getOrElse(1) { "" }
            val unitPrice = parts.getOrElse(2) { "" }
            val amount = parts.getOrElse(3) { "" }
            InvoiceLineItem(
                description = parts.getOrElse(0) { "" },
                quantity = if (InvoiceParser.parseNumericValue(qty) != null) qty else "",
                unitPrice = if (InvoiceParser.parseNumericValue(unitPrice) != null) unitPrice else "",
                amount = if (InvoiceParser.parseNumericValue(amount) != null) amount else ""
            )
        }
    }

    private fun addCurrentFieldsToBatch() {
        val entry = ParsedInvoice(
            items = textToItems(binding.etItems.text.toString()),
            sourceLabel = lastParsedRawForBatch?.sourceLabel.orEmpty(),
            rawText = lastParsedRawForBatch?.rawText.orEmpty()
        )
        entry.company = binding.etCompany.text.toString().trim()
        entry.invoiceNumber = binding.etInvoiceNumber.text.toString().trim()
        entry.date = binding.etDate.text.toString().trim()
        entry.customerName = binding.etCustomer.text.toString().trim()
        entry.subtotal = binding.etSubtotal.text.toString().trim()
        entry.tax = binding.etTax.text.toString().trim()
        entry.total = binding.etTotal.text.toString().trim()
        // Whatever extra fields were detected/edited for this scan - could be empty if
        // nothing beyond the six core fields was found on this particular receipt.
        for ((label, editText) in extraFieldRows) {
            val value = editText.text.toString().trim()
            if (value.isNotBlank()) {
                entry.fields[label] = value
            }
        }

        // Re-check items against totals using whatever the user ended up with here - they may
        // have hand-edited the items box, so the exported "Totals Check" column should reflect
        // what's actually being added, not the original OCR pass's now-possibly-stale result.
        val validation = InvoiceParser.validateItems(entry.items, entry.fields)
        entry.itemsValidationNote = validation.note
        entry.itemsNeedReview = validation.needsReview
        val totalsValidation = InvoiceParser.validateTotals(entry.fields)
        entry.totalsValidationNote = totalsValidation.note
        entry.totalsNeedReview = totalsValidation.needsReview
        batch.add(entry)
        renderBatch()
        clearFields()
        binding.tvStatus.text = getString(R.string.invoice_added_to_batch_total, batch.size)
        Toast.makeText(this, "Added to batch", Toast.LENGTH_SHORT).show()
    }

    // ---- Card 3: session batch list + export --------------------------------------------------

    private fun renderBatch() {
        binding.batchContainer.removeAllViews()
        binding.tvBatchEmptyState.visibility = if (batch.isEmpty()) {
            View.VISIBLE
        } else {
            View.GONE
        }
        binding.btnExportCsv.isEnabled = batch.isNotEmpty()
        binding.btnExportXlsx.isEnabled = batch.isNotEmpty()

        for ((index, invoice) in batch.withIndex()) {
            binding.batchContainer.addView(buildBatchRow(invoice, index))
        }
    }

    private fun buildBatchRow(invoice: ParsedInvoice, index: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = ContextCompat.getDrawable(this@InvoiceOcrActivity, R.drawable.bg_input_field)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
                .apply { topMargin = dp(8) }
        }
        val label = listOfNotNull(
            invoice.company.ifBlank { null },
            invoice.invoiceNumber.ifBlank { null },
            invoice.customerName.ifBlank { null },
            invoice.total.ifBlank { null }?.let { "$$it" }
        ).joinToString("  •  ").ifBlank { invoice.sourceLabel.ifBlank { "Invoice ${index + 1}" } }
        val icon = if (invoice.itemsNeedReview || invoice.totalsNeedReview) {
            "⚠️"
        } else {
            "🧾"
        }

        row.addView(TextView(this).apply {
            text = getString(R.string.invoice_text, icon, label)
            setTextColor(colorOf(R.color.text_primary))
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = "🗑"
            setTextColor(colorOf(R.color.error))
            textSize = 15f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            isFocusable = true
            val outValue = TypedValue()
            this@InvoiceOcrActivity.theme.resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,
                outValue,
                true
            )
            setBackgroundResource(outValue.resourceId)
            setOnClickListener {
                batch.removeAt(index)
                renderBatch()
            }
        })
        return row
    }

    private fun exportTo(asXlsx: Boolean) {
        if (batch.isEmpty()) {
            Toast.makeText(this, "Nothing in the batch to export", Toast.LENGTH_SHORT).show()
            return
        }

        storagePermission.runWithPermission { writeExport(asXlsx) }
    }

    /** Builds the export exactly as before, then auto-saves it into Downloads/Output/Invoices/
     *  (auto-created, collision-proof name) instead of prompting the user to browse to a
     *  destination. */
    private fun writeExport(asXlsx: Boolean) {
        lifecycleScope.launch {
            try {
                val rows = buildExportRows()
                val name = "invoices_${System.currentTimeMillis()}.${if (asXlsx) "xlsx" else "csv"}"
                val mimeType = if (asXlsx) {
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                } else {
                    "text/csv"
                }
                val saved = withContext(Dispatchers.IO) {
                    OutputStorage.saveViaTemp(
                        this@InvoiceOcrActivity,
                        OutputStorage.Module.INVOICES,
                        name,
                        mimeType
                    ) { temp ->
                        if (asXlsx) {
                            ExcelCsvHelper.writeXlsx(rows, temp, sheetName = "Invoices")
                        } else {
                            ExcelCsvHelper.writeCsv(rows, temp)
                        }
                    }
                }
                Toast
                    .makeText(
                        this@InvoiceOcrActivity,
                        "Exported ${batch.size} invoice(s) to ${saved.humanPath}",
                        Toast.LENGTH_LONG
                    )
                    .show()
            } catch (e: Exception) {
                Toast
                    .makeText(this@InvoiceOcrActivity, "Export failed: ${e.message}", Toast.LENGTH_LONG)
                    .show()
            }
        }
    }

    /**
     * No fixed column list: the header is the union of whatever fields were actually
     * detected across this batch, so a stack of mixed formats (a GST retail bill next to a
     * plain freelance invoice) produces one clean sheet with every field each one
     * contributed, and blanks wherever a particular receipt didn't have that field. Core
     * fields come first in a stable order when present, followed by whatever extra fields
     * were detected, in the order they first appeared in the batch.
     *
     * Each line item gets its own row - Item / Quantity / Unit Price / Amount as real
     * columns, not one comma-separated cell - with the invoice-level fields repeated on
     * every one of that invoice's rows so the sheet stays sortable/filterable by item
     * (e.g. "everything above ₹500") the way a flat items register normally works. An
     * invoice with no line items detected still gets one row, item columns left blank.
     * "Totals Check" combines the item-table-vs-subtotal and subtotal+tax-vs-total checks
     * (blank when there was nothing to check); "Calculated Fields" lists whichever of those
     * same core/item fields Basic Calculations filled in rather than reading off the scan.
     * Both are repeated per row the same way as every other invoice-level column here.
     */
    private fun buildExportRows(): List<List<String>> {
        val presentCore = CoreInvoiceFields.ORDERED.filter { key -> batch.any { it.fields.containsKey(key) } }
        val extraColumns = LinkedHashSet<String>()

        for (invoice in batch) {
            extraColumns.addAll(invoice.extraFields.keys)
        }

        val fieldColumns = presentCore + extraColumns
        val header = fieldColumns +
            listOf(
                "Item",
                "Quantity",
                "Unit Price",
                "Amount",
                "Source File",
                "Totals Check",
                "Calculated Fields"
            )
        val rows = mutableListOf<List<String>>(header)

        for (invoice in batch) {
            val invoiceValues = fieldColumns.map { column -> invoice.fields[column].orEmpty() }
            val totalsCheck = listOf(invoice.itemsValidationNote, invoice.totalsValidationNote)
                .filter { it.isNotBlank() }
                .joinToString("; ")
            val calculatedFields = invoice.calculatedFields.joinToString(", ")

            if (invoice.items.isEmpty()) {
                rows.add(
                    invoiceValues + listOf("", "", "", "", invoice.sourceLabel, totalsCheck, calculatedFields)
                )
            } else {
                for (item in invoice.items) {
                    rows.add(
                        invoiceValues +
                            listOf(
                                item.description,
                                item.quantity,
                                item.unitPrice,
                                item.amount,
                                invoice.sourceLabel,
                                totalsCheck,
                                calculatedFields
                            )
                    )
                }
            }
        }

        return rows
    }

    // ---- Card 4: recent activity -------------------------------------------------------------

    private fun renderHistory() {
        lifecycleScope.launch {
            val recent = withContext(Dispatchers.IO) {
                db.processedItemDao().recentByFeature("INVOICE_OCR", 10)
            }
            binding.historyContainer.removeAllViews()
            binding.tvHistoryEmptyState.visibility = if (recent.isEmpty()) {
                View.VISIBLE
            } else {
                View.GONE
            }

            for (item in recent) {
                binding.historyContainer.addView(buildHistoryRow(item))
            }
        }
    }

    private fun buildHistoryRow(item: ProcessedItem): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = ContextCompat.getDrawable(this@InvoiceOcrActivity, R.drawable.bg_input_field)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
                .apply { topMargin = dp(8) }
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        headerRow.addView(TextView(this).apply {
            text = item.inputLabel
            setTextColor(colorOf(R.color.text_primary))
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(TextView(this).apply {
            text = item.status
            setTextColor(colorOf(if (item.status == "SUCCESS") R.color.success else R.color.error))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 10.5f
        })
        row.addView(headerRow)
        row.addView(TextView(this).apply {
            text = getString(
                R.string.invoice_quality,
                dateLabel(item.timestamp),
                item.qualityScore,
                formatDuration(item.durationMs)
            )
            setTextColor(colorOf(R.color.text_secondary))
            textSize = 11f
            setPadding(0, dp(2), 0, 0)
        })
        return row
    }

    // ---- Small shared helpers ------------------------------------------------------------------

    private suspend fun recordScan(
        inputKey: String,
        label: String,
        previewText: String,
        quality: Int,
        status: String,
        durationMs: Long
    ) {
        cache.record(
            feature = "INVOICE_OCR",
            inputText = inputKey,
            inputLabel = label,
            outputPreview = previewText.take(300),
            outputPath = null,
            qualityScore = quality,
            status = status,
            durationMs = durationMs
        )
    }

    private fun setBusy(busy: Boolean) {
        binding.btnCamera.isEnabled = !busy
        binding.btnGallery.isEnabled = !busy
        binding.btnBatchPick.isEnabled = !busy

        if (busy) {
            binding.btnAddToBatch.isEnabled = false
        }

        binding.progressBar.visibility = if (busy) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun colorOf(resId: Int): Int {
        return ContextCompat.getColor(this, resId)
    }

    private fun dateLabel(millis: Long): String {
        return SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(millis))
    }
}
