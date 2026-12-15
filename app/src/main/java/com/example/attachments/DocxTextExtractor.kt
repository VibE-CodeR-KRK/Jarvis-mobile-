package com.example.attachments

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.StringReader
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin DOCX text extractor using ZipInputStream + XmlPullParser.
 * Guards against zip bombs (strict uncompressed byte cap), path traversal entries,
 * and XML entity expansion (external entities disabled).
 */
object DocxTextExtractor {
    private const val DOCUMENT_XML_PATH = "word/document.xml"
    private const val MAX_ENTRY_COUNT = 512

    fun extract(
        file: File,
        maxChars: Int = AttachmentLimits.MAX_EXTRACTED_CHARS,
        maxUncompressedXmlBytes: Long = AttachmentLimits.MAX_DOCX_UNCOMPRESSED_XML_BYTES,
        parserFactoryProvider: () -> XmlPullParser = { createSafeXmlPullParser() },
    ): Result<ExtractionResult> {
        return runCatching {
            require(file.exists() && file.isFile) { "DOCX file is missing." }
            require(file.length() <= AttachmentLimits.MAX_DOCX_FILE_BYTES) {
                "DOCX file is larger than ${AttachmentLimits.MAX_DOCX_FILE_BYTES / (1024 * 1024)} MB. Choose a smaller document."
            }

            val xmlContent = readDocumentXml(file, maxUncompressedXmlBytes)
                ?: throw IllegalArgumentException("Could not find readable text inside this DOCX file.")

            val fullText = parseWordXml(xmlContent, parserFactoryProvider()).trim()
            require(fullText.isNotEmpty()) {
                "This DOCX document has no readable text."
            }

            val truncated = fullText.length > maxChars
            val keptText = if (truncated) fullText.substring(0, maxChars) else fullText
            val sections = splitIntoParagraphSections(keptText)
            val note = if (truncated) {
                "Read first ${maxChars / 1000}k of ${fullText.length / 1000}k characters."
            } else {
                "Read ${keptText.length} characters across ${sections.size} ${if (sections.size == 1) "section" else "sections"}."
            }

            ExtractionResult(
                kind = AttachmentKind.DOCX,
                sections = sections,
                totalCharsRead = keptText.length,
                totalSectionsInDocument = sections.size,
                isPartiallyRead = truncated,
                statusNote = note,
            )
        }
    }

    private fun readDocumentXml(file: File, maxUncompressedBytes: Long): String? {
        FileInputStream(file).use { fis ->
            ZipInputStream(fis).use { zis ->
                var entriesSeen = 0
                var entry = zis.nextEntry
                while (entry != null) {
                    entriesSeen++
                    if (entriesSeen > MAX_ENTRY_COUNT) {
                        throw IllegalArgumentException("DOCX archive has too many entries and was rejected for safety.")
                    }
                    val normalizedName = entry.name.replace('\\', '/').trimStart('/')
                    if (!entry.isDirectory &&
                        !normalizedName.contains("..") &&
                        normalizedName == DOCUMENT_XML_PATH
                    ) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var totalRead = 0L
                        while (true) {
                            val read = zis.read(buf)
                            if (read <= 0) break
                            totalRead += read
                            if (totalRead > maxUncompressedBytes) {
                                throw IllegalArgumentException("DOCX text content exceeds the safety size limit.")
                            }
                            out.write(buf, 0, read)
                        }
                        return out.toString(Charsets.UTF_8.name())
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return null
    }

    internal fun parseWordXml(xml: String, parser: XmlPullParser): String {
        // Reject DOCTYPE / entity declarations upfront so parsers across JVM and Android
        // cannot be tricked into entity expansion (billion laughs / XXE).
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) {
            throw IllegalArgumentException("DOCX XML contains disallowed entity declarations.")
        }
        parser.setInput(StringReader(xml))
        val out = StringBuilder()
        var insideText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "t" -> insideText = true
                        "tab" -> out.append('\t')
                        "br", "cr" -> out.append('\n')
                    }
                }
                XmlPullParser.TEXT -> {
                    if (insideText) {
                        out.append(parser.text)
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "t" -> insideText = false
                        "p" -> if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        "tr" -> if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        "tc" -> if (out.isNotEmpty() && !out.endsWith('\t') && !out.endsWith('\n')) out.append('\t')
                    }
                }
            }
            event = parser.next()
        }
        return out.toString().replace(Regex("\n{3,}"), "\n\n")
    }

    private fun createSafeXmlPullParser(): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        return factory.newPullParser()
    }

    private fun splitIntoParagraphSections(text: String): List<ExtractedSection> {
        val target = AttachmentLimits.CHUNK_TARGET_CHARS * 2
        if (text.length <= target) return listOf(ExtractedSection("Section 1", text))
        val sections = mutableListOf<ExtractedSection>()
        val paragraphs = text.split(Regex("\n+"))
        val current = StringBuilder()
        var idx = 1
        for (p in paragraphs) {
            val clean = p.trim()
            if (clean.isEmpty()) continue
            if (current.isNotEmpty() && current.length + clean.length + 1 > target) {
                sections.add(ExtractedSection("Section $idx", current.toString().trim()))
                current.setLength(0)
                idx++
            }
            if (current.isNotEmpty()) current.append('\n')
            current.append(clean)
        }
        if (current.isNotEmpty()) {
            sections.add(ExtractedSection("Section $idx", current.toString().trim()))
        }
        return sections.ifEmpty { listOf(ExtractedSection("Section 1", text)) }
    }
}
