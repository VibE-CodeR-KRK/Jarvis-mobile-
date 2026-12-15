package com.example.pdf

import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure-JVM approximate text width measurer used for unit tests and fallback sizing.
 * Handles ASCII, Devanagari/Hindi, CJK, and emoji surrogate pairs safely.
 */
class ApproximateTextWidthMeasurer(
    private val config: PdfLayoutConfig = PdfLayoutConfig(),
) : TextWidthMeasurer {
    override fun measureWidth(text: String, style: PdfTextStyle): Float {
        if (text.isEmpty()) return 0f
        val size = config.fontSizeFor(style)
        var total = 0f
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            val charCount = Character.charCount(cp)
            total += widthFactorForCodePoint(cp, style) * size
            i += charCount
        }
        return total
    }

    private fun widthFactorForCodePoint(codePoint: Int, style: PdfTextStyle): Float {
        if (style == PdfTextStyle.CODE) {
            return if (isWideCodePoint(codePoint)) 1.05f else 0.6f
        }
        return when {
            isCombiningMark(codePoint) -> 0.0f
            isEmojiOrPictograph(codePoint) -> 1.05f
            isWideCodePoint(codePoint) -> 0.92f
            codePoint == ' '.code -> 0.28f
            codePoint == '\t'.code -> 1.12f
            codePoint in listOf('i'.code, 'l'.code, 'I'.code, '1'.code, '.'.code, ','.code, ':'.code, ';'.code, '!'.code, '\''.code, '|'.code) -> 0.28f
            codePoint in listOf('m'.code, 'w'.code, 'M'.code, 'W'.code) -> 0.82f
            codePoint in 'A'.code..'Z'.code -> 0.64f
            else -> 0.52f
        }
    }

    private fun isWideCodePoint(cp: Int): Boolean {
        return cp in 0x0900..0x097F || // Devanagari (Hindi)
            cp in 0x1100..0x11FF ||
            cp in 0x2E80..0x9FFF ||
            cp in 0xAC00..0xD7AF
    }

    private fun isEmojiOrPictograph(cp: Int): Boolean {
        return cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF
    }
}

private fun isCombiningMark(cp: Int): Boolean {
    val type = Character.getType(cp)
    return type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt()
}

/**
 * Splits a string into atomic Unicode clusters so UTF-16 surrogate pairs (emoji) and
 * combining marks (Hindi matras/virama) are never torn apart during hard wrapping.
 */
fun splitIntoUnicodeClusters(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val clusters = mutableListOf<String>()
    var i = 0
    while (i < text.length) {
        val start = i
        val cp = Character.codePointAt(text, i)
        i += Character.charCount(cp)
        while (i < text.length) {
            val nextCp = Character.codePointAt(text, i)
            if (isCombiningMark(nextCp) || nextCp == 0x200D || nextCp == 0xFE0F) {
                i += Character.charCount(nextCp)
                // If ZWJ, pull in the next code point so joined emoji stay intact.
                if (nextCp == 0x200D && i < text.length) {
                    val joinedCp = Character.codePointAt(text, i)
                    i += Character.charCount(joinedCp)
                }
            } else {
                break
            }
        }
        clusters += text.substring(start, i)
    }
    return clusters
}

/**
 * Pure-Kotlin line wrapper supporting explicit newlines, word wrapping, and safe hard wrapping
 * of overly long unbroken tokens (URLs, code identifiers, emoji sequences, Hindi text).
 */
fun wrapTextToLines(
    text: String,
    maxWidthPt: Float,
    style: PdfTextStyle,
    measurer: TextWidthMeasurer,
): List<String> {
    val safeMaxWidth = maxWidthPt.coerceAtLeast(1f)
    val explicitLines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val result = mutableListOf<String>()

    for (rawLine in explicitLines) {
        if (rawLine.isEmpty()) {
            result += ""
            continue
        }
        if (measurer.measureWidth(rawLine, style) <= safeMaxWidth) {
            result += rawLine
            continue
        }

        val words = splitPreservingSpaces(rawLine)
        val current = StringBuilder()

        for (token in words) {
            if (token.isEmpty()) continue
            val isWhitespace = token.all { it.isWhitespace() }
            if (current.isEmpty()) {
                if (isWhitespace) continue
                if (measurer.measureWidth(token, style) <= safeMaxWidth) {
                    current.append(token)
                } else {
                    val chunks = hardWrapToken(token, safeMaxWidth, style, measurer)
                    for (idx in 0 until chunks.lastIndex) {
                        result += chunks[idx]
                    }
                    current.append(chunks.last())
                }
            } else {
                val candidate = current.toString() + token
                if (measurer.measureWidth(candidate, style) <= safeMaxWidth) {
                    current.append(token)
                } else {
                    result += current.toString().trimEnd()
                    current.clear()
                    if (isWhitespace) continue
                    if (measurer.measureWidth(token, style) <= safeMaxWidth) {
                        current.append(token)
                    } else {
                        val chunks = hardWrapToken(token, safeMaxWidth, style, measurer)
                        for (idx in 0 until chunks.lastIndex) {
                            result += chunks[idx]
                        }
                        current.append(chunks.last())
                    }
                }
            }
        }
        if (current.isNotEmpty()) {
            result += current.toString().trimEnd()
        }
    }

    return if (result.isEmpty()) listOf("") else result
}

