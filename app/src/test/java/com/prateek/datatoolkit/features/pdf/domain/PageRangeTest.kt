package com.prateek.datatoolkit.features.pdf.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PageRangeTest {
    @Test
    fun acceptsARangeInsideTheDocument() {
        val result = PageRange.parse(" 2 ", "5", totalPages = 10)

        assertEquals(PageRange.Result.Valid(PageRange(2, 5)), result)
        assertEquals(4, PageRange(2, 5).pageCount)
    }

    @Test
    fun explainsWhyARangeIsRejected() {
        assertProblem(PageRange.Problem.MISSING, "", "2")
        assertProblem(PageRange.Problem.START_OUTSIDE, "0", "2")
        assertProblem(PageRange.Problem.REVERSED, "5", "2")
        assertProblem(PageRange.Problem.END_OUTSIDE, "1", "11")
    }

    private fun assertProblem(expected: PageRange.Problem, start: String, end: String) {
        assertEquals(PageRange.Result.Invalid(expected), PageRange.parse(start, end, totalPages = 10))
    }
}
