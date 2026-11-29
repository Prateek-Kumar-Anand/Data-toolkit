package com.prateek.datatoolkit.features.pdf.data

import java.io.File

/** A file the user picked, copied into private storage. [pageCount] is null for images. */
data class PdfInput(
    val id: String,
    val name: String,
    val file: File,
    val sizeBytes: Long,
    val pageCount: Int?
)

/** What an operation produced. */
sealed class PdfResult {
    abstract val file: File
    abstract val mimeType: String

    data class Document(
        override val file: File,
        val pageCount: Int
    ) : PdfResult() {
        override val mimeType: String = "application/pdf"
    }

    /** The full text is in [file]; only the beginning is kept in [preview]. */
    data class Text(
        override val file: File,
        val preview: String,
        val characterCount: Long
    ) : PdfResult() {
        override val mimeType: String = "text/plain"

        val isTruncated: Boolean
            get() {
                return characterCount > preview.length
            }
    }
}
