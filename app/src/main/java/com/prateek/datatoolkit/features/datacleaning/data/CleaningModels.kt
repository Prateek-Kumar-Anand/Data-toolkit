package com.prateek.datatoolkit.features.datacleaning.data

import com.prateek.datatoolkit.core.table.DataFormat
import com.prateek.datatoolkit.features.datacleaning.domain.CleaningReport
import java.io.File

/** A table that has been imported and is ready to be cleaned. The rows stay on disk. */
class Dataset(
    val name: String,
    val format: DataFormat,
    val file: File,
    val header: List<String>,
    val rowCount: Int,
    val preview: List<List<String>>,
    val fingerprint: String
)

/** The result of a cleaning run. The full output stays on disk; only a preview is in memory. */
class CleanedData(
    val file: File,
    val report: CleaningReport,
    val quality: Int,
    val preview: List<List<String>>,
    val columnWidths: List<Int>
) {
    val isEmpty: Boolean
        get() {
            return preview.isEmpty()
        }
}
