package com.prateek.datatoolkit.features.datacleaning.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.database.CacheManager
import com.prateek.datatoolkit.core.table.DataFormat
import com.prateek.datatoolkit.features.datacleaning.data.CleanedData
import com.prateek.datatoolkit.features.datacleaning.data.CleaningRepository
import com.prateek.datatoolkit.features.datacleaning.data.Dataset
import com.prateek.datatoolkit.features.datacleaning.domain.CleaningOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the Data Cleaning screen shows. */
data class CleaningUiState(
    val busyMessage: String? = null,
    val dataset: Dataset? = null,
    val loadError: String? = null,
    val columns: List<String> = emptyList(),
    val result: CleanedData? = null,
    val cleaningError: String? = null
) {
    val isBusy: Boolean
        get() {
            return busyMessage != null
        }
}

/**
 * Runs the long Data Cleaning jobs. Because this survives screen rotation, a job keeps running
 * and the loaded data is kept when the activity is recreated.
 */
class CleaningViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = CleaningRepository(application)
    private val history = CacheManager(application)

    private val mutableState = MutableStateFlow(CleaningUiState())
    val state: StateFlow<CleaningUiState> = mutableState.asStateFlow()

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private var job: Job? = null

    fun loadFile(uri: Uri) {
        startJob(
            title = text(R.string.cleaning_reading_file),
            onError = { error ->
                val message = text(R.string.cleaning_failed_to_read_file, error)
                mutableState.update { it.copy(loadError = message) }
                send(message)
            }
        ) { scope ->
            val dataset = withContext(Dispatchers.IO) {
                repository.importFile(uri) { rows ->
                    scope.ensureActive()
                    showProgress(R.string.cleaning_rows_read, rows)
                }
            }

            if (dataset.header.isEmpty()) {
                repository.delete(dataset.file)
                val message = text(R.string.cleaning_could_not_find_any, dataset.name)
                mutableState.update { it.copy(loadError = message) }
            } else {
                replaceDataset(dataset)
            }
        }
    }

    /** Forgets the loaded file, because the user started typing their own data. */
    fun discardFile() {
        val dataset = mutableState.value.dataset ?: return

        if (mutableState.value.isBusy) {
            return
        }

        repository.delete(dataset.file)
        mutableState.update { it.copy(dataset = null, loadError = null) }
    }

    fun setColumns(columns: List<String>) {
        mutableState.update { it.copy(columns = columns) }
    }

    /** Cleans the pasted text if there is any, otherwise the loaded file. */
    fun clean(pastedText: String, options: CleaningOptions) {
        val loaded = mutableState.value.dataset

        if (pastedText.isBlank() && loaded == null) {
            send(text(R.string.cleaning_no_data))
            return
        }

        startJob(
            title = text(R.string.cleaning_cleaning),
            onError = { error ->
                val message = text(R.string.cleaning_cleaning_failed, error)
                mutableState.update { it.copy(cleaningError = message) }
                send(message)
            }
        ) { scope ->
            val start = System.currentTimeMillis()

            val result = withContext(Dispatchers.Default) {
                val input = if (pastedText.isNotBlank()) {
                    repository.importText(pastedText) { scope.ensureActive() }
                } else {
                    requireNotNull(loaded)
                }

                // Pasted text that was never inspected: offer column rules for the next run.
                if (mutableState.value.columns.isEmpty()) {
                    setColumns(input.header)
                }

                try {
                    val cleaned = repository.clean(input, options) { rows ->
                        scope.ensureActive()

                        if (rows > 0) {
                            showProgress(R.string.cleaning_rows_cleaned, rows)
                        }
                    }

                    record(input, cleaned, System.currentTimeMillis() - start)
                    cleaned
                } finally {
                    if (pastedText.isNotBlank()) {
                        repository.delete(input.file)
                    }
                }
            }

            mutableState.value.result?.let { repository.delete(it.file) }
            mutableState.update { it.copy(result = result, cleaningError = null) }
        }
    }

    fun export(format: DataFormat) {
        val result = mutableState.value.result

        if (result == null || result.isEmpty) {
            send(text(R.string.cleaning_clean_first))
            return
        }

        startJob(
            title = text(R.string.cleaning_saving),
            onError = { error -> send(text(R.string.cleaning_save_failed, error)) }
        ) { scope ->
            val saved = withContext(Dispatchers.IO) {
                repository.export(result, format) { scope.ensureActive() }
            }

            send(text(R.string.cleaning_saved_to, saved.humanPath))
        }
    }

    fun cancel() {
        job?.cancel()
    }

    override fun onCleared() {
        job?.cancel()
        repository.clear()
    }

    /** Runs one job at a time, with a progress message while it runs. */
    private fun startJob(
        title: String,
        onError: (String) -> Unit,
        block: suspend (CoroutineScope) -> Unit
    ) {
        if (job?.isActive == true) {
            return
        }

        mutableState.update { it.copy(busyMessage = title, loadError = null, cleaningError = null) }

        job = viewModelScope.launch {
            try {
                block(this)
            } catch (cancellation: CancellationException) {
                send(text(R.string.cleaning_cancelled))
                throw cancellation
            } catch (error: Throwable) {
                // Throwable on purpose: a corrupt spreadsheet can surface as a java.lang.Error,
                // which would otherwise close the whole app.
                onError(error.message ?: error.javaClass.simpleName)
            } finally {
                mutableState.update { it.copy(busyMessage = null) }
            }
        }
    }

    private fun replaceDataset(dataset: Dataset) {
        val previous = mutableState.value.dataset
        previous?.let { repository.delete(it.file) }

        mutableState.update { it.copy(dataset = dataset, columns = dataset.header) }
    }

    private suspend fun record(input: Dataset, result: CleanedData, durationMs: Long) {
        history.record(
            feature = "CLEANING",
            inputText = input.fingerprint,
            inputLabel = "Data (${result.report.rowsIn} rows)",
            outputPreview = result.preview.take(10).joinToString("\n") { it.joinToString(",") },
            outputPath = null,
            qualityScore = result.quality,
            status = "SUCCESS",
            durationMs = durationMs
        )
    }

    private fun showProgress(messageId: Int, rows: Int) {
        mutableState.update { current ->
            if (current.isBusy) {
                current.copy(busyMessage = text(messageId, rows))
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
