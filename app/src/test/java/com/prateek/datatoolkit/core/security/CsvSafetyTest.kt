package com.prateek.datatoolkit.core.security

import org.junit.Assert.assertEquals
import org.junit.Test

class CsvSafetyTest {
    @Test
    fun prefixesFormulasButKeepsNumbersAndPhoneNumbers() {
        assertEquals("'@cmd", CsvSafety.sanitizeCell("@cmd"))
        assertEquals("-12.5", CsvSafety.sanitizeCell("-12.5"))
        assertEquals("+91 98765 43210", CsvSafety.sanitizeCell("+91 98765 43210"))
    }
}
