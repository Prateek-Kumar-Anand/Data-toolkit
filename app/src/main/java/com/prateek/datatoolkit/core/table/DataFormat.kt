package com.prateek.datatoolkit.core.table

/** The table formats the app can read from and export to. */
enum class DataFormat(val extension: String, val mimeType: String) {
    CSV("csv", "text/csv"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    JSON("json", "application/json"),
    TXT("txt", "text/plain");

    companion object {
        /** Guesses a format from a file name's extension; defaults to CSV. */
        fun fromFileName(name: String): DataFormat {
            return when (name.substringAfterLast('.', "").lowercase()) {
                "xlsx", "xls" -> XLSX
                "json" -> JSON
                "txt" -> TXT
                else -> CSV
            }
        }
    }
}
