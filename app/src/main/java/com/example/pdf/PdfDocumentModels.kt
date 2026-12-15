package com.example.pdf

/**
 * Header metadata printed at the top of page 1 of an exported PALM PDF.
 */
data class PdfDocHeader(
    val title: String,
    val dateLabel: String,
    val modelName: String,
    val subtitle: String = "",
)

/**
 * Complete parsed PDF document ready for pagination and rendering.
 */
data class PdfExportDocument(
    val header: PdfDocHeader,
    val blocks: List<PdfBlock>,
    val suggestedFilename: String,
)

/**
 * Structured block elements parsed from chat Markdown content.
 */
sealed interface PdfBlock {
    data class Heading(val level: Int, val text: String) : PdfBlock
    data class Paragraph(val text: String) : PdfBlock
    data class BulletItem(val text: String) : PdfBlock
    data class NumberedItem(val number: Int, val text: String) : PdfBlock
    data class CodeBlock(val language: String, val code: String) : PdfBlock
    data class TableBlock(
        val headers: List<String>,
        val rows: List<List<String>>,
    ) : PdfBlock
    data class MessageSectionHeader(
        val roleLabel: String,
        val metaLabel: String,
    ) : PdfBlock
    data class Spacer(val heightPt: Float) : PdfBlock
}

/**
 * Inline styling spans extracted from prose text.
 */
enum class InlineSpanKind {
    NORMAL,
    BOLD,
    ITALIC,
    CODE,
}

data class InlineTextRun(
    val text: String,
    val kind: InlineSpanKind,
)

/**
 * Logical text roles used by both the pure-JVM text measurer and Android renderer.
 */
enum class PdfTextStyle {
    TITLE,
    META,
    HEADING_1,
    HEADING_2,
    HEADING_3,
    BODY,
    CODE,
    TABLE_HEADER,
    TABLE_CELL,
    ROLE_HEADER,
    FOOTER,
}

/**
 * Abstraction for measuring text width in PDF points (1/72 inch).
 * Pure-JVM tests use [ApproximateTextWidthMeasurer]; Android rendering uses [TextPaint].
 */
fun interface TextWidthMeasurer {
    fun measureWidth(text: String, style: PdfTextStyle): Float
}

/**
 * Page geometry and typography metrics in PDF points. Defaults to A4 (595 x 842 pt).
 */
data class PdfLayoutConfig(
    val pageWidthPt: Float = 595f,
    val pageHeightPt: Float = 842f,
    val marginLeftPt: Float = 44f,
    val marginRightPt: Float = 44f,
    val marginTopPt: Float = 46f,
    val marginBottomPt: Float = 50f,
    val footerHeightPt: Float = 26f,
    val listIndentPt: Float = 18f,
    val codePaddingPt: Float = 10f,
    val tableCellPaddingXPt: Float = 7f,
    val tableCellPaddingYPt: Float = 5f,
    val blockSpacingPt: Float = 8f,
    val titleSizePt: Float = 17f,
    val metaSizePt: Float = 9f,
    val h1SizePt: Float = 14.5f,
    val h2SizePt: Float = 12.5f,
    val h3SizePt: Float = 11f,
    val bodySizePt: Float = 10.5f,
    val codeSizePt: Float = 9f,
    val tableSizePt: Float = 9f,
    val roleHeaderSizePt: Float = 9.5f,
    val footerSizePt: Float = 8.5f,
    val lineHeightMultiplier: Float = 1.38f,
    val codeLineHeightMultiplier: Float = 1.34f,
) {
    val contentWidthPt: Float
        get() = (pageWidthPt - marginLeftPt - marginRightPt).coerceAtLeast(100f)

    val contentBottomYPt: Float
        get() = (pageHeightPt - marginBottomPt - footerHeightPt).coerceAtLeast(marginTopPt + 100f)

    val usableBodyHeightPt: Float
        get() = (contentBottomYPt - marginTopPt).coerceAtLeast(80f)

    fun fontSizeFor(style: PdfTextStyle): Float = when (style) {
        PdfTextStyle.TITLE -> titleSizePt
        PdfTextStyle.META -> metaSizePt
        PdfTextStyle.HEADING_1 -> h1SizePt
        PdfTextStyle.HEADING_2 -> h2SizePt
        PdfTextStyle.HEADING_3 -> h3SizePt
        PdfTextStyle.BODY -> bodySizePt
        PdfTextStyle.CODE -> codeSizePt
        PdfTextStyle.TABLE_HEADER -> tableSizePt
        PdfTextStyle.TABLE_CELL -> tableSizePt
        PdfTextStyle.ROLE_HEADER -> roleHeaderSizePt
        PdfTextStyle.FOOTER -> footerSizePt
    }

    fun lineHeightFor(style: PdfTextStyle): Float {
        val multiplier = if (style == PdfTextStyle.CODE) codeLineHeightMultiplier else lineHeightMultiplier
        return fontSizeFor(style) * multiplier
    }
}

data class PdfPlacedBlock(
    val block: PdfBlock,
    val topYPt: Float,
    val heightPt: Float,
)

data class PdfPageLayout(
    val pageNumber: Int,
    val totalPages: Int,
    val showDocumentHeader: Boolean,
    val headerHeightPt: Float,
    val items: List<PdfPlacedBlock>,
)
