package com.prateek.datatoolkit.core.table

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DigestSetTest {
    @Test
    fun remembersRowsAfterGrowing() {
        val set = DigestSet()

        for (number in 0 until 10_000) {
            assertTrue(set.add(listOf("row", number.toString())))
        }

        for (number in 0 until 10_000) {
            assertFalse(set.add(listOf("row", number.toString())))
        }
    }

    @Test
    fun cellBoundariesMatter() {
        val set = DigestSet()

        assertTrue(set.add(listOf("ab", "c")))
        assertTrue(set.add(listOf("a", "bc")))
    }
}
