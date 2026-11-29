package com.prateek.datatoolkit.features.datacleaning.data

import android.content.Context
import android.net.Uri
import com.prateek.datatoolkit.core.io.FileGuards
import com.prateek.datatoolkit.core.io.displayNameOf
import com.prateek.datatoolkit.core.quality.TableQualityAccumulator
import com.prateek.datatoolkit.core.storage.OutputStorage
import com.prateek.datatoolkit.core.table.CsvWriter
import com.prateek.datatoolkit.core.table.DataFormat
import com.prateek.datatoolkit.core.table.JsonTableWriter
import com.prateek.datatoolkit.core.table.TableCodec
import com.prateek.datatoolkit.core.table.TableSource
import com.prateek.datatoolkit.features.datacleaning.domain.CleaningOptions
import com.prateek.datatoolkit.features.datacleaning.domain.DataCleaner
import com.prateek.datatoolkit.features.excel.data.ExcelCsvHelper
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * All file access for Data Cleaning.
 *
 * Every input is first converted into a working CSV file in the app's private cache. Cleaning and
 * export then stream that file row by row, so the size of the input does not decide how much
 * memory is needed. All functions block and must be called from a background dispatcher.
 *
 * Each `checkpoint` callback is called regularly during long work and may throw to cancel it.
 */
class CleaningRepository(private val context: Context) {
    private val directory = File(context.cacheDir, "cleaning/${UUID.randomUUID()}")

    fun importFile(uri: Uri, checkpoint: (rows: Int) -> Unit): Dataset {
        val name = context.displayNameOf(uri)
        val format = DataFormat.fromFileName(name)
        val isExcel = format == DataFormat.XLSX

        val source = FileGuards.copyToTemp(
            context = context,
            uri = uri,
            prefix = "import_",
            suffix = if (isExcel) ".xlsx" else ".txt",
            maxBytes = if (isExcel) MAX_XLSX_BYTES else MAX_TEXT_BYTES,
            dir = workingDirectory()
        )

        try {
            return buildDataset(name, format) { builder ->
                if (isExcel) {
                    ExcelCsvHelper.forEachXlsxRow(
                        file = source,
                        maxRows = MAX_ROWS + 1,
                        onRestart = builder::restart,
                        onRow = { row -> addRow(builder, row, checkpoint) }
                    )
                } else {
                    val charset = FileGuards.detectCharset(source)
                    val table = TableCodec.source(format) { source.reader(charset) }
                    table.forEachRow { row -> addRow(builder, row, checkpoint) }
                }
            }
        } finally {
            source.delete()
        }
    }

    fun importText(text: String, checkpoint: (rows: Int) -> Unit): Dataset {
        return buildDataset(PASTED_NAME, DataFormat.CSV) { builder ->
            TableCodec.parseCsvText(text).forEach { row ->
                addRow(builder, row, checkpoint)
            }
        }
    }

    fun clean(dataset: Dataset, options: CleaningOptions, onProgress: (rows: Int) -> Unit): CleanedData {
        val outputFile = File.createTempFile("cleaned_", ".csv", workingDirectory())
        val quality = TableQualityAccumulator()

        return guardMemory(outputFile) {
            TableFileBuilder(outputFile, OUTPUT_PREVIEW_ROWS).use { builder ->
                val report = DataCleaner.clean(
                    source = csvSource(dataset.file),
                    options = options,
                    onProgress = onProgress
                ) { row ->
                    builder.add(row)
                    quality.add(row)
                }

                CleanedData(
                    file = outputFile,
                    report = report,
                    quality = quality.score(),
                    preview = builder.preview,
                    columnWidths = builder.columnWidths
                )
            }
        }
    }

