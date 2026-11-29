package com.prateek.datatoolkit.features.datacleaning.ui

import android.os.Bundle
import android.text.InputFilter
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.storage.StoragePermissionHelper
import com.prateek.datatoolkit.core.table.DataFormat
import com.prateek.datatoolkit.core.table.TableCodec
import com.prateek.datatoolkit.core.ui.enableInnerScroll
import com.prateek.datatoolkit.databinding.ActivityDataCleaningBinding
import kotlinx.coroutines.launch

/**
 * The Data Cleaning screen. It only displays [CleaningUiState] and forwards user actions to
 * [CleaningViewModel].
 */
class DataCleaningActivity : AppCompatActivity() {
    private lateinit var binding: ActivityDataCleaningBinding
    private lateinit var optionsForm: CleaningOptionsForm
    private lateinit var columnRules: ColumnRulesController
    private lateinit var replaceRules: ReplaceRulesController

    private val viewModel: CleaningViewModel by viewModels()

    /** What is currently on screen, so large texts are only rebuilt when they change. */
    private var shownState: CleaningUiState? = null

    // The format is detected from the file name, because content types are often unreliable.
    private val pickFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            binding.etInput.text.clear()
            viewModel.loadFile(uri)
        }
    }

    // Saving to Downloads needs a permission on Android 9 and older only.
    private val storagePermission = StoragePermissionHelper(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDataCleaningBinding.inflate(layoutInflater)
        setContentView(binding.root)

        optionsForm = CleaningOptionsForm(binding)
        columnRules = ColumnRulesController(binding.columnRulesContainer)
        replaceRules = ReplaceRulesController(binding.replaceRulesContainer)

        optionsForm.bind()
        setUpInput()
        setUpActions()
        observeViewModel()
    }

    private fun setUpInput() {
        binding.tvOutput.enableInnerScroll()

        // A very large paste would freeze the screen; files of any size are loaded from disk.
        binding.etInput.filters = arrayOf(
            InputFilter { source, start, end, destination, replaceStart, replaceEnd ->
                val newLength = destination.length - (replaceEnd - replaceStart) + (end - start)

                if (newLength > MAX_PASTE_CHARS) {
                    showMessage(getString(R.string.cleaning_paste_too_large))
                    ""
                } else {
                    null
                }
            }
        )

        binding.etInput.doAfterTextChanged { text ->
            if (!text.isNullOrEmpty()) {
                viewModel.discardFile()
            }
        }
    }

    private fun setUpActions() {
        binding.btnUploadFile.setOnClickListener { pickFile.launch("*/*") }
        binding.btnDetectColumns.setOnClickListener { detectColumns() }
        binding.btnClean.setOnClickListener { startCleaning() }
        binding.btnCancel.setOnClickListener { viewModel.cancel() }

        binding.btnAddReplaceRule.setOnClickListener {
            replaceRules.addRule(viewModel.state.value.columns)
        }

        binding.btnExportCsv.setOnClickListener { export(DataFormat.CSV) }
        binding.btnExportXlsx.setOnClickListener { export(DataFormat.XLSX) }
        binding.btnExportJson.setOnClickListener { export(DataFormat.JSON) }
        binding.btnExportTxt.setOnClickListener { export(DataFormat.TXT) }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collect { show(it) }
                }

                launch {
                    viewModel.messages.collect { showMessage(it) }
                }
            }
        }
    }

    private fun show(state: CleaningUiState) {
        val previous = shownState
        shownState = state

        showBusy(state)
        columnRules.render(state.columns)

        if (previous?.dataset !== state.dataset || previous?.loadError != state.loadError) {
            showInput(state)
        }

        if (previous?.result !== state.result || previous?.cleaningError != state.cleaningError) {
            showResult(state)
        }

        val canExport = !state.isBusy && state.result?.isEmpty == false
        binding.btnExportCsv.isEnabled = canExport
        binding.btnExportXlsx.isEnabled = canExport
        binding.btnExportJson.isEnabled = canExport
        binding.btnExportTxt.isEnabled = canExport
    }

    private fun showBusy(state: CleaningUiState) {
        binding.busyPanel.visibility = if (state.isBusy) {
            View.VISIBLE
        } else {
            View.GONE
        }
        binding.tvBusy.text = state.busyMessage

        binding.btnUploadFile.isEnabled = !state.isBusy
        binding.btnClean.isEnabled = !state.isBusy
        binding.btnDetectColumns.isEnabled = !state.isBusy
    }

    private fun showInput(state: CleaningUiState) {
        binding.tvColumnsPreview.text = state.loadError
            ?: state.dataset?.let(CleaningTextFormatter::datasetSummary)
    }

    private fun showResult(state: CleaningUiState) {
        val result = state.result

        binding.tvReport.text = state.cleaningError
            ?: result?.let(CleaningTextFormatter::report)

        binding.tvOutput.text = result?.let(CleaningTextFormatter::outputPreview)
        binding.tvOutput.scrollTo(0, 0)
    }

    /** Reads the header of the pasted text, or of the loaded file, and shows the rule cards. */
    private fun detectColumns() {
        val text = binding.etInput.text.toString()

        val header = if (text.isNotBlank()) {
            TableCodec.parseCsvText(text).firstOrNull().orEmpty()
        } else {
            viewModel.state.value.dataset?.header.orEmpty()
        }

        if (header.isEmpty()) {
            showMessage(getString(R.string.cleaning_no_data))
            return
        }

        viewModel.setColumns(header)
        showMessage(getString(R.string.cleaning_columns_detected, header.size))
    }

    private fun startCleaning() {
        val options = optionsForm.read(columnRules.collect(), replaceRules.collect())
        viewModel.clean(binding.etInput.text.toString(), options)
    }

    private fun export(format: DataFormat) {
        storagePermission.runWithPermission {
            viewModel.export(format)
        }
    }

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val MAX_PASTE_CHARS = 100_000
    }
}
