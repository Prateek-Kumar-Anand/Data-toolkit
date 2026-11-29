package com.prateek.datatoolkit.features.pdf.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.card.MaterialCardView
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.storage.StoragePermissionHelper
import com.prateek.datatoolkit.core.ui.dp
import com.prateek.datatoolkit.core.ui.enableInnerScroll
import com.prateek.datatoolkit.core.ui.formatSize
import com.prateek.datatoolkit.databinding.ActivityPdfBinding
import com.prateek.datatoolkit.features.pdf.data.PdfResult
import com.prateek.datatoolkit.features.pdf.domain.PageRange
import com.prateek.datatoolkit.features.pdf.domain.PdfTool
import kotlinx.coroutines.launch

/**
 * The PDF Tools screen: pick a tool, add files, run it, then save, share or open the result.
 * It only displays [PdfUiState] and forwards user actions to [PdfViewModel].
 */
class PdfActivity : AppCompatActivity() {
    private lateinit var binding: ActivityPdfBinding
    private lateinit var fileList: PdfFileList

    private val viewModel: PdfViewModel by viewModels()

    /** What is currently on screen, so views are only rebuilt when something changes. */
    private var shownState: PdfUiState? = null

    private val pickOneFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            viewModel.addFiles(listOf(uri))
        }
    }

    private val pickManyFiles = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.addFiles(uris)
        }
    }

    // Saving to Downloads needs a permission on Android 9 and older only.
    private val storagePermission = StoragePermissionHelper(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPdfBinding.inflate(layoutInflater)
        setContentView(binding.root)

        fileList = PdfFileList(
            container = binding.fileList,
            onMove = viewModel::moveFile,
            onRemove = viewModel::removeFile
        )

        setUpActions()
        observeViewModel()
    }

    private fun setUpActions() {
        binding.btnBack.setOnClickListener { finish() }

        toolCards().forEach { (tool, card) ->
            card.setOnClickListener { viewModel.selectTool(tool) }
        }

        binding.dropZone.setOnClickListener { chooseFiles() }
        binding.btnAddMore.setOnClickListener { chooseFiles() }
        binding.btnRun.setOnClickListener { runTool() }

        binding.etStartPage.doAfterTextChanged { showRangeState() }
        binding.etEndPage.doAfterTextChanged { showRangeState() }

        binding.btnSave.setOnClickListener {
            storagePermission.runWithPermission { viewModel.save() }
        }
        binding.btnShare.setOnClickListener { shareResult() }
        binding.btnOpen.setOnClickListener { openResult() }
        binding.btnCopy.setOnClickListener { copyText() }

        binding.tvTextPreview.enableInnerScroll()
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

    private fun show(state: PdfUiState) {
        val previous = shownState
        shownState = state

        showTool(state.tool)
        showFiles(state, previous)
        showRange(state, previous)
        showResult(state, previous)

        binding.tvError.text = state.errorMessage
        binding.tvError.visibility = visibleIf(state.errorMessage != null)

        binding.progressRow.visibility = visibleIf(state.isBusy)
        binding.tvProgress.text = state.busyMessage

        binding.dropZone.isEnabled = !state.isBusy
        binding.btnAddMore.isEnabled = !state.isBusy
        binding.btnSave.isEnabled = !state.isBusy

        showRangeState()
    }

    /** Highlights the selected tool and updates the texts that depend on it. */
    private fun showTool(tool: PdfTool) {
        val accent = ContextCompat.getColor(this, R.color.accent_pdf)
        val stroke = ContextCompat.getColor(this, R.color.stroke)
        val selectedBackground = ContextCompat.getColor(this, R.color.pdf_tool_selected)
        val surface = ContextCompat.getColor(this, R.color.surface)

        toolCards().forEach { (cardTool, card) ->
            val isSelected = cardTool == tool

            card.isSelected = isSelected
            card.strokeColor = if (isSelected) {
                accent
            } else {
                stroke
            }
            card.strokeWidth = dp(if (isSelected) 2 else 1)
            card.setCardBackgroundColor(if (isSelected) selectedBackground else surface)
        }

        val texts = textsFor(tool)
        binding.tvToolTitle.setText(texts.title)
        binding.tvToolHint.setText(texts.hint)
        binding.tvDropTitle.setText(texts.choose)
    }

    private fun showFiles(state: PdfUiState, previous: PdfUiState?) {
        val hasFiles = state.files.isNotEmpty()
        val canAddMore = hasFiles && state.files.size < state.tool.maximumFiles

        binding.dropZone.visibility = visibleIf(!hasFiles)
        binding.fileList.visibility = visibleIf(hasFiles)
        binding.btnAddMore.visibility = visibleIf(hasFiles)
        binding.btnAddMore.setText(
            if (canAddMore) R.string.pdf_add_more else R.string.pdf_change_file
        )

        // A multi-file tool that is full has nothing left to add.
        if (state.tool.allowsMultiple && hasFiles && !canAddMore) {
            binding.btnAddMore.visibility = View.GONE
        }

        if (previous == null || previous.files != state.files || previous.isBusy != state.isBusy) {
            fileList.show(
                files = state.files,
                canReorder = state.tool.allowsMultiple,
                isEnabled = !state.isBusy
            )
        }
    }

    /** Fills in the full page range whenever a different file is chosen for splitting. */
    private fun showRange(state: PdfUiState, previous: PdfUiState?) {
        val file = state.files.firstOrNull()
        val isVisible = state.tool == PdfTool.SPLIT && file != null
        binding.rangeSection.visibility = visibleIf(isVisible)

        val previousFile = previous?.filesByTool?.get(PdfTool.SPLIT)?.firstOrNull()
        val splitFile = state.filesByTool[PdfTool.SPLIT]?.firstOrNull()

        if (splitFile != null && splitFile.id != previousFile?.id) {
            // After a rotation the typed range is restored by Android and must be kept.
            val isFirstDraw = previous == null
            val isEmpty = binding.etStartPage.text.isNullOrEmpty()

            if (!isFirstDraw || isEmpty) {
                binding.etStartPage.setText("1")
                binding.etEndPage.setText(splitFile.pageCount?.toString())
            }
        }
    }

    /** Validates the page range as it is typed and enables the main button when ready. */
    private fun showRangeState() {
        val state = viewModel.state.value
        var isReady = state.files.size >= state.tool.minimumFiles
        var rangeError: String? = null
        var buttonLabel = getString(textsFor(state.tool).action)

        if (state.tool == PdfTool.SPLIT && state.files.isNotEmpty()) {
            val total = state.files.first().pageCount ?: 0

            when (val result = parseRange(total)) {
                is PageRange.Result.Valid -> {
                    val count = result.range.pageCount
                    buttonLabel = resources.getQuantityString(R.plurals.pdf_extract_pages, count, count)
                }

                is PageRange.Result.Invalid -> {
                    isReady = false
                    rangeError = rangeMessage(result.problem, total)
                }
            }

            binding.tvRangeHint.text = rangeError
                ?: resources.getQuantityString(R.plurals.pdf_document_pages, total, total)

            val colorId = if (rangeError == null) {
                R.color.text_secondary
            } else {
                R.color.error
            }
            binding.tvRangeHint.setTextColor(ContextCompat.getColor(this, colorId))
        } else if (!isReady && state.tool == PdfTool.MERGE && state.files.size == 1) {
            buttonLabel = getString(R.string.pdf_add_one_more)
        }

        binding.btnRun.text = buttonLabel
        binding.btnRun.isEnabled = isReady && !state.isBusy
    }

    private fun showResult(state: PdfUiState, previous: PdfUiState?) {
        val result = state.result
        binding.resultCard.visibility = visibleIf(result != null)

        if (result == null || previous?.result === result) {
            return
        }

        val isText = result is PdfResult.Text
        binding.tvResultName.text = result.file.name
        binding.tvTextPreview.visibility = visibleIf(isText)
        binding.btnCopy.visibility = visibleIf(isText)
        binding.btnOpen.visibility = visibleIf(!isText)

        when (result) {
            is PdfResult.Document -> {
                val pages = resources.getQuantityString(
                    R.plurals.pdf_pages,
                    result.pageCount,
                    result.pageCount
                )
                binding.tvResultDetails.text =
                    getString(R.string.pdf_result_details, pages, formatSize(result.file.length()))
            }

            is PdfResult.Text -> showTextResult(result)
        }

        // Bring a new result into view.
        binding.scroll.post {
            binding.scroll.smoothScrollTo(0, binding.resultCard.bottom)
        }
    }

    private fun showTextResult(result: PdfResult.Text) {
        if (result.preview.isBlank()) {
            binding.tvResultDetails.setText(R.string.pdf_no_text_found)
            binding.tvTextPreview.visibility = View.GONE
            binding.btnCopy.visibility = View.GONE
            return
        }

        binding.tvResultDetails.text = if (result.isTruncated) {
            getString(R.string.pdf_text_truncated, result.characterCount, result.preview.length)
        } else {
            getString(R.string.pdf_text_characters, result.characterCount)
        }

        binding.tvTextPreview.text = result.preview
        binding.tvTextPreview.scrollTo(0, 0)
    }

    private fun chooseFiles() {
        val tool = viewModel.state.value.tool
        val mimeType = if (tool.takesImages) {
            "image/*"
        } else {
            "application/pdf"
        }

        if (tool.allowsMultiple) {
            pickManyFiles.launch(mimeType)
        } else {
            pickOneFile.launch(mimeType)
        }
    }

    private fun runTool() {
        val state = viewModel.state.value

        if (state.tool != PdfTool.SPLIT) {
            viewModel.run(range = null)
            return
        }

        val total = state.files.firstOrNull()?.pageCount ?: return
        val result = parseRange(total)

        if (result is PageRange.Result.Valid) {
            viewModel.run(result.range)
        }
    }

    private fun parseRange(totalPages: Int): PageRange.Result {
        return PageRange.parse(
            startText = binding.etStartPage.text.toString(),
            endText = binding.etEndPage.text.toString(),
            totalPages = totalPages
        )
    }

    private fun rangeMessage(problem: PageRange.Problem, total: Int): String {
        return when (problem) {
            PageRange.Problem.MISSING -> getString(R.string.pdf_range_missing)
            PageRange.Problem.START_OUTSIDE -> getString(R.string.pdf_range_start, total)
            PageRange.Problem.END_OUTSIDE -> getString(R.string.pdf_range_end, total)
            PageRange.Problem.REVERSED -> getString(R.string.pdf_range_reversed)
        }
    }

    private fun shareResult() {
        val result = viewModel.state.value.result ?: return
        val uri = uriFor(result)

        val intent = Intent(Intent.ACTION_SEND)
            .setType(result.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(result.file.name, uri)

        startActivity(Intent.createChooser(intent, getString(R.string.pdf_share)))
    }

    private fun openResult() {
        val result = viewModel.state.value.result ?: return

        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriFor(result), result.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            showMessage(getString(R.string.pdf_no_viewer))
        }
    }

    private fun copyText() {
        val result = viewModel.state.value.result as? PdfResult.Text ?: return
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(result.file.name, result.preview))

        val message = if (result.isTruncated) {
            R.string.pdf_copied_preview
        } else {
            R.string.pdf_copied
        }
        showMessage(getString(message))
    }

    private fun uriFor(result: PdfResult): Uri {
        return FileProvider.getUriForFile(this, "$packageName.fileprovider", result.file)
    }

    private fun toolCards(): List<Pair<PdfTool, MaterialCardView>> {
        return listOf(
            PdfTool.MERGE to binding.cardMerge,
            PdfTool.SPLIT to binding.cardSplit,
            PdfTool.EXTRACT_TEXT to binding.cardText,
            PdfTool.IMAGES_TO_PDF to binding.cardImages
        )
    }

    private class ToolTexts(val title: Int, val hint: Int, val choose: Int, val action: Int)

    private fun textsFor(tool: PdfTool): ToolTexts {
        return when (tool) {
            PdfTool.MERGE -> ToolTexts(
                R.string.pdf_merge_pdfs,
                R.string.pdf_merge_hint,
                R.string.pdf_choose_pdfs,
                R.string.pdf_merge_action
            )

            PdfTool.SPLIT -> ToolTexts(
                R.string.pdf_split_pdf,
                R.string.pdf_split_hint,
                R.string.pdf_choose_a_pdf,
                R.string.pdf_split_action
            )

            PdfTool.EXTRACT_TEXT -> ToolTexts(
                R.string.pdf_extract_text,
                R.string.pdf_text_hint,
                R.string.pdf_choose_a_pdf,
                R.string.pdf_extract_text
            )

            PdfTool.IMAGES_TO_PDF -> ToolTexts(
                R.string.pdf_images_pdf,
                R.string.pdf_images_hint,
                R.string.pdf_choose_images,
                R.string.pdf_images_action
            )
        }
    }

    private fun visibleIf(condition: Boolean): Int {
        return if (condition) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
