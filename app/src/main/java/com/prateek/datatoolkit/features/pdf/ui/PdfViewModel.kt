package com.prateek.datatoolkit.features.pdf.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.database.CacheManager
import com.prateek.datatoolkit.core.quality.QualityScorer
import com.prateek.datatoolkit.features.pdf.data.PdfInput
import com.prateek.datatoolkit.features.pdf.data.PdfRepository
import com.prateek.datatoolkit.features.pdf.data.PdfResult
import com.prateek.datatoolkit.features.pdf.domain.PageRange
import com.prateek.datatoolkit.features.pdf.domain.PdfTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the PDF screen shows. Each tool keeps its own files and result. */
data class PdfUiState(
    val tool: PdfTool = PdfTool.MERGE,
    val filesByTool: Map<PdfTool, List<PdfInput>> = emptyMap(),
    val results: Map<PdfTool, PdfResult> = emptyMap(),
    val busyMessage: String? = null,
    val errorMessage: String? = null
) {
    val files: List<PdfInput>
        get() {
            return filesByTool[tool].orEmpty()
        }

    val result: PdfResult?
        get() {
            return results[tool]
        }

    val isBusy: Boolean
        get() {
            return busyMessage != null
        }
}

class PdfViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = PdfRepository(application)
    private val history = CacheManager(application)

    private val mutableState = MutableStateFlow(PdfUiState())
    val state: StateFlow<PdfUiState> = mutableState.asStateFlow()

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    fun selectTool(tool: PdfTool) {
        if (mutableState.value.isBusy) {
            return
        }

        mutableState.update { it.copy(tool = tool, errorMessage = null) }
    }

    /** Adds picked files to the current tool. Single-file tools replace their file. */
    fun addFiles(uris: List<Uri>) {
        val tool = mutableState.value.tool
        val existing = if (tool.allowsMultiple) {
            mutableState.value.files
        } else {
            emptyList()
        }
        val accepted = uris.take(tool.maximumFiles - existing.size)

        if (accepted.size < uris.size) {
            send(text(R.string.pdf_file_limit, tool.maximumFiles))
        }

        if (accepted.isEmpty()) {
            return
        }

        runJob(text(R.string.pdf_opening_files)) {
            val added = ArrayList<PdfInput>()
            val failures = ArrayList<String>()

            withContext(Dispatchers.IO) {
                for (uri in accepted) {
                    ensureActive()

                    try {
                        added.add(repository.importFile(uri, tool.takesImages))
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        failures.add(error.message ?: error.javaClass.simpleName)
                    }
                }
            }

            if (added.isNotEmpty()) {
                if (!tool.allowsMultiple) {
                    mutableState.value.files.forEach { repository.delete(it.file) }
                }

                setFiles(tool, existing + added)
            }

            if (failures.isNotEmpty()) {
                mutableState.update { it.copy(errorMessage = failures.joinToString("\n")) }
            }
        }
    }

    fun removeFile(input: PdfInput) {
        if (mutableState.value.isBusy) {
            return
        }

        repository.delete(input.file)
        val state = mutableState.value
        setFiles(state.tool, state.files.filterNot { it.id == input.id })
    }

    /** Moves a file up (-1) or down (+1), which changes the page order of the output. */
    fun moveFile(input: PdfInput, offset: Int) {
        val state = mutableState.value

        if (state.isBusy) {
            return
        }

        val files = state.files.toMutableList()
        val from = files.indexOfFirst { it.id == input.id }
        val to = from + offset

        if (from < 0 || to !in files.indices) {
            return
        }

        files.add(to, files.removeAt(from))
        setFiles(state.tool, files)
    }

    /** Runs the current tool. [range] is only used by the split tool. */
    fun run(range: PageRange?) {
        val state = mutableState.value
        val tool = state.tool
        val files = state.files

        if (files.size < tool.minimumFiles) {
            return
        }

        runJob(text(R.string.pdf_working)) {
            val start = System.currentTimeMillis()

            val result = withContext(Dispatchers.IO) {
                when (tool) {
                    PdfTool.MERGE -> repository.merge(files)
                    PdfTool.SPLIT -> repository.split(files.first(), requireNotNull(range))
                    PdfTool.EXTRACT_TEXT -> repository.extractText(files.first())
                    PdfTool.IMAGES_TO_PDF -> repository.imagesToPdf(files) { number ->
                        ensureActive()
                        showProgress(text(R.string.pdf_adding_image, number, files.size))
                    }
                }
            }

            state.results[tool]?.let { repository.delete(it.file) }
            mutableState.update { it.copy(results = it.results + (tool to result)) }
            record(files, result, System.currentTimeMillis() - start)
        }
    }

    fun save() {
        val result = mutableState.value.result ?: return

        runJob(text(R.string.pdf_saving)) {
            val saved = withContext(Dispatchers.IO) { repository.save(result) }
            send(text(R.string.pdf_saved_to, saved.humanPath))
        }
    }

    override fun onCleared() {
        repository.clearInputs()
    }

    private fun setFiles(tool: PdfTool, files: List<PdfInput>) {
        // A result made from other files would be misleading, so it is cleared.
        mutableState.value.results[tool]?.let { repository.delete(it.file) }

        mutableState.update {
            it.copy(
                filesByTool = it.filesByTool + (tool to files),
                results = it.results - tool,
                errorMessage = null
            )
        }
    }

    /** Runs one job at a time and reports failures on screen. */
    private fun runJob(
        message: String,
        block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit
    ) {
        if (mutableState.value.isBusy) {
            return
        }

        mutableState.update { it.copy(busyMessage = message, errorMessage = null) }

        viewModelScope.launch {
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                val reason = error.message ?: error.javaClass.simpleName
                mutableState.update { it.copy(errorMessage = text(R.string.pdf_failed, reason)) }
            } finally {
                mutableState.update { it.copy(busyMessage = null) }
            }
        }
    }

    private suspend fun record(files: List<PdfInput>, result: PdfResult, durationMs: Long) {
        val label = if (files.size == 1) {
            files.first().name
        } else {
            "${files.size} files"
        }
        val preview = (result as? PdfResult.Text)?.preview ?: result.file.name
        val quality = if (result is PdfResult.Text) {
            QualityScorer.scoreText(result.preview)
        } else {
            100
        }

        history.record(
            feature = "PDF",
            inputText = result.file.name,
            inputLabel = label,
            outputPreview = preview,
            outputPath = null,
            qualityScore = quality,
            status = "SUCCESS",
            durationMs = durationMs
        )
    }

    private fun showProgress(message: String) {
        mutableState.update { current ->
            if (current.isBusy) {
                current.copy(busyMessage = message)
            } else {
                current
            }
        }
    }

    private fun send(message: String) {
        messageChannel.trySend(message)
    }

    private fun text(id: Int, vararg arguments: Any): String {
        return getApplication<Application>().getString(id, *arguments)
    }
}
