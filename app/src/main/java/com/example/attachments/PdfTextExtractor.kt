package com.example.attachments

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline PDF text extractor powered by com.tom-roush:pdfbox-android (Apache-2.0).
 * Reads page-by-page with strict page and character caps and reports honestly when a PDF
 * is truncated or appears to be scanned images without selectable text.
 */
class PdfTextExtractor(private val context: Context) {
    private val initialized = AtomicBoolean(false)

    private fun ensureInit() {
        if (initialized.compareAndSet(false, true)) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
    }

    fun extract(
        file: File,
        maxPages: Int = AttachmentLimits.MAX_PDF_PAGES_READ,
        maxChars: Int = AttachmentLimits.MAX_EXTRACTED_CHARS,
    ): Result<ExtractionResult> = runCatching {
        require(file.exists() && file.isFile) { "PDF file is missing." }
        require(file.length() <= AttachmentLimits.MAX_PDF_FILE_BYTES) {
            "PDF is larger than ${AttachmentLimits.MAX_PDF_FILE_BYTES / (1024 * 1024)} MB. Choose a smaller file."
        }
        ensureInit()

        PDDocument.load(file).use { doc ->
            val totalPages = doc.numberOfPages
            require(totalPages > 0) { "This PDF has no pages." }
            val pagesToRead = minOf(totalPages, maxPages)
            val stripper = PDFTextStripper()
            val sections = mutableListOf<ExtractedSection>()
            var charsRead = 0
            var truncatedByChars = false
            var pagesWithText = 0

            for (page in 1..pagesToRead) {
                stripper.startPage = page
                stripper.endPage = page
                val rawPage = stripper.getText(doc).orEmpty().trim()
                if (rawPage.isEmpty()) continue
                pagesWithText++
                val remaining = maxChars - charsRead
                if (remaining <= 0) {
                    truncatedByChars = true
                    break
                }
                val slice = if (rawPage.length > remaining) {
                    truncatedByChars = true
                    rawPage.substring(0, remaining).trim()
                } else {
                    rawPage
                }
                if (slice.isNotEmpty()) {
                    sections.add(ExtractedSection(label = "Page $page", text = slice))
                    charsRead += slice.length
                }
            }

            require(sections.isNotEmpty()) {
                "No selectable text found in this PDF. It may be scanned pages — attach a screenshot or photo to read text from it."
            }

            val truncatedByPages = totalPages > pagesToRead
            val isPartial = truncatedByPages || truncatedByChars
            val blankPages = pagesToRead - pagesWithText
            val note = buildString {
                if (isPartial) {
                    append("Read ${sections.size} of $totalPages pages")
                    if (truncatedByChars) append(" (stopped at text limit)")
                    append(".")
                } else {
                    append("Read $pagesWithText of $totalPages ${if (totalPages == 1) "page" else "pages"}.")
                }
                if (blankPages > 0) {
                    append(" $blankPages ${if (blankPages == 1) "page had" else "pages had"} no selectable text.")
                }
            }

            ExtractionResult(
                kind = AttachmentKind.PDF,
                sections = sections,
                totalCharsRead = charsRead,
                totalSectionsInDocument = totalPages,
                isPartiallyRead = isPartial || blankPages > 0,
                statusNote = note,
            )
        }
    }
}
