package com.prateek.datatoolkit.features.pdf.data

import android.content.Context
import android.net.Uri
import com.prateek.datatoolkit.core.image.SafeBitmap
import com.prateek.datatoolkit.core.io.FileGuards
import com.prateek.datatoolkit.core.io.displayNameOf
import com.prateek.datatoolkit.core.storage.OutputStorage
import com.prateek.datatoolkit.features.pdf.domain.PageRange
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * All file access for the PDF screen. Every function blocks, so call it from a background
 * dispatcher.
 */
class PdfRepository(private val context: Context) {
    private val inputDirectory = File(context.cacheDir, "pdf_inputs/${UUID.randomUUID()}")

    // Shared with other apps through the FileProvider (see res/xml/file_paths.xml).
    private val resultDirectory = File(context.cacheDir, "pdf_results")

    /** Copies a picked file into private storage and, for a PDF, reads its page count. */
    fun importFile(uri: Uri, isImage: Boolean): PdfInput {
        val name = context.displayNameOf(uri)

        val file = FileGuards.copyToTemp(
            context = context,
            uri = uri,
            prefix = "input_",
            suffix = if (isImage) ".img" else ".pdf",
            maxBytes = if (isImage) FileGuards.MAX_IMAGE_BYTES else MAX_PDF_BYTES,
            dir = ensure(inputDirectory)
        )

        try {
            val pages = if (isImage) {
                null
            } else {
                PdfHelper.pageCount(file)
            }

            return PdfInput(
                id = file.name,
                name = name,
                file = file,
                sizeBytes = file.length(),
                pageCount = pages
            )
        } catch (_: InvalidPasswordException) {
            file.delete()
            throw IOException("$name is password protected")
        } catch (error: Exception) {
            file.delete()
            throw IOException("$name could not be opened. It may be damaged or not a PDF.", error)
        } catch (_: OutOfMemoryError) {
            file.delete()
            throw IOException("$name needs more memory than the phone can give")
        }
    }

    fun merge(inputs: List<PdfInput>): PdfResult.Document {
        return createDocument("merged") { output ->
            PdfHelper.merge(inputs.map { it.file }, output)
            inputs.sumOf { it.pageCount ?: 0 }
        }
    }

    fun split(input: PdfInput, range: PageRange): PdfResult.Document {
        return createDocument("pages_${range.start}-${range.end}") { output ->
            PdfHelper.splitRange(input.file, range.start, range.end, output)
            range.pageCount
        }
    }

    fun imagesToPdf(inputs: List<PdfInput>, onImage: (number: Int) -> Unit): PdfResult.Document {
        return createDocument("images") { output ->
            PdfHelper.imagesToPdf(
                count = inputs.size,
                loadImage = { index ->
                    onImage(index + 1)
                    SafeBitmap.decodeFile(inputs[index].file, MAX_IMAGE_DIMENSION)
                },
                output = output
            )
        }
    }

    fun extractText(input: PdfInput): PdfResult.Text {
        val output = newResultFile("text", "txt")

        return guard(output) {
            output.bufferedWriter().use { writer ->
                PdfHelper.extractText(input.file, writer)
            }

            var preview = ""
            var characters = 0L

            output.reader().use { reader ->
                val buffer = CharArray(PREVIEW_CHARS)

                while (true) {
                    val count = reader.read(buffer)

                    if (count < 0) {
                        break
                    }

                    if (preview.length < PREVIEW_CHARS) {
                        preview += String(buffer, 0, minOf(count, PREVIEW_CHARS - preview.length))
                    }

                    characters += count
                }
            }

            PdfResult.Text(output, preview, characters)
        }
    }

    /** Saves a result into Downloads/Output/PDF/. */
    fun save(result: PdfResult): OutputStorage.SavedFile {
        return OutputStorage.saveFile(
            context,
            OutputStorage.Module.PDF,
            result.file,
            result.file.name,
            result.mimeType
        )
    }

    fun delete(file: File) {
        file.delete()
    }

    /** Removes the imported copies. Results stay, because another app may still be reading one. */
    fun clearInputs() {
        inputDirectory.deleteRecursively()
    }

    private fun createDocument(prefix: String, write: (File) -> Int): PdfResult.Document {
        val output = newResultFile(prefix, "pdf")

        return guard(output) {
            val pages = write(output)
            PdfResult.Document(output, pages)
        }
    }

    /** Removes a partial result on failure and turns "out of memory" into a normal error. */
    private fun <T> guard(output: File, block: () -> T): T {
        try {
            return block()
        } catch (_: OutOfMemoryError) {
            output.delete()
            throw IOException("These files need more memory than the phone can give")
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    private fun newResultFile(prefix: String, extension: String): File {
        val name = "${prefix}_${System.currentTimeMillis()}.$extension"
        return File(ensure(resultDirectory), name)
    }

    private fun ensure(directory: File): File {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Could not create a working folder. Check the free storage space.")
        }

        return directory
    }

    private companion object {
        const val MAX_PDF_BYTES = 300L * 1024 * 1024
        const val MAX_IMAGE_DIMENSION = 2600
        const val PREVIEW_CHARS = 20_000
    }
}
