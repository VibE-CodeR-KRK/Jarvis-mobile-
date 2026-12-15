package com.example

import com.example.data.local.MessageEntity
import com.example.pdf.ApproximateTextWidthMeasurer
import com.example.pdf.InlineSpanKind
import com.example.pdf.PdfBlock
import com.example.pdf.PdfDocHeader
import com.example.pdf.PdfLayoutConfig
import com.example.pdf.PdfMarkdownParser
import com.example.pdf.PdfTextStyle
import com.example.pdf.measureBlockHeightPt
import com.example.pdf.paginateBlocks
import com.example.pdf.splitIntoUnicodeClusters
import com.example.pdf.wrapTextToLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class Step1PdfExportTest {

    private val config = PdfLayoutConfig()
    private val measurer = ApproximateTextWidthMeasurer(config)

    @Test
    fun parseMarkdown_supportsHeadingsListsCodeTablesAndUnicode() {
        val md = """
            # Main Title
            ## Subheading
            #### Clamped heading

            Hello **world** with `inline()` and *emphasis*.
            नमस्ते दुनिया 🚀

            - First bullet
            * Second bullet

            1. Step one
            2) Step two

            ```kotlin
            val greeting = "नमस्ते"
            println(greeting)
            ```

            | Name | Score |
            | --- | ---: |
            | Sam | 98 |
            | Priya | 100 | 
        """.trimIndent()

        val blocks = PdfMarkdownParser.parseMarkdown(md)
        assertEquals(PdfBlock.Heading(1, "Main Title"), blocks[0])
        assertEquals(PdfBlock.Heading(2, "Subheading"), blocks[1])
        assertEquals(PdfBlock.Heading(3, "Clamped heading"), blocks[2])
        assertTrue(blocks[3] is PdfBlock.Paragraph)
        val para = blocks[3] as PdfBlock.Paragraph
        assertTrue(para.text.contains("नमस्ते दुनिया 🚀"))
        assertEquals(PdfBlock.BulletItem("First bullet"), blocks[4])
        assertEquals(PdfBlock.BulletItem("Second bullet"), blocks[5])
        assertEquals(PdfBlock.NumberedItem(1, "Step one"), blocks[6])
        assertEquals(PdfBlock.NumberedItem(2, "Step two"), blocks[7])
        assertEquals(
            PdfBlock.CodeBlock("kotlin", "val greeting = \"नमस्ते\"\nprintln(greeting)"),
            blocks[8],
        )
        assertEquals(
            PdfBlock.TableBlock(
                headers = listOf("Name", "Score"),
                rows = listOf(listOf("Sam", "98"), listOf("Priya", "100")),
            ),
            blocks[9],
        )
    }

    @Test
    fun parseMarkdown_handlesUnclosedCodeFenceAndNormalizesShortTableRows() {
        val md = """
            | Col A | Col B | Col C |
            |---|---|---|
            | only one |

            ```python
            print("hi")
        """.trimIndent()

        val blocks = PdfMarkdownParser.parseMarkdown(md)
        assertEquals(
            PdfBlock.TableBlock(
                headers = listOf("Col A", "Col B", "Col C"),
                rows = listOf(listOf("only one", "", "")),
            ),
            blocks[0],
        )
        assertEquals(PdfBlock.CodeBlock("python", "print(\"hi\")"), blocks[1])
    }

    @Test
    fun parseInlineMarkdownRuns_parsesBoldItalicAndCode() {
        val runs = PdfMarkdownParser.parseInlineMarkdownRuns("Use **bold**, *italic*, and `code`.")
        assertEquals(InlineSpanKind.NORMAL, runs[0].kind)
        assertEquals("Use ", runs[0].text)
        assertEquals(InlineSpanKind.BOLD, runs[1].kind)
        assertEquals("bold", runs[1].text)
        assertEquals(InlineSpanKind.ITALIC, runs[3].kind)
        assertEquals("italic", runs[3].text)
        assertEquals(InlineSpanKind.CODE, runs[5].kind)
        assertEquals("code", runs[5].text)
        assertEquals("Use bold, italic, and code.", PdfMarkdownParser.stripInlineMarkdown("Use **bold**, *italic*, and `code`."))
    }

    @Test
    fun sanitizePdfFilename_blocksTraversalAndInvalidChars() {
        val sanitized = PdfMarkdownParser.sanitizePdfFilename("../../etc/palm secret\u0000")
        assertEquals("etc-palm-secret.pdf", sanitized)
        assertFalse(sanitized.contains(".."))
        assertFalse(sanitized.contains('/'))
        assertFalse(sanitized.contains('\\'))
        assertFalse(sanitized.contains('\u0000'))
        assertEquals("notes-2026.pdf", PdfMarkdownParser.sanitizePdfFilename("notes:2026?*\"<>|"))
        assertEquals("palm-export.pdf", PdfMarkdownParser.sanitizePdfFilename("///...   "))
        val longName = PdfMarkdownParser.sanitizePdfFilename("a".repeat(120))
        assertTrue(longName.endsWith(".pdf"))
        assertTrue(longName.length <= 52)
    }

    @Test
    fun textMeasurer_handlesEmptyRelativeSizesAndUnicode() {
        assertEquals(0f, measurer.measureWidth("", PdfTextStyle.BODY), 0.001f)
        val bodyW = measurer.measureWidth("Hello PALM", PdfTextStyle.BODY)
        val titleW = measurer.measureWidth("Hello PALM", PdfTextStyle.TITLE)
        assertTrue(titleW > bodyW)
        val hindiW = measurer.measureWidth("नमस्ते", PdfTextStyle.BODY)
        val emojiW = measurer.measureWidth("🚀🎉", PdfTextStyle.BODY)
        assertTrue(hindiW > 0f)
        assertTrue(emojiW > 0f)
        // Combining mark should not add significant extra width beyond its base character
        val baseW = measurer.measureWidth("क", PdfTextStyle.BODY)
        val markedW = measurer.measureWidth("कि", PdfTextStyle.BODY)
        assertEquals(baseW, markedW, 0.01f)
    }

    @Test
    fun wrapTextToLines_wrapsWordsAndHardWrapsWithoutSplittingSurrogates() {
        val sentence = "PALM runs offline on your phone and keeps every chat private."
        val wrapped = wrapTextToLines(sentence, maxWidthPt = 130f, style = PdfTextStyle.BODY, measurer = measurer)
        assertTrue(wrapped.size >= 3)
        wrapped.forEach { line ->
            assertTrue("Line exceeded max width: $line", measurer.measureWidth(line, PdfTextStyle.BODY) <= 130.5f)
        }

        val emojis = "🚀".repeat(20)
        val emojiLines = wrapTextToLines(emojis, maxWidthPt = 60f, style = PdfTextStyle.BODY, measurer = measurer)
        assertTrue(emojiLines.size >= 3)
        assertEquals(emojis, emojiLines.joinToString(""))
        // Verify no lone surrogates were created
        emojiLines.forEach { line ->
            var i = 0
            while (i < line.length) {
                val cp = Character.codePointAt(line, i)
                assertFalse("Lone surrogate found", Character.isHighSurrogate(line[i]) && Character.charCount(cp) == 1)
                assertFalse("Lone low surrogate found", Character.isLowSurrogate(line[i]))
                i += Character.charCount(cp)
            }
        }
    }

    @Test
    fun splitIntoUnicodeClusters_keepsHindiMatrasAndEmojiTogether() {
        val clusters = splitIntoUnicodeClusters("कि🚀नमस्ते")
        assertTrue(clusters.contains("कि"))
        assertTrue(clusters.contains("🚀"))
        assertEquals("कि🚀नमस्ते", clusters.joinToString(""))
    }

    @Test
    fun wrapTextToLines_preservesExplicitNewlinesAndHandlesTinyWidth() {
        val lines = wrapTextToLines("Line 1\n\nLine 3", maxWidthPt = 300f, style = PdfTextStyle.BODY, measurer = measurer)
        assertEquals(listOf("Line 1", "", "Line 3"), lines)

        val tiny = wrapTextToLines("abcdef", maxWidthPt = 1f, style = PdfTextStyle.BODY, measurer = measurer)
        assertEquals(6, tiny.size)
        assertEquals("abcdef", tiny.joinToString(""))
    }

    @Test
    fun paginateBlocks_singlePageAndHeaderOnlyOnPageOne() {
        val header = PdfDocHeader("Short Chat", "15 Dec 2026, 16:30", "Fast")
        val blocks = listOf(
            PdfBlock.Heading(1, "Summary"),
            PdfBlock.Paragraph("Everything fits on one page."),
        )
        val pages = paginateBlocks(blocks, header, config, measurer)
        assertEquals(1, pages.size)
        assertEquals(1, pages[0].pageNumber)
        assertEquals(1, pages[0].totalPages)
        assertTrue(pages[0].showDocumentHeader)
        assertTrue(pages[0].headerHeightPt > 0f)
    }

    @Test
    fun paginateBlocks_splitsLongParagraphAndCodeAndTableAcrossPages() {
        val header = PdfDocHeader("Long Export", "15 Dec 2026, 16:30", "Dolphin 3B")
        val longPara = PdfBlock.Paragraph((1..140).joinToString(" ") { "word$it" })
        val longCode = PdfBlock.CodeBlock("kotlin", (1..90).joinToString("\n") { "val item$it = $it" })
        val longTable = PdfBlock.TableBlock(
            headers = listOf("ID", "Description"),
            rows = (1..40).map { listOf("#$it", "Row description $it with नमस्ते") },
        )

        val pages = paginateBlocks(listOf(longPara, longCode, longTable), header, config, measurer)
        assertTrue("Expected multi-page output, got ${pages.size}", pages.size >= 3)
        pages.forEachIndexed { idx, page ->
            assertEquals(idx + 1, page.pageNumber)
            assertEquals(pages.size, page.totalPages)
            assertEquals(idx == 0, page.showDocumentHeader)
        }

        // Verify continuation header repeats for split tables
        val tableBlocks = pages.flatMap { p -> p.items.map { it.block } }.filterIsInstance<PdfBlock.TableBlock>()
        assertTrue("Expected table to split across pages", tableBlocks.size >= 2)
        assertEquals(listOf("ID", "Description"), tableBlocks.last().headers)
        assertEquals(40, tableBlocks.sumOf { it.rows.size })
    }

    @Test
    fun paginateBlocks_emptyInputStillProducesOnePage() {
        val header = PdfDocHeader("Empty", "15 Dec 2026, 16:30", "Fast")
        val pages = paginateBlocks(emptyList(), header, config, measurer)
        assertEquals(1, pages.size)
        assertEquals(1, pages[0].pageNumber)
        assertEquals(1, pages[0].totalPages)
    }

    @Test
    fun measureBlockHeight_scalesWithRowsAndLines() {
        val shortParaH = measureBlockHeightPt(PdfBlock.Paragraph("Hi"), config, measurer)
        val longParaH = measureBlockHeightPt(
            PdfBlock.Paragraph("This is a much longer paragraph ".repeat(12)),
            config,
            measurer,
        )
        assertTrue(longParaH > shortParaH * 2f)

        val table1 = measureBlockHeightPt(
            PdfBlock.TableBlock(listOf("A", "B"), listOf(listOf("1", "2"))),
            config,
            measurer,
        )
        val table5 = measureBlockHeightPt(
            PdfBlock.TableBlock(listOf("A", "B"), (1..5).map { listOf("$it", "val $it") }),
            config,
            measurer,
        )
        assertTrue(table5 > table1 * 2f)
    }

    @Test
    fun documentBuilders_includeTitleDateModelAndRoleHeaders() {
        val fixedTs = 1765796400000L // deterministic epoch ms
        val assistantMsg = MessageEntity(
            id = "m2",
            conversationId = "c1",
            role = "ASSISTANT",
            content = "# Answer\n\nनमस्ते 🚀",
            modelName = "Fast 1.5B",
            backendName = "llama.cpp",
            tokensPerSec = 14.2f,
            ttftMs = 120,
            tokenCount = 42,
            createdAt = fixedTs,
            sourceNote = "Local reply",
        )
        val userMsg = MessageEntity(
            id = "m1",
            conversationId = "c1",
            role = "USER",
            content = "Say hi in Hindi",
            modelName = "",
            backendName = "",
            tokensPerSec = 0f,
            ttftMs = 0,
            tokenCount = 4,
            createdAt = fixedTs - 5000L,
        )

        val singleDoc = PdfMarkdownParser.buildSingleReplyDocument(
            message = assistantMsg,
            conversationTitle = "Hindi ../ Test",
            exportedAtMs = fixedTs,
            locale = Locale.US,
            timeZone = TimeZone.getTimeZone("UTC"),
        )
        assertEquals("Hindi ../ Test", singleDoc.header.title)
        assertEquals("Fast 1.5B", singleDoc.header.modelName)
        assertTrue(singleDoc.header.dateLabel.contains("2025") || singleDoc.header.dateLabel.contains("2026"))
        assertFalse(singleDoc.suggestedFilename.contains(".."))
        assertTrue(singleDoc.suggestedFilename.endsWith(".pdf"))

        val convoDoc = PdfMarkdownParser.buildConversationDocument(
            title = "Full Thread",
            messages = listOf(userMsg, assistantMsg),
            exportedAtMs = fixedTs,
            locale = Locale.US,
            timeZone = TimeZone.getTimeZone("UTC"),
        )
        assertEquals("Full Thread", convoDoc.header.title)
        assertEquals("Fast 1.5B", convoDoc.header.modelName)
        assertTrue(convoDoc.header.subtitle.contains("2 messages"))
        val roleHeaders = convoDoc.blocks.filterIsInstance<PdfBlock.MessageSectionHeader>()
        assertEquals(2, roleHeaders.size)
        assertEquals("You", roleHeaders[0].roleLabel)
        assertEquals("Fast 1.5B", roleHeaders[1].roleLabel)
        assertTrue(roleHeaders[1].metaLabel.contains("14.2 tok/s"))
    }
}
