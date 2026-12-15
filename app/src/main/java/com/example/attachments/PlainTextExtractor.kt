package com.example.attachments

import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets

object PlainTextExtractor {
    fun extract(file: File, displayName: String, maxChars: Int = AttachmentLimits.MAX_EXTRACTED_CHARS): Result<ExtractionResult> {
        return runCatching {
            require(file.exists() && file.isFile) { "Attached file is missing." }
            require(file.length() <= AttachmentLimits.MAX_TEXT_FILE_BYTES) {
                "File is larger than ${AttachmentLimits.MAX_TEXT_FILE_BYTES / (1024 * 1024)} MB. Choose a smaller text file."
            }
            val bytes = readCappedBytes(file, AttachmentLimits.MAX_TEXT_FILE_BYTES.toInt())
            require(!looksBinary(bytes)) {
                "This file looks like binary data, not readable text."
            }
            val fullText = String(bytes, StandardCharsets.UTF_8)
                .removePrefix("\uFEFF")
                .trim()
            require(fullText.isNotEmpty()) {
                "This file has no readable text."
            }
            val truncated = fullText.length > maxChars
            val keptText = if (truncated) fullText.substring(0, maxChars) else fullText
            val isCsv = displayName.substringAfterLast('.', "").lowercase() in setOf("csv", "tsv")
            val sections = splitTextIntoLabeledSections(keptText, isCsv = isCsv)
            val note = if (truncated) {
                "Read first ${maxChars / 1000}k of ${fullText.length / 1000}k characters."
            } else {
                "Read ${keptText.length} characters across ${sections.size} ${if (sections.size == 1) "section" else "sections"}."
            }
            ExtractionResult(
                kind = AttachmentKind.TEXT,
                sections = sections,
                totalCharsRead = keptText.length,
                totalSectionsInDocument = sections.size,
                isPartiallyRead = truncated,
                statusNote = note,
            )
        }
    }

    private fun readCappedBytes(file: File, capBytes: Int): ByteArray {
        FileInputStream(file).use { input ->
            val targetSize = file.length().coerceAtMost(capBytes.toLong()).toInt()
            val buffer = ByteArray(targetSize)
            var offset = 0
            while (offset < targetSize) {
                val read = input.read(buffer, offset, targetSize - offset)
                if (read <= 0) break
                offset += read
            }
            return if (offset == buffer.size) buffer else buffer.copyOf(offset)
        }
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        val sampleLen = bytes.size.coerceAtMost(4096)
        if (sampleLen == 0) return false
        var suspicious = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x09 || (b in 0x0E..0x1F)) suspicious++
        }
        return suspicious > sampleLen / 10
    }

    private fun splitTextIntoLabeledSections(text: String, isCsv: Boolean): List<ExtractedSection> {
        val lines = text.split('\n')
        if (isCsv && lines.size > 40) {
            val header = lines.firstOrNull()?.trim().orEmpty()
            val sections = mutableListOf<ExtractedSection>()
            var idx = 1
            var batchNum = 1
            while (idx < lines.size) {
                val end = (idx + 35).coerceAtMost(lines.size)
                val body = buildString {
                    if (header.isNotEmpty()) append(header).append('\n')
                    for (r in idx until end) {
                        append(lines[r]).append('\n')
                    }
                }.trim()
                if (body.isNotEmpty()) {
                    sections.add(ExtractedSection(label = "Rows ${idx + 1}-$end", text = body))
                    batchNum++
                }
                idx = end
            }
            return sections.ifEmpty { listOf(ExtractedSection("Table", text)) }
        }

        val chunkSize = AttachmentLimits.CHUNK_TARGET_CHARS
        if (text.length <= chunkSize) {
            return listOf(ExtractedSection("Section 1", text))
        }
        val sections = mutableListOf<ExtractedSection>()
        val paragraphs = text.split(Regex("\n{2,}"))
        val current = StringBuilder()
        var sectionIndex = 1
        for (para in paragraphs) {
            val clean = para.trim()
            if (clean.isEmpty()) continue
            if (current.isNotEmpty() && current.length + clean.length + 2 > chunkSize * 2) {
                sections.add(ExtractedSection("Section $sectionIndex", current.toString().trim()))
                current.setLength(0)
                sectionIndex++
            }
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(clean)
        }
        if (current.isNotEmpty()) {
            sections.add(ExtractedSection("Section $sectionIndex", current.toString().trim()))
        }
        return sections.ifEmpty { listOf(ExtractedSection("Section 1", text)) }
    }
}
