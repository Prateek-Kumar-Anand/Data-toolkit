package com.prateek.datatoolkit.features.pdf.domain

/** An inclusive, 1-based range of pages. */
data class PageRange(val start: Int, val end: Int) {
    val pageCount: Int
        get() {
            return end - start + 1
        }

    /** Why a typed range cannot be used. */
    enum class Problem { MISSING, START_OUTSIDE, END_OUTSIDE, REVERSED }

    sealed class Result {
        data class Valid(val range: PageRange) : Result()
        data class Invalid(val problem: Problem) : Result()
    }

    companion object {
        fun parse(startText: String, endText: String, totalPages: Int): Result {
            val start = startText.trim().toIntOrNull()
            val end = endText.trim().toIntOrNull()

            return when {
                start == null || end == null -> Result.Invalid(Problem.MISSING)
                start < 1 || start > totalPages -> Result.Invalid(Problem.START_OUTSIDE)
                end < start -> Result.Invalid(Problem.REVERSED)
                end > totalPages -> Result.Invalid(Problem.END_OUTSIDE)
                else -> Result.Valid(PageRange(start, end))
            }
        }
    }
}