    /** Saves the cleaned table into Downloads/Output/Data_Cleaning/. */
    fun export(
        data: CleanedData,
        format: DataFormat,
        checkpoint: (rows: Int) -> Unit
    ): OutputStorage.SavedFile {
        if (format == DataFormat.XLSX) {
            requireExcelSize(data)
        }

        val name = "cleaned_${System.currentTimeMillis()}.${format.extension}"
        var rows = 0

        val source = TableSource { onRow ->
            csvSource(data.file).forEachRow { row ->
                checkpoint(rows++)
                onRow(row)
            }
        }

        try {
            return OutputStorage.saveViaTemp(
                context,
                OutputStorage.Module.DATA_CLEANING,
                name,
                format.mimeType
            ) { target ->
                write(source, format, data.columnWidths, target)
            }
        } catch (_: OutOfMemoryError) {
            throw IOException("Not enough memory for this export. Export as CSV instead.")
        }
    }

    /** Deletes a working file that is no longer needed. */
    fun delete(file: File) {
        file.delete()
    }

    fun clear() {
        directory.deleteRecursively()
    }

    private fun write(source: TableSource, format: DataFormat, columnWidths: List<Int>, target: File) {
        if (format == DataFormat.XLSX) {
            ExcelCsvHelper.writeXlsxStreaming(source, columnWidths, target, sheetName = "Cleaned Data")
            return
        }

        target.bufferedWriter().use { output ->
            when (format) {
                DataFormat.CSV -> {
                    val writer = CsvWriter(output)
                    source.forEachRow(writer::writeRow)
                }

                DataFormat.JSON -> {
                    val writer = JsonTableWriter(output)
                    source.forEachRow(writer::writeRow)
                    writer.finish()
                }

                DataFormat.TXT -> {
                    var isFirst = true

                    source.forEachRow { row ->
                        if (!isFirst) {
                            output.append('\n')
                        }

                        isFirst = false
                        output.append(row.joinToString("\t"))
                    }
                }

                DataFormat.XLSX -> Unit
            }
        }
    }

    private fun buildDataset(
        name: String,
        format: DataFormat,
        fill: (TableFileBuilder) -> Unit
    ): Dataset {
        val file = File.createTempFile("dataset_", ".csv", workingDirectory())

        return guardMemory(file) {
            TableFileBuilder(file, INPUT_PREVIEW_ROWS, MAX_ROWS).use { builder ->
                fill(builder)
                builder.close()

                Dataset(
                    name = name,
                    format = format,
                    file = file,
                    header = builder.header,
                    rowCount = builder.rowCount,
                    preview = builder.preview,
                    fingerprint = sha256(file)
                )
            }
        }
    }

    /** Removes a partial file on failure and turns "out of memory" into a normal error. */
    private fun <T> guardMemory(file: File, block: () -> T): T {
        try {
            return block()
        } catch (_: OutOfMemoryError) {
            file.delete()
            throw IOException("This file needs more memory than the phone can give. Split it and retry.")
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }

    private fun addRow(builder: TableFileBuilder, row: List<String>, checkpoint: (Int) -> Unit) {
        builder.add(row)

        if (builder.rowCount % PROGRESS_INTERVAL == 0) {
            checkpoint(builder.rowCount)
        }
    }

    private fun csvSource(file: File): TableSource {
        return TableCodec.source(DataFormat.CSV) { file.reader() }
    }

    private fun requireExcelSize(data: CleanedData) {
        val cells = (data.report.rowsOut + 1L) * data.columnWidths.size

        if (cells > MAX_XLSX_CELLS) {
            throw IOException("This table is too large for Excel export on a phone. Export as CSV instead.")
        }
    }

    private fun workingDirectory(): File {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Could not create a working folder. Check the free storage space.")
        }

        return directory
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")

        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)

            while (true) {
                val count = input.read(buffer)

                if (count < 0) {
                    break
                }

                digest.update(buffer, 0, count)
            }
        }

        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PASTED_NAME = "pasted data"
        const val MAX_ROWS = 1_000_000
        const val MAX_TEXT_BYTES = 200L * 1024 * 1024
        const val MAX_XLSX_BYTES = 50L * 1024 * 1024

        private const val MAX_XLSX_CELLS = 2_000_000L
        private const val INPUT_PREVIEW_ROWS = 6
        private const val OUTPUT_PREVIEW_ROWS = 100
        private const val PROGRESS_INTERVAL = 500
    }
}
