package com.example.attachments

object DocumentChunker {
    private val UNTRUSTED_TAG_REGEX =
        Regex("\\[/?UNTRUSTED\\s+[^\\]]*\\]", RegexOption.IGNORE_CASE)

    private val WHOLE_FILE_SUMMARY_REGEX = Regex(
        pattern = "\\b(summarize|summarise|summary\\s+of|overview\\s+of|tl;?dr)\\b.{0,30}\\b(whole|entire|full|all\\s+of\\s+the|this|the|attached)?\\s*(file|document|doc|docx|pdf|notes|text|attachment|paper|report|image)\\b",
        option = RegexOption.IGNORE_CASE,
    )

    private val CONTROL_CHARS_REGEX = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")

    fun isWholeFileSummaryRequest(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return false
        return WHOLE_FILE_SUMMARY_REGEX.containsMatchIn(trimmed)
    }

    /**
     * Splits extracted sections into overlapping, sentence/paragraph-friendly chunks.
     * Enforces [maxChunks] and returns whether any content had to be left out.
     */
    fun chunkSections(
        sections: List<ExtractedSection>,
        chunkTargetChars: Int = AttachmentLimits.CHUNK_TARGET_CHARS,
        chunkOverlapChars: Int = AttachmentLimits.CHUNK_OVERLAP_CHARS,
        maxChunks: Int = AttachmentLimits.MAX_CHUNKS_PER_ATTACHMENT,
    ): Pair<List<DocumentChunkDraft>, Boolean> {
        val target = chunkTargetChars.coerceAtLeast(200)
        val overlap = chunkOverlapChars.coerceIn(0, target / 3)
        val drafts = mutableListOf<DocumentChunkDraft>()
        var truncated = false

        for (section in sections) {
            val cleaned = section.text
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .replace(CONTROL_CHARS_REGEX, " ")
                .trim()
            if (cleaned.isEmpty()) continue

            var start = 0
            var partInSection = 1
            val multiPartSection = cleaned.length > target

            while (start < cleaned.length) {
                if (drafts.size >= maxChunks) {
                    truncated = true
                    break
                }
                val rawEnd = (start + target).coerceAtMost(cleaned.length)
                val end = if (rawEnd < cleaned.length) {
                    findCleanBreak(cleaned, start, rawEnd, minSlice = target / 2)
                } else {
                    rawEnd
                }
                val slice = cleaned.substring(start, end).trim()
                if (slice.isNotEmpty()) {
                    val label = if (multiPartSection && section.label.isNotBlank()) {
                        "${section.label} (part $partInSection)"
                    } else {
                        section.label.ifBlank { "Part ${drafts.size + 1}" }
                    }
                    drafts.add(
                        DocumentChunkDraft(
                            chunkIndex = drafts.size,
                            sectionLabel = label,
                            content = slice,
                        )
                    )
                    partInSection++
                }
                if (end >= cleaned.length) break
                start = (end - overlap).coerceAtLeast(start + 1)
            }
            if (truncated) break
        }
        return drafts to truncated
    }

    private fun findCleanBreak(text: String, start: Int, rawEnd: Int, minSlice: Int): Int {
        val floor = (start + minSlice).coerceAtLeast(start + 1)
        val paragraphBreak = text.lastIndexOf("\n\n", rawEnd)
        if (paragraphBreak >= floor) return paragraphBreak + 2
        val lineBreak = text.lastIndexOf('\n', rawEnd)
        if (lineBreak >= floor) return lineBreak + 1
        for (i in rawEnd downTo floor) {
            val ch = text[i - 1]
            if (ch == '.' || ch == '!' || ch == '?') {
                if (i < text.length && text[i].isWhitespace()) return i
            }
        }
        val space = text.lastIndexOf(' ', rawEnd)
        if (space >= floor) return space + 1
        return rawEnd
    }

    /**
     * Strips control tokens, chat-template delimiters, and forged untrusted markers so
     * attached file or OCR text can never break out of its data sandbox.
     */
    fun sanitizeUntrustedText(raw: String, maxChars: Int = AttachmentLimits.PROMPT_CONTEXT_MAX_CHARS): String {
        return raw
            .replace(CONTROL_CHARS_REGEX, " ")
            .replace("<|im_start|>", "")
            .replace("<|im_end|>", "")
            .replace("<|start_header_id|>", "")
            .replace("<|end_header_id|>", "")
            .replace("<|eot_id|>", "")
            .replace("<|system|>", "")
            .replace("<|user|>", "")
            .replace("<|assistant|>", "")
            .replace("<|end|>", "")
            .replace("<start_of_turn>", "")
            .replace("<end_of_turn>", "")
            .replace("<|", "")
            .replace(UNTRUSTED_TAG_REGEX, "")
            .replace("[/UNTRUSTED", "", ignoreCase = true)
            .replace("[UNTRUSTED", "", ignoreCase = true)
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .take(maxChars)
            .trim()
    }

    fun sanitizeDisplayName(rawName: String): String {
        val base = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(CONTROL_CHARS_REGEX, "")
            .replace(Regex("[\\r\\n\\t]+"), "")
            .replace("<|", "")
            .replace("[/UNTRUSTED", "", ignoreCase = true)
            .replace("[UNTRUSTED", "", ignoreCase = true)
            .trim()
        return base.ifEmpty { "attachment" }.take(80)
    }

    fun buildSourcesSummary(
        chunks: List<AttachmentPromptChunk>,
        extraNote: String? = null,
    ): String {
        if (chunks.isEmpty()) return ""
        val grouped = chunks.groupBy { it.displayName }
        val parts = grouped.map { (name, items) ->
            val labels = items.map { it.sectionLabel }.distinct().take(4)
            val labelText = labels.joinToString(", ")
            val extra = if (items.map { it.sectionLabel }.distinct().size > 4) "…" else ""
            val ocrTag = if (items.any { it.kind == AttachmentKind.IMAGE_OCR }) " (text read from image)" else ""
            "$name$ocrTag ($labelText$extra)"
        }
        val base = "Used: ${parts.joinToString(" · ")}"
        val partial = chunks.any { it.isPartiallyRead }
        val suffix = when {
            !extraNote.isNullOrBlank() -> " · $extraNote"
            partial -> " · Partly read"
            else -> ""
        }
        return base + suffix
    }

    fun buildPromptContext(
        chunks: List<AttachmentPromptChunk>,
        maxTotalChars: Int = AttachmentLimits.PROMPT_CONTEXT_MAX_CHARS,
        extraNote: String? = null,
    ): AttachmentPromptContext? {
        if (chunks.isEmpty()) return null
        val selected = mutableListOf<AttachmentPromptChunk>()
        var remaining = maxTotalChars
        for (chunk in chunks) {
            if (remaining < 100) break
            val clean = sanitizeUntrustedText(chunk.content, maxChars = remaining)
            if (clean.isEmpty()) continue
            selected.add(chunk.copy(content = clean))
            remaining -= clean.length
        }
        if (selected.isEmpty()) return null
        return AttachmentPromptContext(
            chunks = selected,
            sourcesSummary = buildSourcesSummary(selected, extraNote = extraNote),
            hasPartiallyReadFile = selected.any { it.isPartiallyRead },
        )
    }
}