private fun splitPreservingSpaces(line: String): List<String> {
    val tokens = mutableListOf<String>()
    val buf = StringBuilder()
    var inSpace = line[0].isWhitespace()
    for (ch in line) {
        val sp = ch.isWhitespace()
        if (sp != inSpace) {
            tokens += buf.toString()
            buf.clear()
            inSpace = sp
        }
        buf.append(ch)
    }
    if (buf.isNotEmpty()) tokens += buf.toString()
    return tokens
}

private fun hardWrapToken(
    token: String,
    maxWidthPt: Float,
    style: PdfTextStyle,
    measurer: TextWidthMeasurer,
): List<String> {
    val clusters = splitIntoUnicodeClusters(token)
    if (clusters.isEmpty()) return listOf("")
    val out = mutableListOf<String>()
    val buf = StringBuilder()
    for (cluster in clusters) {
        if (buf.isEmpty()) {
            buf.append(cluster)
        } else {
            val candidate = buf.toString() + cluster
            if (measurer.measureWidth(candidate, style) <= maxWidthPt) {
                buf.append(cluster)
            } else {
                out += buf.toString()
                buf.clear()
                buf.append(cluster)
            }
        }
    }
    if (buf.isNotEmpty()) out += buf.toString()
    return out
}

/**
 * Estimates height of the page-1 document header block in points.
 */
fun estimateHeaderHeightPt(
    header: PdfDocHeader,
    config: PdfLayoutConfig,
    measurer: TextWidthMeasurer,
): Float {
    val titleLines = wrapTextToLines(header.title, config.contentWidthPt, PdfTextStyle.TITLE, measurer)
    var height = titleLines.size * config.lineHeightFor(PdfTextStyle.TITLE)
    val metaLine = buildString {
        append(header.dateLabel)
        if (header.modelName.isNotBlank()) {
            append("  ·  ")
            append(header.modelName)
        }
    }
    height += 4f
    val metaLines = wrapTextToLines(metaLine, config.contentWidthPt, PdfTextStyle.META, measurer)
    height += metaLines.size * config.lineHeightFor(PdfTextStyle.META)
    if (header.subtitle.isNotBlank()) {
        val subLines = wrapTextToLines(header.subtitle, config.contentWidthPt, PdfTextStyle.META, measurer)
        height += subLines.size * config.lineHeightFor(PdfTextStyle.META)
    }
    height += 16f // Divider + bottom breathing space
    return height
}

/**
 * Measures height of a single [PdfBlock] using [measurer] and [config].
 */
