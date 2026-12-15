package com.example.attachments

enum class AttachmentKind(val storageValue: String, val displayLabel: String) {
    TEXT("TEXT", "Text"),
    PDF("PDF", "PDF"),
    DOCX("DOCX", "DOCX"),
    IMAGE_OCR("IMAGE_OCR", "Reads text in images"),
    IMAGE_VISION("IMAGE_VISION", "Sees images"),
    GENERATED_IMAGE("GENERATED_IMAGE", "Generated image");

    companion object {
        fun fromStorage(value: String): AttachmentKind =
            entries.firstOrNull { it.storageValue == value } ?: TEXT
    }
}

object AttachmentLimits {
    const val MAX_TEXT_FILE_BYTES: Long = 10L * 1024L * 1024L // 10 MB
    const val MAX_DOCX_FILE_BYTES: Long = 10L * 1024L * 1024L // 10 MB
    const val MAX_DOCX_UNCOMPRESSED_XML_BYTES: Long = 5L * 1024L * 1024L // 5 MB zip-bomb cap
    const val MAX_IMAGE_FILE_BYTES: Long = 12L * 1024L * 1024L // 12 MB
    const val MAX_PDF_FILE_BYTES: Long = 20L * 1024L * 1024L // 20 MB

    const val MAX_PDF_PAGES_READ: Int = 100
    const val MAX_EXTRACTED_CHARS: Int = 200_000
    const val MAX_CHUNKS_PER_ATTACHMENT: Int = 240

    const val CHUNK_TARGET_CHARS: Int = 900
    const val CHUNK_OVERLAP_CHARS: Int = 120

    const val PROMPT_CONTEXT_MAX_CHARS: Int = 1_400
    const val PROMPT_MAX_CHUNKS: Int = 3
    const val SUMMARY_MAX_BATCHES: Int = 6
    const val SUMMARY_CHARS_PER_BATCH: Int = 1_300
    const val MAX_OCR_IMAGE_DIMENSION_PX: Int = 2_048
    const val MAX_VISION_IMAGE_DIMENSION_PX: Int = 768

    val SUPPORTED_DOCUMENT_MIME_TYPES: Array<String> = arrayOf(
        "text/*",
        "application/pdf",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/json",
        "application/xml",
        "application/javascript",
        "application/csv",
        "text/csv",
        "text/markdown",
    )

    val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml",
        "toml", "ini", "cfg", "conf", "log",
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "c", "h", "cpp",
        "hpp", "cs", "go", "rs", "rb", "php", "sh", "bash", "sql", "html",
        "htm", "css", "scss", "gradle", "properties", "swift", "dart", "r",
    )
}

data class ExtractedSection(
    val label: String,
    val text: String,
)

data class ExtractionResult(
    val kind: AttachmentKind,
    val sections: List<ExtractedSection>,
    val totalCharsRead: Int,
    val totalSectionsInDocument: Int,
    val isPartiallyRead: Boolean,
    val statusNote: String,
)

data class DocumentChunkDraft(
    val chunkIndex: Int,
    val sectionLabel: String,
    val content: String,
)

data class AttachmentPromptChunk(
    val attachmentId: String,
    val displayName: String,
    val kind: AttachmentKind,
    val sectionLabel: String,
    val content: String,
    val isPartiallyRead: Boolean,
)

data class AttachmentPromptContext(
    val chunks: List<AttachmentPromptChunk>,
    val sourcesSummary: String,
    val hasPartiallyReadFile: Boolean,
)
