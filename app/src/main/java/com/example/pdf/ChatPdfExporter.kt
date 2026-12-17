package com.example.pdf

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Renders a [PdfExportDocument] using Android's built-in [PdfDocument] and [StaticLayout].
 * Zero extra dependencies and zero storage permissions.
 *
 * Using [StaticLayout.Builder] ensures proper Unicode shaping (including Hindi/Devanagari
 * conjuncts and matras), bidi handling, and emoji fallback font rendering.
 */
object ChatPdfExporter {
    internal const val SHARE_CACHE_DIR = "exports"
    private const val STALE_EXPORT_MAX_AGE_MS = 60L * 60L * 1000L // 1 hour

    // Crisp print-friendly light palette
    private const val COLOR_INK = 0xFF141B1E.toInt()
    private const val COLOR_MUTED = 0xFF53636B.toInt()
    private const val COLOR_ACCENT = 0xFF0E7466.toInt()
    private const val COLOR_RULE = 0xFFD2DCE0.toInt()
    private const val COLOR_CODE_BG = 0xFFF3F6F8.toInt()
    private const val COLOR_CODE_BORDER = 0xFFD5DFE5.toInt()
    private const val COLOR_INLINE_CODE_BG = 0xFFEAEEF1.toInt()
    private const val COLOR_TABLE_HEADER_BG = 0xFFE6F0EE.toInt()
    private const val COLOR_TABLE_BORDER = 0xFFC5D0D6.toInt()
    private const val COLOR_ROLE_USER_BG = 0xFFEEF2F4.toInt()
    private const val COLOR_ROLE_BOT_BG = 0xFFE8F3F1.toInt()