fun measureBlockHeightPt(
    block: PdfBlock,
    config: PdfLayoutConfig,
    measurer: TextWidthMeasurer,
): Float {
    val width = config.contentWidthPt
    return when (block) {
        is PdfBlock.Spacer -> block.heightPt
        is PdfBlock.Heading -> {
            val style = headingStyleFor(block.level)
            val lines = wrapTextToLines(PdfMarkdownParser.stripInlineMarkdown(block.text), width, style, measurer)
            val topPad = if (block.level == 1) 8f else 6f
            topPad + lines.size * config.lineHeightFor(style) + 2f
        }
        is PdfBlock.Paragraph -> {
            val lines = wrapTextToLines(PdfMarkdownParser.stripInlineMarkdown(block.text), width, PdfTextStyle.BODY, measurer)
            lines.size * config.lineHeightFor(PdfTextStyle.BODY)
        }
        is PdfBlock.BulletItem -> {
            val lines = wrapTextToLines(
                PdfMarkdownParser.stripInlineMarkdown(block.text),
                (width - config.listIndentPt).coerceAtLeast(40f),
                PdfTextStyle.BODY,
                measurer,
            )
            lines.size * config.lineHeightFor(PdfTextStyle.BODY)
        }
        is PdfBlock.NumberedItem -> {
            val lines = wrapTextToLines(
                PdfMarkdownParser.stripInlineMarkdown(block.text),
                (width - config.listIndentPt - 6f).coerceAtLeast(40f),
                PdfTextStyle.BODY,
                measurer,
            )
            lines.size * config.lineHeightFor(PdfTextStyle.BODY)
        }
        is PdfBlock.CodeBlock -> {
            val innerWidth = (width - config.codePaddingPt * 2f).coerceAtLeast(40f)
            val lines = wrapTextToLines(block.code, innerWidth, PdfTextStyle.CODE, measurer)
            val langHeader = if (block.language.isNotBlank()) config.lineHeightFor(PdfTextStyle.META) + 2f else 0f
            config.codePaddingPt * 2f + langHeader + lines.size * config.lineHeightFor(PdfTextStyle.CODE)
        }
        is PdfBlock.TableBlock -> {
            val colCount = max(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
            val colWidth = (width / colCount).coerceAtLeast(24f)
            val innerCellW = (colWidth - config.tableCellPaddingXPt * 2f).coerceAtLeast(12f)
            var total = measureTableRowHeightPt(block.headers, innerCellW, PdfTextStyle.TABLE_HEADER, config, measurer)
            for (row in block.rows) {
                total += measureTableRowHeightPt(row, innerCellW, PdfTextStyle.TABLE_CELL, config, measurer)
            }
            total + 2f
        }
        is PdfBlock.MessageSectionHeader -> {
            val labelLines = wrapTextToLines(block.roleLabel, width, PdfTextStyle.ROLE_HEADER, measurer)
            val metaLines = if (block.metaLabel.isNotBlank()) {
                wrapTextToLines(block.metaLabel, width, PdfTextStyle.META, measurer)
            } else {
                emptyList()
            }
            6f + labelLines.size * config.lineHeightFor(PdfTextStyle.ROLE_HEADER) +
                metaLines.size * config.lineHeightFor(PdfTextStyle.META) + 4f
        }
    }
}

private fun measureTableRowHeightPt(
    cells: List<String>,
    innerCellWidthPt: Float,
    style: PdfTextStyle,
    config: PdfLayoutConfig,
    measurer: TextWidthMeasurer,
): Float {
    val maxLines = cells.maxOfOrNull { cell ->
        wrapTextToLines(PdfMarkdownParser.stripInlineMarkdown(cell), innerCellWidthPt, style, measurer).size
    }?.coerceAtLeast(1) ?: 1
    return config.tableCellPaddingYPt * 2f + maxLines * config.lineHeightFor(style)
}

internal fun headingStyleFor(level: Int): PdfTextStyle = when (level) {
    1 -> PdfTextStyle.HEADING_1
    2 -> PdfTextStyle.HEADING_2
    else -> PdfTextStyle.HEADING_3
}

/**
 * Pure-Kotlin pagination engine. Splits oversized paragraphs, code blocks, and tables across
 * pages cleanly so nothing is clipped or dropped. Page numbers are guaranteed `1..totalPages`.
 */
fun paginateBlocks(
    blocks: List<PdfBlock>,
    header: PdfDocHeader,
    config: PdfLayoutConfig = PdfLayoutConfig(),
    measurer: TextWidthMeasurer = ApproximateTextWidthMeasurer(config),
): List<PdfPageLayout> {
    val pages = mutableListOf<MutableList<PdfPlacedBlock>>()
    var currentPage = mutableListOf<PdfPlacedBlock>()
    val firstHeaderHeight = estimateHeaderHeightPt(header, config, measurer)
    var cursorY = config.marginTopPt + firstHeaderHeight

    fun startNewPage() {
        pages += currentPage
        currentPage = mutableListOf()
        cursorY = config.marginTopPt
    }

    fun availableSpace(): Float = (config.contentBottomYPt - cursorY).coerceAtLeast(0f)

    fun placeBlock(block: PdfBlock, height: Float) {
        val spacing = if (block is PdfBlock.Spacer) 0f else config.blockSpacingPt
        currentPage += PdfPlacedBlock(block = block, topYPt = cursorY, heightPt = height)
        cursorY += height + spacing
    }

    // Queue allows splitting oversized blocks cleanly in place.
    val queue = ArrayDeque<PdfBlock>(blocks)
    while (queue.isNotEmpty()) {
        val block = queue.removeFirst()
        val height = measureBlockHeightPt(block, config, measurer)
        val avail = availableSpace()

        // Avoid stranding a role header or heading at the very bottom of a page.
        val isHeaderLike = block is PdfBlock.MessageSectionHeader || block is PdfBlock.Heading
        if (isHeaderLike && currentPage.isNotEmpty() && avail < height + config.lineHeightFor(PdfTextStyle.BODY) * 2f) {
            startNewPage()
            queue.addFirst(block)
            continue
        }

        if (height <= avail) {
            placeBlock(block, height)
            continue
        }

        // Skip leading blank spacer at page break.
        if (block is PdfBlock.Spacer) {
            if (currentPage.isNotEmpty()) startNewPage()
            continue
        }

        // If the block fits cleanly on a fresh page, move it there intact.
        if (currentPage.isNotEmpty() && height <= config.usableBodyHeightPt) {
            startNewPage()
            placeBlock(block, height)
            continue
        }

        // Otherwise split oversized blocks (Paragraph / CodeBlock / TableBlock).
        when (block) {
            is PdfBlock.Paragraph -> {
                val lines = wrapTextToLines(
                    block.text,
                    config.contentWidthPt,
                    PdfTextStyle.BODY,
                    measurer,
                )
                val lineH = config.lineHeightFor(PdfTextStyle.BODY)
                val maxFitLines = (avail / lineH).toInt()
                if (maxFitLines <= 0 && currentPage.isNotEmpty()) {
                    startNewPage()
                    queue.addFirst(block)
                } else {
                    val takeCount = maxFitLines.coerceAtLeast(1).coerceAtMost(lines.size)
                    val firstPart = PdfBlock.Paragraph(lines.take(takeCount).joinToString("\n"))
                    placeBlock(firstPart, takeCount * lineH)
                    if (takeCount < lines.size) {
                        startNewPage()
                        queue.addFirst(PdfBlock.Paragraph(lines.drop(takeCount).joinToString("\n")))
                    }
                }
            }
            is PdfBlock.CodeBlock -> {
                val innerW = (config.contentWidthPt - config.codePaddingPt * 2f).coerceAtLeast(40f)
                val lines = wrapTextToLines(block.code, innerW, PdfTextStyle.CODE, measurer)
                val lineH = config.lineHeightFor(PdfTextStyle.CODE)
                val langHeader = if (block.language.isNotBlank()) config.lineHeightFor(PdfTextStyle.META) + 2f else 0f
                val overhead = config.codePaddingPt * 2f + langHeader
                val maxFitLines = ((avail - overhead) / lineH).toInt()
                if (maxFitLines <= 0 && currentPage.isNotEmpty()) {
                    startNewPage()
                    queue.addFirst(block)
                } else {
                    val takeCount = maxFitLines.coerceAtLeast(1).coerceAtMost(lines.size)
                    val part = PdfBlock.CodeBlock(
                        language = block.language,
                        code = lines.take(takeCount).joinToString("\n"),
                    )
                    placeBlock(part, overhead + takeCount * lineH)
                    if (takeCount < lines.size) {
                        startNewPage()
                        queue.addFirst(
                            PdfBlock.CodeBlock(
                                language = if (block.language.isNotBlank()) "${block.language} (cont.)" else "",
                                code = lines.drop(takeCount).joinToString("\n"),
                            )
                        )
                    }
                }
            }
            is PdfBlock.TableBlock -> {
                val colCount = max(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
                val innerCellW = ((config.contentWidthPt / colCount) - config.tableCellPaddingXPt * 2f).coerceAtLeast(12f)
                val headerH = measureTableRowHeightPt(block.headers, innerCellW, PdfTextStyle.TABLE_HEADER, config, measurer)
                var used = headerH + 2f
                val fitRows = mutableListOf<List<String>>()
                var rowIdx = 0
                while (rowIdx < block.rows.size) {
                    val rowH = measureTableRowHeightPt(block.rows[rowIdx], innerCellW, PdfTextStyle.TABLE_CELL, config, measurer)
                    if (fitRows.isNotEmpty() && used + rowH > avail) break
                    if (fitRows.isEmpty() && used + rowH > avail && currentPage.isNotEmpty()) break
                    fitRows += block.rows[rowIdx]
                    used += rowH
                    rowIdx++
                }
                if (fitRows.isEmpty() && currentPage.isNotEmpty()) {
                    startNewPage()
                    queue.addFirst(block)
                } else {
                    val firstChunk = PdfBlock.TableBlock(block.headers, fitRows)
                    placeBlock(firstChunk, used)
                    if (rowIdx < block.rows.size) {
                        startNewPage()
                        queue.addFirst(PdfBlock.TableBlock(block.headers, block.rows.drop(rowIdx)))
                    }
                }
            }
            else -> {
                // Non-splittable oversized element: put it on its own page so nothing is dropped.
                if (currentPage.isNotEmpty()) startNewPage()
                val clampedH = max(height, ceil(config.lineHeightFor(PdfTextStyle.BODY)))
                placeBlock(block, clampedH.coerceAtMost(config.usableBodyHeightPt))
            }
        }
    }

    if (currentPage.isNotEmpty() || pages.isEmpty()) {
        pages += currentPage
    }

    val total = pages.size
    return pages.mapIndexed { idx, items ->
        PdfPageLayout(
            pageNumber = idx + 1,
            totalPages = total,
            showDocumentHeader = idx == 0,
            headerHeightPt = if (idx == 0) firstHeaderHeight else 0f,
            items = items,
        )
    }
}
