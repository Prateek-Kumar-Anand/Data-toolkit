package com.prateek.datatoolkit.features.scraping.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.prateek.datatoolkit.R
import com.prateek.datatoolkit.core.database.CacheManager
import com.prateek.datatoolkit.core.quality.QualityScorer
import com.prateek.datatoolkit.core.storage.OutputStorage
import com.prateek.datatoolkit.core.storage.StoragePermissionHelper
import com.prateek.datatoolkit.core.ui.dp
import com.prateek.datatoolkit.core.ui.enableInnerScroll
import com.prateek.datatoolkit.core.ui.saveFileWithToast
import com.prateek.datatoolkit.databinding.ActivityWebScrapingBinding
import com.prateek.datatoolkit.features.excel.data.ExcelCsvHelper
import com.prateek.datatoolkit.features.scraping.data.ScrapeResult
import com.prateek.datatoolkit.features.scraping.data.Scraper
import com.prateek.datatoolkit.features.scraping.domain.ItemExtractor
import com.prateek.datatoolkit.features.scraping.domain.ManualSelectors
import com.prateek.datatoolkit.features.scraping.domain.ScrapedItem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WebScrapingActivity : AppCompatActivity() {
    private lateinit var binding: ActivityWebScrapingBinding
    private lateinit var cache: CacheManager
    private var lastResult: ScrapeResult? = null

    // All structured items detected across every URL scraped in the last run,
    // paired with the page they came from - this is what gets auto-exported to Excel.
    private var lastItems: List<ScrapedItem> = emptyList()

    private var lastItemSources: List<String> = emptyList()

    // The .xlsx built automatically as soon as scraping finishes, ready to auto-save into
    // Downloads/Output/Web_Scraping/ as soon as the user taps Save.
    private var pendingXlsxFile: File? = null

    // Auto-save (Downloads/Output/Web_Scraping/) needs WRITE_EXTERNAL_STORAGE on API 24-28
    // only; see StoragePermissionHelper.
    private val storagePermission = StoragePermissionHelper(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWebScrapingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.etText.enableInnerScroll()
        cache = CacheManager(this)

        binding.btnScrape.setOnClickListener { runScrape() }
        binding.btnSave.setOnClickListener { saveResults() }
        binding.btnSaveXlsx.setOnClickListener { saveXlsx() }
    }

    /** Splits the URL box into one or more targets - one URL per line (or comma-separated). */
    private fun parseUrls(raw: String): List<String> {
        return raw.split("\n", ",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map {
                if (!it.startsWith("http://", true) && !it.startsWith("https://", true)) {
                    "https://$it"
                } else {
                    it
                }
            }
            .distinct()
            .take(30)
    } // bounded run size

    /** Builds the manual-selector override from the "Custom Scraping" card, or null if the
     *  container field is blank (i.e. the user wants plain auto-detection). */
    private fun readManualSelectors(): ManualSelectors? {
        val container = binding.etContainerSelector.text.toString().trim()
        if (container.isBlank()) {
            return null
        }

        return ManualSelectors(
            containerSelector = container,
            titleSelector = binding.etTitleSelector.text.toString().trim(),
            priceSelector = binding.etPriceSelector.text.toString().trim(),
            descriptionSelector = binding.etDescriptionSelector.text.toString().trim(),
            imageSelector = binding.etImageSelector.text.toString().trim(),
            linkSelector = binding.etLinkSelector.text.toString().trim()
        )
    }

    private fun runScrape() {
        val urls = parseUrls(binding.etUrl.text.toString())
        if (urls.isEmpty()) {
            Toast.makeText(this, "Enter at least one URL first", Toast.LENGTH_SHORT).show()
            return
        }

        val manualSelectors = readManualSelectors()
        val customUserAgent = binding.etUserAgent.text.toString().trim()

        setBusy(true)
        binding.progressBar.max = urls.size
        binding.progressBar.progress = 0
        binding.tvStatus.text = getString(R.string.scraping_starting)
        binding.tvItemCount.text = ""
        renderItemsPreview(emptyList())

        lifecycleScope.launch {
            val allItems = mutableListOf<ScrapedItem>()
            val allSources = mutableListOf<String>()
            var pagesOk = 0
            var pagesFailed = 0
            val cacheHits = 0
            var lastGoodResult: ScrapeResult? = null
            val overallStart = System.currentTimeMillis()

            for ((index, url) in urls.withIndex()) {
                val pct = ((index) * 100) / urls.size
                binding.tvStatus.text = getString(
                    R.string.scraping_scraping_page_of,
                    index + 1,
                    urls.size,
                    pct
                )
                binding.tvItemCount.text = getString(R.string.scraping_item_s_found_so, allItems.size)
                val start = System.currentTimeMillis()

                // No cache shortcut here on purpose: a cached row only holds a text preview, so
                // reusing it left the item table/Excel export empty, and a cached *failure* would
                // have blocked that URL from ever being retried.
                try {
                    val result = Scraper.scrape(
                        url,
                        userAgent = customUserAgent.ifBlank { Scraper.DEFAULT_USER_AGENT },
                        manualSelectors = manualSelectors
                    )
                    lastResult = result
                    lastGoodResult = result
                    pagesOk++
                    allItems += result.items
                    repeat(result.items.size) { allSources += url }

                    if (urls.size == 1 || index == urls.lastIndex) {
                        binding.etText.setText(result.text)
                        binding.tvTitle.text = result.title
                        binding.tvLinks.text = buildString {
                            append("${result.links.size} links, ${result.tables.size} tables\n\n")
                            result.links.take(20).forEach { append("• $it\n") }
                        }
                    }

                    val quality = QualityScorer.scoreText(result.text)
                    cache.record(
                        feature = "SCRAPING",
                        inputText = url,
                        inputLabel = result.title.ifBlank { url },
                        outputPreview = result.text,
                        outputPath = null,
                        qualityScore = quality,
                        status = "SUCCESS",
                        retryCount = result.attempts - 1,
                        durationMs = System.currentTimeMillis() - start
                    )
                } catch (e: Exception) {
                    pagesFailed++

                    if (urls.size == 1) {
                        binding.tvStatus.text = getString(R.string.email_scrape_failed, e.message)
                    }

                    cache.record(
                        feature = "SCRAPING",
                        inputText = url,
                        inputLabel = url,
                        outputPreview = "Failed: ${e.message}",
                        outputPath = null,
                        qualityScore = 0,
                        status = "FAILED",
                        durationMs = System.currentTimeMillis() - start
                    )
                }

                binding.progressBar.progress = index + 1
                binding.tvItemCount.text = getString(R.string.scraping_item_s_found_so, allItems.size)
            }

            lastItems = allItems
            lastItemSources = allSources

            val totalMs = System.currentTimeMillis() - overallStart
            binding.tvStatus.text = if (pagesOk == 0 && cacheHits == 0) {
                "Failed to scrape ${urls.size} page(s) after retries"
            } else {
                val cacheNote = if (cacheHits > 0) {
                    "  •  $cacheHits from cache"
                } else {
                    ""
                }
                val failNote = if (pagesFailed > 0) {
                    "  •  $pagesFailed failed"
                } else {
                    ""
                }
                "Done: ${pagesOk + cacheHits}/${urls.size} page(s) ready in ${totalMs}ms$cacheNote$failNote  •  " +
                    "Quality: ${lastGoodResult?.let { QualityScorer.scoreText(it.text) } ?: 0}/100"
            }
            binding.tvItemCount.text = if (allItems.isEmpty()) {
                ""
            } else {
                "${allItems.size} item(s) found total"
            }

            renderItemsPreview(allItems)
            buildAutoXlsx(allItems, allSources)
            setBusy(false)
        }
    }

    // ---- Structured preview of scraped items, shown before export ----------------------------

    private fun renderItemsPreview(items: List<ScrapedItem>) {
        binding.itemsContainer.removeAllViews()
        binding.tvItemsEmptyState.visibility = if (items.isEmpty()) {
            View.VISIBLE
        } else {
            View.GONE
        }

        for ((index, item) in items.withIndex()) {
            binding.itemsContainer.addView(buildItemPreviewRow(item, index))
        }
    }

    private fun buildItemPreviewRow(item: ScrapedItem, index: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = ContextCompat.getDrawable(this@WebScrapingActivity, R.drawable.bg_input_field)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
                .apply { topMargin = dp(8) }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        headerRow.addView(TextView(this).apply {
            text = getString(
                R.string.scraping_text,
                index + 1,
                item.name?.ifBlank { null } ?: "(no name detected)"
            )
            setTextColor(colorOf(R.color.text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        if (!item.image.isNullOrBlank()) {
            headerRow.addView(TextView(this).apply {
                text = "🖼"
                textSize = 13f
                setPadding(dp(6), 0, 0, 0)
            })
        }

        row.addView(headerRow)

        val summary = listOfNotNull(
            item.price?.ifBlank { null }?.let { "💰 $it" },
            item.rating?.ifBlank { null }?.let { "★ $it" },
            item.category?.ifBlank { null },
            item.extra.takeIf { it.isNotEmpty() }?.let { "+${it.size} more field(s)" }
        ).joinToString("   ")
        if (summary.isNotBlank()) {
            row.addView(TextView(this).apply {
                text = summary
                setTextColor(colorOf(R.color.text_secondary))
                textSize = 12f
                setPadding(0, dp(3), 0, 0)
            })
        }

        if (!item.description.isNullOrBlank()) {
            row.addView(TextView(this).apply {
                text = item.description
                setTextColor(colorOf(R.color.text_secondary))
                textSize = 11.5f
                maxLines = 2
                setPadding(0, dp(3), 0, 0)
            })
        }

        if (!item.link.isNullOrBlank()) {
            row.addView(TextView(this).apply {
                text = item.link
                setTextColor(colorOf(R.color.primary))
                textSize = 10.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setPadding(0, dp(3), 0, 0)
            })
        }

        return row
    }

    /** Builds the .xlsx as soon as scraping finishes, ready to auto-save into
     *  Downloads/Output/Web_Scraping/ as soon as the user taps Save. */
    private fun buildAutoXlsx(items: List<ScrapedItem>, sources: List<String>) {
        lifecycleScope.launch {
            try {
                val rows = if (items.isNotEmpty()) {
                    ItemExtractor.toRows(items, includeSourceColumn = true, sources = sources)
                } else {
                    // Fallback schema when no structured cards were detected: one row per page.
                    val r = lastResult
                    listOf(
                        listOf("Title", "Source URL", "Links Found", "Tables Found", "Text Preview"),
                        listOf(
                            r?.title.orEmpty(),
                            r?.url.orEmpty(),
                            (r?.links?.size ?: 0).toString(),
                            (r?.tables?.size ?: 0).toString(),
                            r?.text?.take(300).orEmpty()
                        )
                    )
                }
                val file = withContext(Dispatchers.IO) {
                    val f = File(cacheDir, "scrape_${System.currentTimeMillis()}.xlsx")

                    if (items.isNotEmpty()) {
                        ExcelCsvHelper.writeXlsxWithImages(
                            rows,
                            f,
                            sheetName = "Scraped Data",
                            imageColumn = ItemExtractor.IMAGE_COLUMN_INDEX
                        )
                    } else {
                        ExcelCsvHelper.writeXlsx(rows, f, sheetName = "Scraped Data")
                    }

                    f
                }
                pendingXlsxFile = file
                binding.btnSaveXlsx.isEnabled = true
            } catch (e: Exception) {
                binding.btnSaveXlsx.isEnabled = false
                Toast
                    .makeText(
                        this@WebScrapingActivity,
                        "Could not prepare Excel export: ${e.message}",
                        Toast.LENGTH_LONG
                    )
                    .show()
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        binding.btnScrape.isEnabled = !busy
        binding.btnSave.isEnabled = !busy
        binding.btnSaveXlsx.isEnabled = !busy && pendingXlsxFile != null
        binding.progressBar.visibility = if (busy) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun saveResults() {
        val text = binding.etText.text.toString()
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to save yet", Toast.LENGTH_SHORT).show()
            return
        }

        storagePermission.runWithPermission { writeResults() }
    }

    private fun saveXlsx() {
        val file = pendingXlsxFile
        if (file == null || !file.exists()) {
            Toast.makeText(this, "Scrape a page first", Toast.LENGTH_SHORT).show()
            return
        }

        storagePermission.runWithPermission { writePendingXlsx(file) }
    }

    /** Builds the same combined text as before, then auto-saves it into
     *  Downloads/Output/Web_Scraping/ (auto-created, collision-proof name) instead of
     *  prompting the user to browse to a destination. */
    private fun writeResults() {
        val result = lastResult
        val text = binding.etText.text.toString()
        val content = buildString {
            append("URL: ${result?.url ?: binding.etUrl.text}\n")
            append("Title: ${result?.title ?: ""}\n\n")
            append(text)

            if (result != null) {
                append("\n\n--- LINKS ---\n")
                result.links.forEach { append("$it\n") }
            }
        }
        lifecycleScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    OutputStorage.saveBytes(
                        this@WebScrapingActivity, OutputStorage.Module.WEB_SCRAPING,
                        content.toByteArray(), "scrape_${System.currentTimeMillis()}.txt", "text/plain"
                    )
                }
                Toast
                    .makeText(this@WebScrapingActivity, "Saved to ${saved.humanPath}", Toast.LENGTH_LONG)
                    .show()
            } catch (e: Exception) {
                Toast
                    .makeText(this@WebScrapingActivity, "Save failed: ${e.message}", Toast.LENGTH_LONG)
                    .show()
            }
        }
    }

    private fun writePendingXlsx(file: File): Unit {
        saveFileWithToast(
            OutputStorage.Module.WEB_SCRAPING, file, file.name,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        )
    }

    private fun colorOf(resId: Int): Int {
        return ContextCompat.getColor(this, resId)
    }
}
