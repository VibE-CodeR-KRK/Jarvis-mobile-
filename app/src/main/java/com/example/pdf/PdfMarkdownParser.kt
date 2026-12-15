package com.example.pdf

import com.example.data.local.MessageEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin Markdown parser and document builder for PALM PDF exports.
 * Untrusted model text is treated strictly as display text — never executed or used as raw file paths.
 */
object PdfMarkdownParser {
    private val headingRegex = Regex("""^(#{1,6})\s+(.*)$""")
    private val bulletRegex = Regex("""^\s*[-*•]\s+(.*)$""")
    private val numberedRegex = Regex("""^\s*(\d+)[.)]\s+(.*)$""")
    private val fenceOpenRegex = Regex("""^\s*```([A-Za-z0-9_+#.\-]*)\s*$""")
    private val fenceCloseRegex = Regex("""^\s*```\s*$""")
    private val tableSeparatorCellRegex = Regex("""^:?-{2,}:?$""")
    private val filenameUnsafeRegex = Regex("""[^A-Za-z0-9_\- ]+""")
    private val whitespaceCollapseRegex = Regex("""[\s_\-]+""")

    fun parseMarkdown(markdown: String): List<PdfBlock> {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val blocks = mutableListOf<PdfBlock>()
        val paragraphBuffer = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuffer.isNotEmpty()) {
                val joined = paragraphBuffer.joinToString("\n").trim()
                if (joined.isNotEmpty()) {
                    blocks += PdfBlock.Paragraph(joined)
                }
                paragraphBuffer.clear()
            }
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Fenced code block
            val fenceMatch = fenceOpenRegex.matchEntire(line)
            if (fenceMatch != null) {
                flushParagraph()
                val lang = fenceMatch.groupValues[1].trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !fenceCloseRegex.matches(lines[i])) {
                    codeLines += lines[i]
                    i++
                }
                if (i < lines.size && fenceCloseRegex.matches(lines[i])) {
                    i++
                }
                blocks += PdfBlock.CodeBlock(
                    language = lang,
                    code = codeLines.joinToString("\n"),
                )
                continue
            }

            // Blank line closes paragraph
            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }

            // Simple Markdown pipe table: header row + separator row (+ optional body rows)
            if (isPipeRow(line) && i + 1 < lines.size && isTableSeparatorRow(lines[i + 1])) {
                flushParagraph()
                val headers = splitTableRow(line)
                val colCount = headers.size.coerceAtLeast(1)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && isPipeRow(lines[i]) && lines[i].isNotBlank()) {
                    val rawCells = splitTableRow(lines[i])
                    rows += normalizeTableRow(rawCells, colCount)
                    i++
                }
                blocks += PdfBlock.TableBlock(headers = headers, rows = rows)
                continue
            }

            // Heading (# .. ###### clamped to 1..3)
            val headingMatch = headingRegex.matchEntire(trimmed)
            if (headingMatch != null) {
                flushParagraph()
                val level = headingMatch.groupValues[1].length.coerceIn(1, 3)
                val text = headingMatch.groupValues[2].trim()
                if (text.isNotEmpty()) {
                    blocks += PdfBlock.Heading(level = level, text = text)
                }
                i++
                continue
            }

            // Bullet list item
            val bulletMatch = bulletRegex.matchEntire(line)
            if (bulletMatch != null) {
                flushParagraph()
                val text = bulletMatch.groupValues[1].trim()
                if (text.isNotEmpty()) {
                    blocks += PdfBlock.BulletItem(text = text)
                }
                i++
                continue
            }

            // Numbered list item
            val numberedMatch = numberedRegex.matchEntire(line)
            if (numberedMatch != null) {
                flushParagraph()
                val num = numberedMatch.groupValues[1].toIntOrNull() ?: 1
                val text = numberedMatch.groupValues[2].trim()
                if (text.isNotEmpty()) {
                    blocks += PdfBlock.NumberedItem(number = num, text = text)
                }
                i++
                continue
            }

            // Regular prose line
            paragraphBuffer += line.trimEnd()
            i++
        }

        flushParagraph()
        return blocks
    }

    /**
     * Parses inline `**bold**`, `*italic*`, and `` `code` `` markers into display runs.
     * Always terminates linearly with no catastrophic regex backtracking.
     */
    fun parseInlineMarkdownRuns(input: String): List<InlineTextRun> {
        if (input.isEmpty()) return emptyList()
        val runs = mutableListOf<InlineTextRun>()
        val normalBuf = StringBuilder()

        fun flushNormal() {
            if (normalBuf.isNotEmpty()) {
                runs += InlineTextRun(normalBuf.toString(), InlineSpanKind.NORMAL)
                normalBuf.clear()
            }
        }

        var i = 0
        val len = input.length
        while (i < len) {
            val ch = input[i]
            when {
                ch == '`' -> {
                    val end = input.indexOf('`', startIndex = i + 1)
                    if (end > i + 1) {
                        flushNormal()
                        runs += InlineTextRun(input.substring(i + 1, end), InlineSpanKind.CODE)
                        i = end + 1
                    } else {
                        normalBuf.append(ch)
                        i++
                    }
                }
                ch == '*' && i + 1 < len && input[i + 1] == '*' -> {
                    val end = input.indexOf("**", startIndex = i + 2)
                    if (end > i + 2) {
                        flushNormal()
                        runs += InlineTextRun(input.substring(i + 2, end), InlineSpanKind.BOLD)
                        i = end + 2
                    } else {
                        normalBuf.append("**")
                        i += 2
                    }
                }
                ch == '*' -> {
                    val end = input.indexOf('*', startIndex = i + 1)
                    if (end > i + 1 && input[i + 1] != ' ' && input[end - 1] != ' ') {
                        flushNormal()
                        runs += InlineTextRun(input.substring(i + 1, end), InlineSpanKind.ITALIC)
                        i = end + 1
                    } else {
                        normalBuf.append(ch)
                        i++
                    }
                }
                else -> {
                    normalBuf.append(ch)
                    i++
                }
            }
        }
        flushNormal()
        return runs
    }

    /**
     * Strips inline Markdown markers into plain text for width estimation and wrapping.
     */
    fun stripInlineMarkdown(input: String): String {
        val runs = parseInlineMarkdownRuns(input)
        if (runs.isEmpty()) return ""
        return buildString(input.length) {
            for (run in runs) append(run.text)
        }
    }

    /**
     * Sanitizes any untrusted title/label into a safe `.pdf` filename with no path traversal.
     */
    fun sanitizePdfFilename(rawTitle: String, fallback: String = "palm-export"): String {
        val noTraversal = rawTitle
            .replace("..", " ")
            .replace('/', ' ')
            .replace('\\', ' ')
            .replace('\u0000', ' ')
        val cleaned = filenameUnsafeRegex.replace(noTraversal, " ")
        val collapsed = whitespaceCollapseRegex.replace(cleaned.trim(), "-")
            .trim('-', '.', ' ')
            .lowercase(Locale.ROOT)
        val base = if (collapsed.isBlank()) {
            fallback.lowercase(Locale.ROOT).trim().ifBlank { "palm-export" }
        } else {
            collapsed
        }
        val capped = if (base.length > 48) base.substring(0, 48).trimEnd('-', '.') else base
        val safeBase = capped.ifBlank { "palm-export" }
        return "$safeBase.pdf"
    }

    fun formatExportDate(
        epochMs: Long,
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm", locale)
        sdf.timeZone = timeZone
        return sdf.format(Date(epochMs))
    }

    fun buildSingleReplyDocument(
        message: MessageEntity,
        conversationTitle: String,
        exportedAtMs: Long = System.currentTimeMillis(),
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): PdfExportDocument {
        val title = conversationTitle.trim().ifBlank { "PALM Reply" }
        val modelName = message.modelName.trim().ifBlank { "PALM Local Model" }
        val dateLabel = formatExportDate(exportedAtMs, locale, timeZone)
        val subtitle = buildString {
            append("Exported reply")
            if (message.sourceNote.isNotBlank()) {
                append(" · ")
                append(message.sourceNote.trim())
            }
        }
        val parsedBlocks = parseMarkdown(message.content)
        val safeBlocks = if (parsedBlocks.isEmpty()) {
            listOf(PdfBlock.Paragraph(message.content.ifBlank { "(Empty reply)" }))
        } else {
            parsedBlocks
        }
        return PdfExportDocument(
            header = PdfDocHeader(
                title = title,
                dateLabel = dateLabel,
                modelName = modelName,
                subtitle = subtitle,
            ),
            blocks = safeBlocks,
            suggestedFilename = sanitizePdfFilename("$title-reply", fallback = "palm-reply"),
        )
    }

    fun buildConversationDocument(
        title: String,
        messages: List<MessageEntity>,
        exportedAtMs: Long = System.currentTimeMillis(),
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): PdfExportDocument {
        val safeTitle = title.trim().ifBlank { "PALM Chat" }
        val distinctModels = messages
            .filter { it.role.equals("ASSISTANT", ignoreCase = true) }
            .map { it.modelName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val modelSummary = when {
            distinctModels.isEmpty() -> "PALM Local Model"
            distinctModels.size == 1 -> distinctModels.first()
            distinctModels.size == 2 -> "${distinctModels[0]}, ${distinctModels[1]}"
            else -> "${distinctModels[0]} + ${distinctModels.size - 1} more"
        }
        val dateLabel = formatExportDate(exportedAtMs, locale, timeZone)
        val blocks = mutableListOf<PdfBlock>()

        messages.forEachIndexed { index, msg ->
            if (index > 0) {
                blocks += PdfBlock.Spacer(10f)
            }
            val isUser = msg.role.equals("USER", ignoreCase = true)
            val roleLabel = if (isUser) "You" else msg.modelName.trim().ifBlank { "PALM" }
            val metaParts = mutableListOf<String>()
            metaParts += formatExportDate(msg.createdAt, locale, timeZone)
            if (!isUser && msg.tokensPerSec > 0f) {
                metaParts += String.format(Locale.US, "%.1f tok/s", msg.tokensPerSec)
            }
            if (msg.sourceNote.isNotBlank()) {
                metaParts += msg.sourceNote.trim().take(120)
            }
            blocks += PdfBlock.MessageSectionHeader(
                roleLabel = roleLabel,
                metaLabel = metaParts.joinToString(" · "),
            )

            val parsed = parseMarkdown(msg.content)
            if (parsed.isEmpty()) {
                blocks += PdfBlock.Paragraph(msg.content.ifBlank { "(Empty message)" })
            } else {
                blocks += parsed
            }
        }

        if (blocks.isEmpty()) {
            blocks += PdfBlock.Paragraph("No messages in this conversation.")
        }

        return PdfExportDocument(
            header = PdfDocHeader(
                title = safeTitle,
                dateLabel = dateLabel,
                modelName = modelSummary,
                subtitle = "Full conversation (${messages.size} ${if (messages.size == 1) "message" else "messages"})",
            ),
            blocks = blocks,
            suggestedFilename = sanitizePdfFilename(safeTitle, fallback = "palm-chat"),
        )
    }

    private fun isPipeRow(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.contains('|') && trimmed.replace("|", "").isNotBlank()
    }

    private fun isTableSeparatorRow(line: String): Boolean {
        val cells = splitTableRow(line)
        return cells.isNotEmpty() && cells.all { tableSeparatorCellRegex.matches(it.trim()) }
    }

    internal fun splitTableRow(line: String): List<String> {
        var trimmed = line.trim()
        if (trimmed.startsWith('|')) trimmed = trimmed.substring(1)
        if (trimmed.endsWith('|')) trimmed = trimmed.substring(0, trimmed.length - 1)
        return trimmed.split('|').map { it.trim() }
    }

    private fun normalizeTableRow(cells: List<String>, colCount: Int): List<String> {
        return List(colCount) { idx -> cells.getOrElse(idx) { "" } }
    }
}
