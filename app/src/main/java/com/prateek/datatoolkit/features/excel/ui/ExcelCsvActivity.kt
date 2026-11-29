package com.prateek.datatoolkit.features.excel.ui

import com.prateek.datatoolkit.core.table.TableCodec
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.database.CacheManager
import com.prateek.datatoolkit.core.io.FileGuards
import com.prateek.datatoolkit.core.quality.QualityScorer
import com.prateek.datatoolkit.core.storage.OutputStorage
import com.prateek.datatoolkit.core.storage.StoragePermissionHelper
import com.prateek.datatoolkit.databinding.ActivityExcelCsvBinding
import com.prateek.datatoolkit.features.excel.data.ExcelCsvHelper
import com.prateek.datatoolkit.features.excel.domain.formula.SheetRecalculator
import com.prateek.datatoolkit.features.excel.domain.sheet.CellRef
import com.prateek.datatoolkit.features.excel.domain.sheet.SheetCell
import com.prateek.datatoolkit.features.excel.domain.sheet.SheetData
import com.prateek.datatoolkit.features.excel.domain.sheet.SheetsWorkbook
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A real (if deliberately scoped-down - see SpreadsheetGridView's doc comment, and
 * ExcelCsvHelper's readWorkbook/writeWorkbook) spreadsheet grid: open an .xlsx or .csv, tap any
 * cell to select it, edit its value or formula through the docked formula bar, switch between
 * sheets via the tabs row, and either save a copy to Downloads/Output/Excel/ as .xlsx
 * (multi-sheet, formulas preserved as live formulas) or .csv (active sheet's computed values
 * only - CSV has no concept of a formula or a second sheet), or hit Update to overwrite the
 * file that was opened, in place, with the same format it was opened as.
 */
class ExcelCsvActivity : AppCompatActivity(), SpreadsheetGridView.Listener {
    private lateinit var binding: ActivityExcelCsvBinding
    private lateinit var cache: CacheManager

    // Auto-save (Downloads/Output/Excel/) needs WRITE_EXTERNAL_STORAGE on API 24-28 only; see
    // StoragePermissionHelper.
    private val storagePermission = StoragePermissionHelper(this)

    private var workbook: SheetsWorkbook = SheetsWorkbook()

    // One recalculator per sheet, created (and fully recalculated) the first time that sheet is
    // actually shown - see recalculatorFor. SheetRecalculator has no cross-sheet awareness (see
    // its own doc comment), so each sheet's formulas are entirely independent of every other's.
    private val recalculators = HashMap<SheetData, SheetRecalculator>()

    // Which (sheet, cell) the formula bar's current on-screen text belongs to - tracked
    // separately from workbook.activeSheet/spreadsheetGrid.selected rather than read from them
    // at commit time, because switching sheets or tapping a new cell changes *those* before the
    // still-pending edit for the *previous* cell has been committed; see commitFormulaBar and
    // onCellSelected.
    private var formulaBarSheet: SheetData? = null

    private var formulaBarRef: CellRef = CellRef(0, 0)

    // The file currently open, if any (null for the blank starter sheet) - lets "Update" write
    // straight back to it. OpenDocument (not GetContent) is required here: only it grants this
    // app write access to the picked URI, which a plain "read a file" GetContent pick doesn't.
    private var openedUri: Uri? = null

    private var openedAsXlsx = false

    private val pickXlsx = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { loadXlsx(it) }
    }

    private val pickCsv = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { loadCsv(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityExcelCsvBinding.inflate(layoutInflater)
        setContentView(binding.root)
        cache = CacheManager(this)

        binding.spreadsheetGrid.listener = this

        binding.btnPickXlsx.setOnClickListener {
            // */* rather than the exact OOXML MIME type: many document providers (Downloads,
            // some cloud providers) report .xlsx as application/octet-stream, which makes the
            // file unselectable if we filter on the precise spreadsheet MIME type. Same pattern
            // already used for file picking in DataCleaningActivity and WorkflowActivity.
            pickXlsx.launch(arrayOf("*/*"))
        }
        binding.btnPickCsv.setOnClickListener { pickCsv.launch(arrayOf("*/*")) }
        binding.btnExportCsv.setOnClickListener { export(asXlsx = false) }
        binding.btnExportXlsx.setOnClickListener { export(asXlsx = true) }
        binding.btnUpdate.setOnClickListener { update() }
        binding.btnBold.setOnClickListener { toggleBold() }

        binding.formulaBar.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitFormulaBar()
                binding.formulaBar.clearFocus()
                hideKeyboard()
                true
            } else {
                false
            }
        }
        // Covers every OTHER way focus can leave the bar (tapping a cell, switching sheets,
        // exporting - all of which call commitFormulaBar() explicitly too, so this is really a
        // backstop for any path that doesn't) - commitFormulaBar's own no-op guard makes calling
        // it redundantly harmless.
        binding.formulaBar.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                commitFormulaBar()
            }
        }

        bindWorkbookToUi(workbook) // shows the initial blank Sheet1 - not a file open, so no cache.record
    }

    // ---- SpreadsheetGridView.Listener ----------------------------------------------------------

    override fun onCellSelected(ref: CellRef, cell: SheetCell) {
        // whatever was pending for the *previous* selection, before this overwrites the bar
        commitFormulaBar()
        formulaBarSheet = workbook.activeSheet
        formulaBarRef = ref
        binding.tvCellRef.text = ref.toString()
        binding.formulaBar.setText(cell.input)
        updateBoldButton(cell.bold)
    }

    override fun onEditRequested(ref: CellRef, cell: SheetCell) {
        binding.formulaBar.requestFocus()
        binding.formulaBar.setSelection(binding.formulaBar.text?.length ?: 0)
        showKeyboard(binding.formulaBar)
    }

    // ---- editing --------------------------------------------------------------------------------

    /** Writes whatever's currently in the formula bar back to the exact (sheet, cell) it
     *  belongs to - see [formulaBarSheet]/[formulaBarRef] - and recalculates. Safe (and cheap)
     *  to call whenever there's *any* chance of a pending edit, even if there turns out not to
     *  be one: a no-op if the text hasn't actually changed, and a no-op entirely before the
     *  first cell has ever been selected ([formulaBarSheet] still null). */
    private fun commitFormulaBar() {
        val sheet = formulaBarSheet ?: return
        val ref = formulaBarRef
        val newInput = binding.formulaBar.text?.toString() ?: ""
        val cell = sheet.cellAt(ref)
        if (cell.input == newInput) {
            return
        }

        cell.input = newInput
        sheet.ensureRoomFor(ref)
        recalculatorFor(sheet).recalculate(ref)

        if (sheet === workbook.activeSheet) {
            binding.spreadsheetGrid.refresh()
        }
    }

    private fun recalculatorFor(sheet: SheetData): SheetRecalculator {
        return recalculators.getOrPut(sheet) { SheetRecalculator(sheet).also { it.recalculateAll() } }
    }

    private fun toggleBold() {
        val ref = binding.spreadsheetGrid.selected
        val cell = workbook.activeSheet.cellAt(ref)
        cell.bold = !cell.bold
        binding.spreadsheetGrid.refresh()
        updateBoldButton(cell.bold)
    }

    /** Reflects whether the *currently selected* cell is bold on the toggle button itself -
     *  reusing the same tinted-pill look the sheet tabs use for "this one's active", so a
     *  bold cell's selected state reads the same way a selected sheet tab does. */
    private fun updateBoldButton(isBold: Boolean) {
        binding.btnBold.setBackgroundResource(
            if (isBold) R.drawable.bg_sheet_tab_active else R.drawable.bg_pill_muted
        )
        binding.btnBold.setTextColor(
            ContextCompat.getColor(this, if (isBold) R.color.accent_excel else R.color.text_secondary)
        )
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.formulaBar.windowToken, 0)
    }

    // ---- opening files --------------------------------------------------------------------------

    private fun loadXlsx(uri: Uri): Unit {
        loadFile(uri, asXlsx = true, "Opening spreadsheet...", "sheet.xlsx") {
            val file = FileGuards.copyToTemp(this, uri, "in_", ".xlsx")

            try {
                ExcelCsvHelper.readWorkbook(file)
            } finally {
                file.delete()
            }
        }
    }

    private fun loadCsv(uri: Uri): Unit {
        loadFile(uri, asXlsx = false, "Opening CSV...", "data.csv") {
            val text = FileGuards.readText(this, uri)
            rowsToWorkbook(TableCodec.parseCsvText(text))
        }
    }

    /** Shared shell for [loadXlsx]/[loadCsv]: shows progress/status, runs [read] on IO to build
     *  the workbook, wires it up via [openWorkbook], and remembers [uri]/[asXlsx] as the opened
     *  file so [update] can later write straight back to it. Catches Throwable, not just
     *  Exception: a bad/corrupt spreadsheet can surface as a java.lang.Error (e.g. a StAX
     *  factory error) rather than a normal Exception, which would otherwise crash the whole app
     *  instead of showing this message. */
    private fun loadFile(
        uri: Uri,
        asXlsx: Boolean,
        openingStatus: String,
        defaultName: String,
        read: suspend () -> SheetsWorkbook
    ) {
        binding.progressBar.visibility = View.VISIBLE
        binding.tvStatus.text = openingStatus
        lifecycleScope.launch {
            val start = System.currentTimeMillis()

            try {
                val loaded = withContext(Dispatchers.IO) { read() }
                openedUri = uri
                openedAsXlsx = asXlsx
                openWorkbook(loaded, uri.lastPathSegment ?: defaultName, start)
            } catch (e: Throwable) {
                binding.tvStatus.text = getString(R.string.excel_failed_to_open, e.message)
            } finally {
                binding.progressBar.visibility = View.GONE
            }
        }
    }

    private fun rowsToWorkbook(rows: List<List<String>>): SheetsWorkbook {
        val sheet = SheetData("Sheet1")
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { c, value ->
                if (value.isNotEmpty()) {
                    val ref = CellRef(r, c)
                    // A CSV cell that happens to start with '=' is just data, never an intended
                    // formula (CSV has no such concept) - see SheetCell.isFormula's doc comment
                    // for why this matters beyond just correctness.
                    // '=' is escaped as above; + - @ are only ever treated as formulas by this
                    // app's own engine when typed after '=', so they stay plain text here.
                    sheet.cellAt(ref).input = if (value.startsWith("=")) {
                        "'$value"
                    } else {
                        value
                    }
                    sheet.ensureRoomFor(ref)
                }
            }
        }
        return SheetsWorkbook(mutableListOf(sheet))
    }

    /** Wires a workbook up to the grid/tabs - used both for a real file open and for the
     *  initial blank sheet in onCreate, which is why this doesn't touch cache.record itself
     *  (only an actual file open should show up in the app's history - see [openWorkbook]). */
    private fun bindWorkbookToUi(loaded: SheetsWorkbook) {
        recalculators.clear()
        workbook = loaded
        recalculatorFor(workbook.activeSheet).recalculateAll()
        // fires onCellSelected for its A1, wiring up the formula bar
        binding.spreadsheetGrid.sheet = workbook.activeSheet
        renderSheetTabs()
    }

    private fun openWorkbook(loaded: SheetsWorkbook, label: String, start: Long) {
        bindWorkbookToUi(loaded)
        binding.btnUpdate.isEnabled = true

        var totalCells = 0
        var formulaCells = 0
        workbook.sheets.forEach { s ->
            s
                .allCells().values
                .forEach {
                    if (!it.isBlank()) {
                        totalCells++

                        if (it.isFormula) {
                            formulaCells++
                        }
                    }
                }
        }
        val formulaNote = if (formulaCells > 0) {
            ", $formulaCells formula(s)"
        } else {
            ""
        }
        val statusText = if (workbook.sheets.size > 1) {
            "Opened ${workbook.sheets.size} sheets, $totalCells cell(s)$formulaNote"
        } else {
            "Opened $totalCells cell(s)$formulaNote"
        }
        binding.tvStatus.text = statusText

        lifecycleScope.launch {
            cache.record(
                feature = "EXCEL_CSV",
                inputText = label + totalCells,
                inputLabel = label,
                outputPreview = statusText,
                outputPath = null,
                qualityScore = QualityScorer.scoreTable(activeSheetAsRows()),
                status = "SUCCESS",
                durationMs = System.currentTimeMillis() - start
            )
        }
    }

    /** The active sheet's used range flattened to plain text - only for the two things that
     *  still genuinely want a flat table: CSV export (CSV has no richer shape to preserve) and
     *  the history dashboard's quality score (which scores arbitrary tabular text generically
     *  across every module, not just this one). Nothing else in this Activity uses this. */
    private fun activeSheetAsRows(): List<List<String>> {
        val sheet = workbook.activeSheet
        val used = sheet.usedRange() ?: return emptyList()
        return (used.minRow..used.maxRow).map { row ->
            (used.minCol..used.maxCol).map { col ->
                sheet.existingCellAt(CellRef(row, col))?.displayText() ?: ""
            }
        }
    }

    // ---- sheet tabs -----------------------------------------------------------------------------

    private fun renderSheetTabs() {
        binding.sheetTabsContainer.removeAllViews()
        workbook.sheets.forEachIndexed { index, sheet ->
            val active = index == workbook.activeSheetIndex
            binding.sheetTabsContainer.addView(
                buildTabView(sheet.name, active, R.drawable.bg_sheet_tab_active) { switchToSheet(index) }
            )
        }
        binding.sheetTabsContainer.addView(
            buildTabView("＋", active = false, R.drawable.bg_pill_muted) { addSheet() }
        )
    }

    private fun buildTabView(label: String, active: Boolean, activeBg: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(
                ContextCompat.getColor(
                    this@ExcelCsvActivity,
                    if (active) R.color.accent_excel else R.color.text_secondary
                )
            )
            typeface = Typeface.create(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
            setBackgroundResource(if (active) activeBg else R.drawable.bg_pill_muted)
            val hPad = dpToPx(12)
            val vPad = dpToPx(7)
            setPadding(hPad, vPad, hPad, vPad)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also {
                it.marginEnd = dpToPx(8)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun switchToSheet(index: Int) {
        commitFormulaBar()
        workbook.activeSheetIndex = index
        binding.spreadsheetGrid.sheet = workbook.activeSheet
        renderSheetTabs()
    }

    private fun addSheet() {
        commitFormulaBar()
        workbook.addSheet()
        binding.spreadsheetGrid.sheet = workbook.activeSheet
        renderSheetTabs()
    }

    // ---- saving: export (new file) and update (overwrite the opened file) -----------------------

    private fun writeToTempFile(asXlsx: Boolean): File {
        val tempFile = File.createTempFile("out_", if (asXlsx) ".xlsx" else ".csv", cacheDir)

        if (asXlsx) {
            ExcelCsvHelper.writeWorkbook(workbook, tempFile)
        } else {
            ExcelCsvHelper.writeCsv(activeSheetAsRows(), tempFile)
        }

        return tempFile
    }

    /** Runs [block] on IO with the progress bar up and [runningStatus] shown, then reflects
     *  whatever it returns (or its exception's message, on failure) as both the status line and
     *  a toast. Shared by [export] and [update] - writing to a temp file is the same either way;
     *  only where that temp file ends up differs. */
    private fun runSaveOperation(runningStatus: String, block: suspend () -> String) {
        binding.progressBar.visibility = View.VISIBLE
        binding.tvStatus.text = runningStatus
        lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                "Failed: ${e.message}"
            }
            binding.tvStatus.text = result
            Toast.makeText(this@ExcelCsvActivity, result, Toast.LENGTH_LONG).show()
            binding.progressBar.visibility = View.GONE
        }
    }

    /** Auto-saves a new copy into Downloads/Output/Excel/ (auto-created, collision-proof name)
     *  instead of prompting the user to browse to a destination - .xlsx keeps every sheet and
     *  every live formula (see ExcelCsvHelper.writeWorkbook); .csv can only ever hold the active
     *  sheet's current computed values, which is a limitation of the CSV format itself rather
     *  than something this app chooses to leave out. */
    private fun export(asXlsx: Boolean) {
        commitFormulaBar()

        if (workbook.sheets.none { it.usedRange() != null }) {
            Toast
                .makeText(
                    this,
                    "Nothing to save yet - open a file or type into a cell first",
                    Toast.LENGTH_SHORT
                )
                .show()
            return
        }

        storagePermission.runWithPermission {
            runSaveOperation("Exporting...") {
                val name = "export_${System.currentTimeMillis()}.${if (asXlsx) "xlsx" else "csv"}"
                val mimeType = if (asXlsx) {
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                } else {
                    "text/csv"
                }
                val saved = OutputStorage.saveViaTemp(
                    this@ExcelCsvActivity,
                    OutputStorage.Module.EXCEL,
                    name,
                    mimeType
                ) { temp ->
                    if (asXlsx) {
                        ExcelCsvHelper.writeWorkbook(workbook, temp)
                    } else {
                        ExcelCsvHelper.writeCsv(activeSheetAsRows(), temp)
                    }
                }
                val multiSheetNote = if (!asXlsx && workbook.sheets.size > 1) {
                    " (active sheet only - CSV can't hold more than one)"
                } else {
                    ""
                }
                "Saved to ${saved.humanPath}$multiSheetNote"
            }
        }
    }

    /** Overwrites [openedUri] in place, in the format it was opened as (see [openedAsXlsx]) -
     *  unlike [export], this replaces the original file instead of creating a new one. */
    private fun update() {
        commitFormulaBar()
        val uri = openedUri ?: run {
            Toast
                .makeText(
                    this,
                    "Open a file first - Update overwrites the file you opened",
                    Toast.LENGTH_SHORT
                )
                .show()
            return
        }
        runSaveOperation("Updating original file...") {
            val tempFile = writeToTempFile(openedAsXlsx)

            try {
                contentResolver
                    .openOutputStream(uri, "wt")
                    ?.use { out -> tempFile.inputStream().use { it.copyTo(out) } }
                    ?: throw IllegalStateException("The original file can no longer be written to")
            } finally {
                tempFile.delete()
            }

            "Saved changes to the original file"
        }
    }
}
