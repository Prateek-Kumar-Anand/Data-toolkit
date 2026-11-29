package com.prateek.datatoolkit.features.ocr.domain

/** [layoutText] = [text] with table rows rebuilt as TAB-separated lines (see [OcrLayout]). */
data class OcrResult(
    val text: String,
    val blockCount: Int,
    val lines: List<OcrLine> = emptyList(),
    val layoutText: String = text,
    val bookText: String = text
)

/** One recognized word/token and its bounding box, in the coordinate space of the (possibly
 *  preprocessed/resized) bitmap that was actually recognized. */
data class OcrWord(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

/** One recognized line - ML Kit's own line grouping - plus its constituent words, in reading
 *  order. This is the unit [com.prateek.datatoolkit.features.invoice.domain.ReceiptTableDetector]
 *  reasons about: a receipt's item table is a run of these, and each word's horizontal
 *  position is what lets column boundaries be inferred instead of assumed. */
data class OcrLine(
    val text: String,
    val words: List<OcrWord>,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val block: Int = 0
) {
    val height: Int get() {
        return bottom - top
    }
}
