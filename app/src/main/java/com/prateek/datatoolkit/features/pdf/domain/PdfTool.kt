package com.prateek.datatoolkit.features.pdf.domain

/** The operations offered by the PDF screen, and how many input files each one takes. */
enum class PdfTool(
    val minimumFiles: Int,
    val maximumFiles: Int,
    val takesImages: Boolean = false
) {
    MERGE(minimumFiles = 2, maximumFiles = 50),
    SPLIT(minimumFiles = 1, maximumFiles = 1),
    EXTRACT_TEXT(minimumFiles = 1, maximumFiles = 1),
    IMAGES_TO_PDF(minimumFiles = 1, maximumFiles = 60, takesImages = true);

    val allowsMultiple: Boolean
        get() {
            return maximumFiles > 1
        }
}
