package com.prateek.datatoolkit.core.table

import java.io.IOException
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JsonTableTest {
    private fun read(json: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        JsonTableSource { StringReader(json) }.forEachRow { rows.add(it) }
        return rows
    }

    @Test
    fun headerIsTheUnionOfAllKeys() {
        val rows = read("""[{"a": "1"}, {"b": 2, "a": null}]""")

        assertEquals(listOf(listOf("a", "b"), listOf("1", ""), listOf("", "2")), rows)
    }

    @Test
    fun writtenJsonReadsBackUnchanged() {
        val rows = listOf(listOf("name", "note"), listOf("A \"B\"", "tab\there\nand a new line"))
        val json = StringBuilder()
        val writer = JsonTableWriter(json)
        rows.forEach(writer::writeRow)
        writer.finish()

        assertEquals(rows, read(json.toString()))
    }

    @Test
    fun reportsBrokenJson() {
        assertThrows(IOException::class.java) {
            read("""[{"a": }""")
        }
    }
}
