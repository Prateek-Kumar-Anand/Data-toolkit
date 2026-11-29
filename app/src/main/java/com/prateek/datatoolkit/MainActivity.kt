package com.prateek.datatoolkit

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.prateek.datatoolkit.databinding.ActivityMainBinding
import com.prateek.datatoolkit.features.conversion.ui.FileConversionActivity
import com.prateek.datatoolkit.features.datacleaning.ui.DataCleaningActivity
import com.prateek.datatoolkit.features.email.ui.EmailExtractionActivity
import com.prateek.datatoolkit.features.excel.ui.ExcelCsvActivity
import com.prateek.datatoolkit.features.invoice.ui.InvoiceOcrActivity
import com.prateek.datatoolkit.features.ocr.ui.OcrActivity
import com.prateek.datatoolkit.features.pdf.ui.PdfActivity
import com.prateek.datatoolkit.features.scraping.ui.WebScrapingActivity
import com.prateek.datatoolkit.features.workflow.ui.WorkflowActivity
import com.prateek.datatoolkit.navigation.BottomNav

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnWorkflow.setOnClickListener { open(WorkflowActivity::class.java) }
        binding.btnCleaning.setOnClickListener { open(DataCleaningActivity::class.java) }
        binding.btnOcr.setOnClickListener { open(OcrActivity::class.java) }
        binding.btnPdf.setOnClickListener { open(PdfActivity::class.java) }
        binding.btnExcel.setOnClickListener { open(ExcelCsvActivity::class.java) }
        binding.btnConversion.setOnClickListener { open(FileConversionActivity::class.java) }
        binding.btnScraping.setOnClickListener { open(WebScrapingActivity::class.java) }
        binding.btnEmail.setOnClickListener { open(EmailExtractionActivity::class.java) }
        binding.btnInvoice.setOnClickListener { open(InvoiceOcrActivity::class.java) }

        BottomNav.bind(this, BottomNav.TOOLS)
    }

    /** Starts [cls] with a subtle slide+fade instead of the platform's default abrupt cut. */
    private fun open(cls: Class<*>) {
        startActivity(Intent(this, cls))
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
    }
}
