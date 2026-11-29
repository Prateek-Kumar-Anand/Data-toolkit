package com.prateek.datatoolkit.features.batch.data

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import com.prateek.datatoolkit.core.database.CacheManager
import com.prateek.datatoolkit.core.image.SafeBitmap
import com.prateek.datatoolkit.core.network.RetryPolicy
import com.prateek.datatoolkit.core.quality.QualityScorer
import com.prateek.datatoolkit.core.storage.OutputStorage
import com.prateek.datatoolkit.features.ocr.data.OcrHelper
import com.prateek.datatoolkit.features.pdf.data.PdfHelper
import java.io.File

/**
 * Batch Processing: runs a queued set of files (images -> OCR, or PDFs ->
 * text extraction) in the background via WorkManager. Each item gets its
 * own Auto-Retry (RetryPolicy) so one bad file doesn't sink the whole batch;
 * WorkManager's own backoff (set on the WorkRequest) retries the *entire*
 * run only if too many individual items failed.
 *
 * Each successfully processed item's full text is also auto-saved into
 * Downloads/Output/Batch/ (auto-created, collision-proof name) - see
 * [outputFileName]/doWork. A storage hiccup there doesn't fail the item or
 * spend one of its OCR/PDF-extraction retries: it's a separate concern from
 * whether recognition/extraction itself succeeded.
 */
class BatchWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    companion object {
        const val KEY_TYPE = "type"          // "OCR" or "PDF_TEXT"
        const val KEY_URIS = "uris"           // String array of content URIs
        const val KEY_PROGRESS_DONE = "done"
        const val KEY_PROGRESS_TOTAL = "total"
        const val TYPE_OCR = "OCR"
        const val TYPE_PDF_TEXT = "PDF_TEXT"

        /** If more than this fraction of items fail, ask WorkManager to retry the whole batch. */
        const val FAILURE_RATIO_FOR_RETRY = 0.5

        /** The only file names BatchProcessingActivity creates ("item_<millis>_<n>.img|.pdf"). */
        private val SAFE_INPUT_NAME = Regex("item_\\d{1,20}_\\d{1,4}\\.(img|pdf)")
    }

    private val cache = CacheManager(applicationContext)

    override suspend fun doWork(): Result {
        val type = inputData.getString(KEY_TYPE) ?: TYPE_OCR
        val uriStrings = inputData.getStringArray(KEY_URIS) ?: emptyArray()
        val total = uriStrings.size
        var done = 0
        var succeeded = 0
        var failed = 0

        val inputDir = File(applicationContext.cacheDir, "batch_input")
        val inputFiles = mutableListOf<File>()

        for (uriString in uriStrings) {
            // Inputs are plain file names inside our own batch_input folder - anything carrying a
            // path separator is rejected so a crafted value can't point the worker elsewhere.
            val safeName = uriString.substringAfterLast('/')
            if (!SAFE_INPUT_NAME.matches(safeName)) {
                failed++
                done++
                continue
            }

            val localFile = File(inputDir, safeName)
            inputFiles += localFile
            val uri = Uri.fromFile(localFile)
            val itemResult = RetryPolicy.withRetry(maxAttempts = 3) {
                processOne(type, uri)
            }

            if (itemResult.value != null) {
                succeeded++
                val (label, fullText, score) = itemResult.value
                // A separate try/catch from the OCR/PDF-extraction RetryPolicy above:
                // processing already succeeded at this point, so a storage hiccup here
                // shouldn't discard that result or count against it - it just means
                // outputPath stays null, same as any other item this code hasn't gotten
                // around to saving.
                val outputPath = try {
                    OutputStorage.saveBytes(
                        applicationContext, OutputStorage.Module.BATCH,
                        fullText.toByteArray(), outputFileName(uri, type), "text/plain"
                    ).humanPath
                } catch (e: Exception) {
                    null
                }
                cache.record(
                    feature = "BATCH_$type",
                    inputBytes = uriString.toByteArray(),
                    inputLabel = label,
                    outputPreview = fullText.take(200),
                    outputPath = outputPath,
                    qualityScore = score,
                    status = "SUCCESS",
                    retryCount = itemResult.attempts - 1
                )
            } else {
                failed++
                cache.record(
                    feature = "BATCH_$type",
                    inputBytes = uriString.toByteArray(),
                    inputLabel = uriString,
                    outputPreview = "Failed: ${itemResult.lastError?.message}",
                    outputPath = null,
                    qualityScore = 0,
                    status = "FAILED",
                    retryCount = itemResult.attempts - 1
                )
            }

            done++
            setProgressAsync(
                Data.Builder()
                    .putInt(KEY_PROGRESS_DONE, done)
                    .putInt(KEY_PROGRESS_TOTAL, total)
                    .build()
            )
        }

        if (total > 0 && failed.toDouble() / total > FAILURE_RATIO_FOR_RETRY && runAttemptCount < 3) {
            return Result.retry()
        }

        // Finished for good: the private working copies of the user's files are no longer needed.
        inputFiles.forEach { it.delete() }
        return Result.success(
            Data.Builder()
                .putInt("succeeded", succeeded)
                .putInt("failed", failed)
                .build()
        )
    }

    /** Returns Triple(label, fullText, qualityScore) for one processed item. The caller in
     *  [doWork] both truncates this for the cache preview and saves it in full to
     *  Downloads/Output/Batch/. */
    private suspend fun processOne(type: String, uri: Uri): Triple<String, String, Int> {
        val label = uri.lastPathSegment ?: uri.toString()

        return when (type) {
            TYPE_OCR -> {
                val bitmap = SafeBitmap.decodeFile(
                    File(uri.path ?: throw IllegalStateException("Cannot open $uri"))
                )
                    ?: throw IllegalStateException("Not a valid image: $uri")
                // processOne is itself a suspend function (called from RetryPolicy's suspend
                // lambda), so this can just await OcrHelper.recognize directly - no need to
                // block a WorkManager coroutine-dispatcher thread with runBlocking to call a
                // function that already knows how to suspend.
                val result = OcrHelper.recognize(bitmap)
                val score = QualityScorer.scoreText(result.text)
                Triple(label, result.text, score)
            }
            TYPE_PDF_TEXT -> {
                val source = File(uri.path ?: throw IllegalStateException("Cannot open $uri"))
                val text = PdfHelper.extractText(source)
                val score = QualityScorer.scoreText(text)
                Triple(label, text, score)
            }
            else -> throw IllegalArgumentException("Unknown batch type: $type")
        }
    }

    /** "item_1755400000_0_ocr.txt"-style name for the saved output, derived from the local
     *  temp uri BatchProcessingActivity created for this item. */
    private fun outputFileName(uri: Uri, type: String): String {
        val base = uri.path
            ?.let { File(it).nameWithoutExtension }
            .takeUnless { it.isNullOrBlank() } ?: "batch_item"
        val suffix = if (type == TYPE_OCR) {
            "ocr"
        } else {
            "pdf_text"
        }
        return "${base}_$suffix.txt"
    }
}
