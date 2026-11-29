package com.prateek.datatoolkit.core.table

/**
 * A table that can be read one row at a time, as often as needed.
 *
 * Working row by row (instead of building a `List<List<String>>`) is what keeps memory use flat
 * no matter how big the file is. The first row delivered is always the header.
 */
fun interface TableSource {
    fun forEachRow(onRow: (List<String>) -> Unit)
}

/** Wraps an in-memory table, for small inputs such as pasted text and workflow steps. */
fun List<List<String>>.asTableSource(): TableSource {
    val rows = this
    return TableSource { onRow ->
        rows.forEach(onRow)
    }
}