    private class PdfPaints(val config: PdfLayoutConfig) {
        val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.titleSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val meta = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = config.metaSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val h1 = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.h1SizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val h2 = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.h2SizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val h3 = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_ACCENT
            textSize = config.h3SizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.bodySizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val code = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.codeSizePt
            typeface = Typeface.MONOSPACE
        }
        val codeLang = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_ACCENT
            textSize = config.metaSizePt - 0.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val tableHeader = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.tableSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val tableCell = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.tableSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val roleHeader = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_ACCENT
            textSize = config.roleHeaderSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val roleHeaderUser = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = config.roleHeaderSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val footer = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = config.footerSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }
        val accentBar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = COLOR_ACCENT
        }
    }

    private sealed interface DrawOp {
        val heightPt: Float
        fun draw(canvas: Canvas, x: Float, y: Float, paints: PdfPaints, config: PdfLayoutConfig)
    }

    private class HeaderOp(
        private val titleLayout: StaticLayout,
        private val metaLayout: StaticLayout,
        private val subtitleLayout: StaticLayout?,
        override val heightPt: Float,
    ) : DrawOp {
        override fun draw(canvas: Canvas, x: Float, y: Float, paints: PdfPaints, config: PdfLayoutConfig) {
            // Subtle accent bar at top of document
            canvas.drawRoundRect(
                RectF(x, y, x + 36f, y + 3.5f),
                2f,
                2f,
                paints.accentBar,
            )
            var curY = y + 9f
            drawLayout(canvas, titleLayout, x, curY)
            curY += titleLayout.height + 4f
            drawLayout(canvas, metaLayout, x, curY)
            curY += metaLayout.height
            if (subtitleLayout != null) {
                curY += 2f
                drawLayout(canvas, subtitleLayout, x, curY)
                curY += subtitleLayout.height
            }
            curY += 9f
            paints.stroke.color = COLOR_RULE
            paints.stroke.strokeWidth = 0.9f
            canvas.drawLine(x, curY, x + config.contentWidthPt, curY, paints.stroke)
        }
    }

    private class TextOp(
        private val layout: StaticLayout,
        private val topPadPt: Float = 0f,
        private val indentPt: Float = 0f,
        private val marker: String? = null,
        private val markerPaint: TextPaint? = null,
        override val heightPt: Float,
    ) : DrawOp {
        override fun draw(canvas: Canvas, x: Float, y: Float, paints: PdfPaints, config: PdfLayoutConfig) {
            val topY = y + topPadPt
            if (marker != null && markerPaint != null) {
                val baseline = topY + layout.getLineBaseline(0).toFloat()
                canvas.drawText(marker, x + 2f, baseline, markerPaint)
            }
            drawLayout(canvas, layout, x + indentPt, topY)
        }
    }

    private class RoleHeaderOp(
        private val isUser: Boolean,
        private val roleLayout: StaticLayout,
        private val metaLayout: StaticLayout?,
        override val heightPt: Float,
    ) : DrawOp {
        override fun draw(canvas: Canvas, x: Float, y: Float, paints: PdfPaints, config: PdfLayoutConfig) {
            val bgHeight = heightPt - 4f
            paints.fill.color = if (isUser) COLOR_ROLE_USER_BG else COLOR_ROLE_BOT_BG
            val rect = RectF(x, y, x + config.contentWidthPt, y + bgHeight)
            canvas.drawRoundRect(rect, 5f, 5f, paints.fill)

            var curY = y + 5f
            drawLayout(canvas, roleLayout, x + 8f, curY)
            curY += roleLayout.height
            if (metaLayout != null) {
                curY += 1f
                drawLayout(canvas, metaLayout, x + 8f, curY)
            }
        }
    }

    private class CodeOp(
        private val language: String,
        private val langLayout: StaticLayout?,
        private val codeLayout: StaticLayout,
        override val heightPt: Float,
    ) : DrawOp {
        override fun draw(canvas: Canvas, x: Float, y: Float, paints: PdfPaints, config: PdfLayoutConfig) {
            val rect = RectF(x, y, x + config.contentWidthPt, y + heightPt)
            paints.fill.color = COLOR_CODE_BG
            canvas.drawRoundRect(rect, 5f, 5f, paints.fill)
            paints.stroke.color = COLOR_CODE_BORDER
            paints.stroke.strokeWidth = 0.75f
            canvas.drawRoundRect(rect, 5f, 5f, paints.stroke)

            var curY = y + config.codePaddingPt
            if (language.isNotBlank() && langLayout != null) {
                drawLayout(canvas, langLayout, x + config.codePaddingPt, curY)
                curY += langLayout.height + 4f
            }
            drawLayout(canvas, codeLayout, x + config.codePaddingPt, curY)
        }
    }

    private data class MeasuredTableRow(
        val cellLayouts: List<StaticLayout>,
        val heightPt: Float,
    )

    private class TableOp(
        private val headerRow: MeasuredTableRow,
        private val bodyRows: List<MeasuredTableRow>,
        private val colWidths: List<Float>,
        override val heightPt: Float,
    ) : DrawOp {
        override fun draw(canvas: Canvas, x: Float, y: Float, paints: PdfPaints, config: PdfLayoutConfig) {
            var curY = y
            val totalWidth = colWidths.sum()
            paints.stroke.color = COLOR_TABLE_BORDER
            paints.stroke.strokeWidth = 0.6f

            // Header row
            paints.fill.color = COLOR_TABLE_HEADER_BG
            canvas.drawRect(x, curY, x + totalWidth, curY + headerRow.heightPt, paints.fill)
            drawTableRow(canvas, x, curY, headerRow, colWidths, paints, config)
            curY += headerRow.heightPt

            // Body rows
            for (row in bodyRows) {
                drawTableRow(canvas, x, curY, row, colWidths, paints, config)
                curY += row.heightPt
            }
        }

        private fun drawTableRow(
            canvas: Canvas,
            startX: Float,
            rowY: Float,
            row: MeasuredTableRow,
            widths: List<Float>,
            paints: PdfPaints,
            config: PdfLayoutConfig,
        ) {
            var cellX = startX
            for (i in widths.indices) {
                val w = widths[i]
                canvas.drawRect(cellX, rowY, cellX + w, rowY + row.heightPt, paints.stroke)
                row.cellLayouts.getOrNull(i)?.let { layout ->
                    drawLayout(
                        canvas,
                        layout,
                        cellX + config.tableCellPaddingXPt,
                        rowY + config.tableCellPaddingYPt,
                    )
                }
                cellX += w
            }
        }
    }

    private class SpacerOp(override val heightPt: Float) : DrawOp {
        override fun draw(canvas: Canvas, x: Float, y: Float, paints: PdfPaints, config: PdfLayoutConfig) = Unit
    }

    /**
     * Renders [document] directly to an arbitrary [OutputStream] and returns the number of pages written.
     */
    fun writeToStream(
        document: PdfExportDocument,
        output: OutputStream,
        config: PdfLayoutConfig = PdfLayoutConfig(),
    ): Int {
        val paints = PdfPaints(config)
        val pages = buildRenderedPages(document, paints, config)
        val totalPages = pages.size
        val pdf = PdfDocument()
        try {
            val pageW = config.pageWidthPt.roundToInt()
            val pageH = config.pageHeightPt.roundToInt()

            pages.forEachIndexed { index, ops ->
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                val page = pdf.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                var cursorY = config.marginTopPt
                for (op in ops) {
                    op.draw(canvas, config.marginLeftPt, cursorY, paints, config)
                    cursorY += op.heightPt
                    if (op !is SpacerOp && op !is HeaderOp) {
                        cursorY += config.blockSpacingPt
                    }
                }

                drawFooter(canvas, index + 1, totalPages, paints, config)
                pdf.finishPage(page)
            }

            pdf.writeTo(output)
            output.flush()
            return totalPages
        } finally {
            pdf.close()
        }
    }

    /**
     * Writes the PDF to a user-selected document URI returned by `ActivityResultContracts.CreateDocument`.
     */
    fun writeToUri(
        context: Context,
        uri: Uri,
        document: PdfExportDocument,
        config: PdfLayoutConfig = PdfLayoutConfig(),
    ): Int {
        val stream = context.contentResolver.openOutputStream(uri)
            ?: throw IOException("Could not open destination for writing.")
        stream.use { out ->
            return writeToStream(document, out, config)
        }
    }

    /**
     * Writes the PDF inside `cacheDir/exports/` for sharing via FileProvider.
     * Validates canonical path containment and removes stale temporary exports.
     */
    fun writeToShareCacheFile(
        context: Context,
        document: PdfExportDocument,
        config: PdfLayoutConfig = PdfLayoutConfig(),
    ): Pair<File, Int> {
        val exportsDir = File(context.cacheDir, SHARE_CACHE_DIR)
        if (!exportsDir.exists() && !exportsDir.mkdirs()) {
            throw IOException("Could not create temporary PDF export folder.")
        }
        cleanupOldExports(exportsDir)

        val safeName = PdfMarkdownParser.sanitizePdfFilename(document.suggestedFilename.removeSuffix(".pdf"))
        val target = File(exportsDir, safeName)
        val canonicalDir = exportsDir.canonicalPath
        val canonicalTarget = target.canonicalPath
        if (!canonicalTarget.startsWith(canonicalDir + File.separator)) {
            throw SecurityException("Blocked invalid PDF export path.")
        }

        val pageCount = target.outputStream().buffered().use { out ->
            writeToStream(document, out, config)
        }
        return target to pageCount
    }

    /**
     * Opens the system share sheet for a PDF previously written with [writeToShareCacheFile].
     */
    fun sharePdfFile(
        context: Context,
        pdfFile: File,
        chooserTitle: String,
    ) {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, pdfFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, pdfFile.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    private fun cleanupOldExports(exportsDir: File) {
        val cutoff = System.currentTimeMillis() - STALE_EXPORT_MAX_AGE_MS
        exportsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".pdf", ignoreCase = true) && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    private fun buildRenderedPages(
        document: PdfExportDocument,
        paints: PdfPaints,
        config: PdfLayoutConfig,
    ): List<List<DrawOp>> {
        val pages = mutableListOf<MutableList<DrawOp>>()
        var currentPage = mutableListOf<DrawOp>()
        val contentW = config.contentWidthPt.roundToInt().coerceAtLeast(100)
        val maxBodyY = config.contentBottomYPt
        var cursorY = config.marginTopPt

        fun newPage() {
            pages += currentPage
            currentPage = mutableListOf()
            cursorY = config.marginTopPt
        }

        fun available(): Float = (maxBodyY - cursorY).coerceAtLeast(0f)

        fun place(op: DrawOp) {
            currentPage += op
            cursorY += op.heightPt
            if (op !is SpacerOp && op !is HeaderOp) {
                cursorY += config.blockSpacingPt
            }
        }

        // Page 1 header
        val headerOp = buildHeaderOp(document.header, paints, contentW)
        place(headerOp)

        val queue = ArrayDeque<Pair<PdfBlock, CharSequence?>>(document.blocks.map { it to null })
        while (queue.isNotEmpty()) {
            val (block, preStyled) = queue.removeFirst()
            if (block is PdfBlock.Spacer) {
                if (currentPage.isNotEmpty() && block.heightPt <= available()) {
                    place(SpacerOp(block.heightPt))
                }
                continue
            }

            when (block) {
                is PdfBlock.Heading -> {
                    val paint = when (block.level) {
                        1 -> paints.h1
                        2 -> paints.h2
                        else -> paints.h3
                    }
                    val topPad = if (block.level == 1) 8f else 5f
                    val styled = buildInlineSpannable(block.text, isCodeBase = false)
                    val layout = buildStaticLayout(styled, paint, contentW, lineSpacingMult = 1.25f)
                    val op = TextOp(layout = layout, topPadPt = topPad, heightPt = topPad + layout.height + 2f)
                    // Avoid stranding a heading at the bottom of a page.
                    if (currentPage.size > 1 && available() < op.heightPt + 28f) {
                        newPage()
                    }
                    place(op)
                }

                is PdfBlock.MessageSectionHeader -> {
                    val isUser = block.roleLabel.equals("You", ignoreCase = true)
                    val rolePaint = if (isUser) paints.roleHeaderUser else paints.roleHeader
                    val innerW = (contentW - 16).coerceAtLeast(40)
                    val roleLayout = buildStaticLayout(block.roleLabel, rolePaint, innerW, lineSpacingMult = 1.2f)
                    val metaLayout = if (block.metaLabel.isNotBlank()) {
                        buildStaticLayout(block.metaLabel, paints.meta, innerW, lineSpacingMult = 1.2f)
                    } else {
                        null
                    }
                    val totalH = 5f + roleLayout.height + (if (metaLayout != null) 1f + metaLayout.height else 0f) + 9f
                    val op = RoleHeaderOp(isUser, roleLayout, metaLayout, totalH)
                    if (currentPage.size > 1 && available() < totalH + 34f) {
                        newPage()
                    }
                    place(op)
                }

                is PdfBlock.BulletItem -> {
                    val indent = config.listIndentPt.roundToInt()
                    val innerW = (contentW - indent).coerceAtLeast(40)
                    val styled = buildInlineSpannable(block.text, isCodeBase = false)
                    val layout = buildStaticLayout(styled, paints.body, innerW, lineSpacingMult = 1.32f)
                    val op = TextOp(
                        layout = layout,
                        indentPt = config.listIndentPt,
                        marker = "•",
                        markerPaint = paints.body,
                        heightPt = layout.height.toFloat(),
                    )
                    if (op.heightPt > available() && currentPage.isNotEmpty()) {
                        newPage()
                    }
                    place(op)
                }

                is PdfBlock.NumberedItem -> {
                    val marker = "${block.number}."
                    val indentPt = max(config.listIndentPt, paints.body.measureText("$marker  "))
                    val innerW = (contentW - indentPt.roundToInt()).coerceAtLeast(40)
                    val styled = buildInlineSpannable(block.text, isCodeBase = false)
                    val layout = buildStaticLayout(styled, paints.body, innerW, lineSpacingMult = 1.32f)
                    val op = TextOp(
                        layout = layout,
                        indentPt = indentPt,
                        marker = marker,
                        markerPaint = paints.body,
                        heightPt = layout.height.toFloat(),
                    )
                    if (op.heightPt > available() && currentPage.isNotEmpty()) {
                        newPage()
                    }
                    place(op)
                }

                is PdfBlock.Paragraph -> {
                    val styled = preStyled ?: buildInlineSpannable(block.text, isCodeBase = false)
                    val fullLayout = buildStaticLayout(styled, paints.body, contentW, lineSpacingMult = 1.34f)
                    if (fullLayout.height <= available()) {
                        place(TextOp(layout = fullLayout, heightPt = fullLayout.height.toFloat()))
                    } else if (fullLayout.height <= config.usableBodyHeightPt && currentPage.isNotEmpty()) {
                        newPage()
                        place(TextOp(layout = fullLayout, heightPt = fullLayout.height.toFloat()))
                    } else {
                        val splitIndex = findSplitCharIndex(fullLayout, available())
                        if (splitIndex <= 0 && currentPage.isNotEmpty()) {
                            newPage()
                            queue.addFirst(block to styled)
                        } else if (splitIndex in 1 until styled.length) {
                            val firstSeq = trimTrailingWhitespace(styled.subSequence(0, splitIndex))
                            val restSeq = trimLeadingNewlines(styled.subSequence(splitIndex, styled.length))
                            if (firstSeq.isNotEmpty()) {
                                val firstLayout = buildStaticLayout(
                                    firstSeq,
                                    paints.body,
                                    contentW,
                                    lineSpacingMult = 1.34f,
                                )
                                place(TextOp(layout = firstLayout, heightPt = firstLayout.height.toFloat()))
                            }
                            if (restSeq.isNotEmpty()) {
                                if (currentPage.isNotEmpty()) {
                                    newPage()
                                }
                                queue.addFirst(PdfBlock.Paragraph(restSeq.toString()) to restSeq)
                            }
                        } else {
                            // Single line taller than remaining space; place intact so nothing is dropped.
                            if (currentPage.isNotEmpty()) newPage()
                            place(TextOp(layout = fullLayout, heightPt = fullLayout.height.toFloat()))
                        }
                    }
                }

                is PdfBlock.CodeBlock -> {
                    val pad = config.codePaddingPt
                    val innerW = (contentW - (pad * 2f).roundToInt()).coerceAtLeast(40)
                    val langLayout = if (block.language.isNotBlank()) {
                        buildStaticLayout(block.language, paints.codeLang, innerW, lineSpacingMult = 1.15f)
                    } else {
                        null
                    }
                    val langOverhead = if (langLayout != null) langLayout.height + 4f else 0f
                    val overhead = pad * 2f + langOverhead
                    val codeText = block.code.ifEmpty { " " }
                    val fullLayout = buildStaticLayout(codeText, paints.code, innerW, lineSpacingMult = 1.3f)
                    val fullH = overhead + fullLayout.height

                    if (fullH <= available()) {
                        place(CodeOp(block.language, langLayout, fullLayout, fullH))
                    } else if (fullH <= config.usableBodyHeightPt && currentPage.isNotEmpty()) {
                        newPage()
                        place(CodeOp(block.language, langLayout, fullLayout, fullH))
                    } else {
                        val splitIdx = findSplitCharIndex(fullLayout, available() - overhead)
                        if (splitIdx <= 0 && currentPage.isNotEmpty()) {
                            newPage()
                            queue.addFirst(block to null)
                        } else if (splitIdx in 1 until codeText.length) {
                            val firstPart = codeText.substring(0, splitIdx).trimEnd('\n')
                            val restPart = codeText.substring(splitIdx).trimStart('\n')
                            val firstLayout = buildStaticLayout(
                                firstPart.ifEmpty { " " },
                                paints.code,
                                innerW,
                                lineSpacingMult = 1.3f,
                            )
                            place(CodeOp(block.language, langLayout, firstLayout, overhead + firstLayout.height))
                            if (restPart.isNotEmpty()) {
                                newPage()
                                val contLang = if (block.language.isNotBlank()) {
                                    "${block.language.removeSuffix(" (cont.)")} (cont.)"
                                } else {
                                    ""
                                }
                                queue.addFirst(PdfBlock.CodeBlock(contLang, restPart) to null)
                            }
                        } else {
                            if (currentPage.isNotEmpty()) newPage()
                            place(CodeOp(block.language, langLayout, fullLayout, fullH))
                        }
                    }
                }

                is PdfBlock.TableBlock -> {
                    val colCount = max(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
                    val colWidth = config.contentWidthPt / colCount
                    val colWidths = List(colCount) { colWidth }
                    val innerCellW = (colWidth - config.tableCellPaddingXPt * 2f).roundToInt().coerceAtLeast(16)

                    val headerRow = measureTableRow(block.headers, colCount, innerCellW, paints.tableHeader, config)
                    val bodyRows = block.rows.map { row ->
                        measureTableRow(row, colCount, innerCellW, paints.tableCell, config)
                    }

                    val avail = available()
                    var used = headerRow.heightPt
                    val fitRows = mutableListOf<MeasuredTableRow>()
                    var rowIdx = 0
                    while (rowIdx < bodyRows.size) {
                        val r = bodyRows[rowIdx]
                        if (fitRows.isNotEmpty() && used + r.heightPt > avail) break
                        if (fitRows.isEmpty() && used + r.heightPt > avail && currentPage.isNotEmpty()) break
                        fitRows += r
                        used += r.heightPt
                        rowIdx++
                    }

                    if (bodyRows.isNotEmpty() && fitRows.isEmpty() && currentPage.isNotEmpty()) {
                        newPage()
                        queue.addFirst(block to null)
                    } else {
                        place(TableOp(headerRow, fitRows, colWidths, used))
                        if (rowIdx < bodyRows.size) {
                            newPage()
                            queue.addFirst(
                                PdfBlock.TableBlock(
                                    headers = block.headers,
                                    rows = block.rows.drop(rowIdx),
                                ) to null
                            )
                        }
                    }
                }

                is PdfBlock.Spacer -> Unit
            }
        }

        if (currentPage.isNotEmpty() || pages.isEmpty()) {
            pages += currentPage
        }
        return pages
    }

    private fun buildHeaderOp(
        header: PdfDocHeader,
        paints: PdfPaints,
        contentW: Int,
    ): HeaderOp {
        val titleLayout = buildStaticLayout(header.title, paints.title, contentW, lineSpacingMult = 1.2f)
        val metaText = buildString {
            append(header.dateLabel)
            if (header.modelName.isNotBlank()) {
                append("  ·  ")
                append(header.modelName)
            }
        }
        val metaLayout = buildStaticLayout(metaText, paints.meta, contentW, lineSpacingMult = 1.25f)
        val subtitleLayout = if (header.subtitle.isNotBlank()) {
            buildStaticLayout(header.subtitle, paints.meta, contentW, lineSpacingMult = 1.25f)
        } else {
            null
        }
        val totalH = 9f + titleLayout.height + 4f + metaLayout.height +
            (if (subtitleLayout != null) 2f + subtitleLayout.height else 0f) + 18f
        return HeaderOp(titleLayout, metaLayout, subtitleLayout, totalH)
    }

    private fun measureTableRow(
        cells: List<String>,
        colCount: Int,
        innerCellW: Int,
        paint: TextPaint,
        config: PdfLayoutConfig,
    ): MeasuredTableRow {
        val layouts = List(colCount) { idx ->
            val raw = cells.getOrElse(idx) { "" }
            val styled = buildInlineSpannable(raw, isCodeBase = false)
            buildStaticLayout(styled, paint, innerCellW, lineSpacingMult = 1.25f)
        }
        val maxContentH = layouts.maxOfOrNull { it.height } ?: ceil(paint.textSize).toInt()
        val rowH = config.tableCellPaddingYPt * 2f + maxContentH.toFloat()
        return MeasuredTableRow(layouts, rowH)
    }

    private fun findSplitCharIndex(layout: StaticLayout, maxHeightPt: Float): Int {
        if (maxHeightPt <= 0f || layout.lineCount <= 1) return 0
        var lastFittingLine = -1
        for (line in 0 until layout.lineCount) {
            if (layout.getLineBottom(line) <= maxHeightPt) {
                lastFittingLine = line
            } else {
                break
            }
        }
        return if (lastFittingLine < 0) 0 else layout.getLineEnd(lastFittingLine)
    }

    private fun trimTrailingWhitespace(seq: CharSequence): CharSequence {
        var end = seq.length
        while (end > 0 && seq[end - 1].isWhitespace()) end--
        return if (end == seq.length) seq else seq.subSequence(0, end)
    }

    private fun trimLeadingNewlines(seq: CharSequence): CharSequence {
        var start = 0
        while (start < seq.length && (seq[start] == '\n' || seq[start] == '\r')) start++
        return if (start == 0) seq else seq.subSequence(start, seq.length)
    }

    private fun buildInlineSpannable(raw: String, isCodeBase: Boolean): CharSequence {
        if (isCodeBase) return raw
        val runs = PdfMarkdownParser.parseInlineMarkdownRuns(raw)
        if (runs.isEmpty()) return raw
        val ssb = SpannableStringBuilder()
        for (run in runs) {
            val start = ssb.length
            ssb.append(run.text)
            val end = ssb.length
            if (end <= start) continue
            when (run.kind) {
                InlineSpanKind.BOLD -> ssb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineSpanKind.ITALIC -> ssb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineSpanKind.CODE -> {
                    ssb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    ssb.setSpan(BackgroundColorSpan(COLOR_INLINE_CODE_BG), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                InlineSpanKind.NORMAL -> Unit
            }
        }
        return ssb
    }

    private fun buildStaticLayout(
        text: CharSequence,
        paint: TextPaint,
        widthPx: Int,
        lineSpacingMult: Float,
    ): StaticLayout {
        val safeWidth = widthPx.coerceAtLeast(8)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, safeWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, lineSpacingMult)
            .setIncludePad(true)
            .build()
    }

    private fun drawLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawFooter(
        canvas: Canvas,
        pageNumber: Int,
        totalPages: Int,
        paints: PdfPaints,
        config: PdfLayoutConfig,
    ) {
        val lineY = config.pageHeightPt - config.marginBottomPt - config.footerHeightPt + 6f
        paints.stroke.color = COLOR_RULE
        paints.stroke.strokeWidth = 0.6f
        canvas.drawLine(
            config.marginLeftPt,
            lineY,
            config.pageWidthPt - config.marginRightPt,
            lineY,
            paints.stroke,
        )
        val textY = lineY + 14f
        canvas.drawText("PALM · Exported locally", config.marginLeftPt, textY, paints.footer)
        val pageText = "Page $pageNumber of $totalPages"
        val textW = paints.footer.measureText(pageText)
        canvas.drawText(
            pageText,
            config.pageWidthPt - config.marginRightPt - textW,
            textY,
            paints.footer,
        )
    }
}
