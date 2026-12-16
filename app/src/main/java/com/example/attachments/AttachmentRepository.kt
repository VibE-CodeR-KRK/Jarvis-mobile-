package com.example.attachments

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.AttachmentDao
import com.example.data.local.AttachmentEntity
import com.example.data.local.DocumentChunkEntity
import com.example.data.repository.MemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Manages conversation-scoped file and image attachments inside app-private storage
 * (`filesDir/attachments/`), Room metadata, FTS4 chunk search, and file cleanup.
 */
class AttachmentRepository(
    private val context: Context,
    private val attachmentDao: AttachmentDao,
    private val pdfExtractor: PdfTextExtractor = PdfTextExtractor(context),
    private val ocrExtractor: BundledImageOcrExtractor = BundledImageOcrExtractor(),
) {
    private val attachmentsDir: File
        get() = File(context.filesDir, "attachments").apply { if (!exists()) mkdirs() }

    fun observeAttachments(conversationId: String): Flow<List<AttachmentEntity>> =
        attachmentDao.observeAttachmentsForConversation(conversationId)

    suspend fun getAttachments(conversationId: String): List<AttachmentEntity> =
        attachmentDao.getAttachmentsForConversation(conversationId)

    suspend fun attachDocument(conversationId: String, uri: Uri): Result<AttachmentEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (rawName, mimeType, reportedSize) = queryMetadata(uri)
                val cleanName = DocumentChunker.sanitizeDisplayName(rawName)
                val kind = resolveDocumentKind(cleanName, mimeType)
                val sizeCap = when (kind) {
                    AttachmentKind.PDF -> AttachmentLimits.MAX_PDF_FILE_BYTES
                    AttachmentKind.DOCX -> AttachmentLimits.MAX_DOCX_FILE_BYTES
                    else -> AttachmentLimits.MAX_TEXT_FILE_BYTES
                }
                if (reportedSize > sizeCap) {
                    throw IllegalArgumentException(
                        "$cleanName is too large (${formatBytes(reportedSize)}). Max allowed is ${formatBytes(sizeCap)}."
                    )
                }

                val attachmentId = "att-${UUID.randomUUID().toString().take(8)}"
                val safeExt = cleanName.substringAfterLast('.', "").lowercase()
                    .replace(Regex("[^a-z0-9]"), "")
                    .take(10)
                val targetFile = File(
                    attachmentsDir,
                    if (safeExt.isNotEmpty()) "$attachmentId.$safeExt" else attachmentId,
                )

                try {
                    val copiedBytes = copyUriToPrivateFile(uri, targetFile, sizeCap)
                    val extraction = when (kind) {
                        AttachmentKind.PDF -> pdfExtractor.extract(targetFile)
                        AttachmentKind.DOCX -> DocxTextExtractor.extract(targetFile)
                        AttachmentKind.TEXT -> PlainTextExtractor.extract(targetFile, cleanName)
                        AttachmentKind.IMAGE_OCR,
                        AttachmentKind.IMAGE_VISION -> ocrExtractor.extractText(targetFile)
                        AttachmentKind.GENERATED_IMAGE ->
                            Result.failure(IllegalArgumentException("Generated images cannot be attached as text documents."))
                    }.getOrThrow()

                    persistAttachment(
                        attachmentId = attachmentId,
                        conversationId = conversationId,
                        displayName = cleanName,
                        mimeType = mimeType,
                        targetFile = targetFile,
                        copiedBytes = copiedBytes,
                        extraction = extraction,
                    )
                } catch (t: Throwable) {
                    targetFile.delete()
                    throw t
                }
            }
        }

    suspend fun attachImageForOcr(
        conversationId: String,
        uri: Uri,
        allowVisionWithoutText: Boolean = false,
    ): Result<AttachmentEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (rawName, mimeType, reportedSize) = queryMetadata(uri)
                val cleanName = DocumentChunker.sanitizeDisplayName(rawName.ifBlank { "image.jpg" })
                if (reportedSize > AttachmentLimits.MAX_IMAGE_FILE_BYTES) {
                    throw IllegalArgumentException(
                        "$cleanName is too large (${formatBytes(reportedSize)}). Max allowed is ${formatBytes(AttachmentLimits.MAX_IMAGE_FILE_BYTES)}."
                    )
                }

                val attachmentId = "att-${UUID.randomUUID().toString().take(8)}"
                val safeExt = cleanName.substringAfterLast('.', "jpg").lowercase()
                    .replace(Regex("[^a-z0-9]"), "")
                    .take(10)
                    .ifEmpty { "jpg" }
                val targetFile = File(attachmentsDir, "$attachmentId.$safeExt")

                try {
                    val copiedBytes = copyUriToPrivateFile(uri, targetFile, AttachmentLimits.MAX_IMAGE_FILE_BYTES)
                    val ocrAttempt = ocrExtractor.extractText(targetFile)
                    val extraction = ocrAttempt.getOrElse { err ->
                        if (allowVisionWithoutText) {
                            ExtractionResult(
                                kind = AttachmentKind.IMAGE_VISION,
                                sections = emptyList(),
                                totalCharsRead = 0,
                                totalSectionsInDocument = 1,
                                isPartiallyRead = false,
                                statusNote = "Attached for visual analysis.",
                            )
                        } else {
                            throw IllegalArgumentException(
                                err.message?.let { "$it To describe photos without text, add a matching vision add-on (mmproj) in Models." }
                                    ?: "No readable text found. Add a matching vision add-on (mmproj) in Models to describe photos without text."
                            )
                        }
                    }

                    persistAttachment(
                        attachmentId = attachmentId,
                        conversationId = conversationId,
                        displayName = cleanName,
                        mimeType = mimeType.ifBlank { "image/*" },
                        targetFile = targetFile,
                        copiedBytes = copiedBytes,
                        extraction = extraction,
                        allowEmptyChunks = allowVisionWithoutText && extraction.kind == AttachmentKind.IMAGE_VISION,
                    )
                } catch (t: Throwable) {
                    targetFile.delete()
                    throw t
                }
            }
        }

    private suspend fun persistAttachment(
        attachmentId: String,
        conversationId: String,
        displayName: String,
        mimeType: String,
        targetFile: File,
        copiedBytes: Long,
        extraction: ExtractionResult,
        allowEmptyChunks: Boolean = false,
    ): AttachmentEntity {
        val (drafts, chunksTruncated) = if (extraction.sections.isEmpty() && allowEmptyChunks) {
            emptyList<DocumentChunkDraft>() to false
        } else {
            DocumentChunker.chunkSections(extraction.sections)
        }
        require(drafts.isNotEmpty() || allowEmptyChunks) {
            "No readable text could be extracted from $displayName."
        }

        val isPartial = extraction.isPartiallyRead || chunksTruncated
        val note = if (chunksTruncated && !extraction.isPartiallyRead) {
            "${extraction.statusNote} Kept first ${drafts.size} searchable parts."
        } else {
            extraction.statusNote
        }

        val entity = AttachmentEntity(
            id = attachmentId,
            conversationId = conversationId,
            displayName = displayName,
            mimeType = mimeType,
            kind = extraction.kind.storageValue,
            localFilePath = targetFile.absolutePath,
            fileSizeBytes = copiedBytes,
            extractedCharCount = extraction.totalCharsRead,
            totalSections = extraction.totalSectionsInDocument,
            isPartiallyRead = isPartial,
            statusNote = note,
            createdAt = System.currentTimeMillis(),
        )
        val chunkEntities = drafts.map { draft ->
            DocumentChunkEntity(
                id = "${attachmentId}-c${draft.chunkIndex}",
                attachmentId = attachmentId,
                conversationId = conversationId,
                chunkIndex = draft.chunkIndex,
                sectionLabel = draft.sectionLabel,
                content = draft.content,
            )
        }
        attachmentDao.insertAttachment(entity)
        if (chunkEntities.isNotEmpty()) {
            attachmentDao.insertChunks(chunkEntities)
        }
        return entity
    }

    /**
     * Retrieves the top relevant chunks for [prompt] inside [conversationId] using Room FTS4,
     * falling back to the leading chunks when no keyword matches directly.
     */
    suspend fun buildPromptContext(
        conversationId: String,
        prompt: String,
    ): AttachmentPromptContext? = buildPromptContextForAttachments(
        conversationId = conversationId,
        prompt = prompt,
        allowedAttachmentIds = emptySet(),
    )

    suspend fun buildPromptContextForAttachments(
        conversationId: String,
        prompt: String,
        allowedAttachmentIds: Set<String>,
    ): AttachmentPromptContext? = withContext(Dispatchers.IO) {
        val attachments = attachmentDao.getAttachmentsForConversation(conversationId)
            .filterNot { AttachmentKind.fromStorage(it.kind) == AttachmentKind.GENERATED_IMAGE }
            .let { list ->
                if (allowedAttachmentIds.isNotEmpty()) list.filter { it.id in allowedAttachmentIds } else list
            }
        if (attachments.isEmpty()) return@withContext null
        val byId = attachments.associateBy { it.id }
        val latest = attachments.last()

        val ftsQuery = sanitizeAttachmentSearchQuery(prompt)
        val matched = if (ftsQuery.isNotBlank()) {
            runCatching {
                attachmentDao.searchChunksFts(
                    conversationId = conversationId,
                    ftsQuery = ftsQuery,
                    limit = AttachmentLimits.PROMPT_MAX_CHUNKS * 2,
                )
            }.getOrDefault(emptyList())
                .filter { allowedAttachmentIds.isEmpty() || it.attachmentId in allowedAttachmentIds }
                .sortedWith(
                    compareByDescending<DocumentChunkEntity> { it.attachmentId == latest.id }
                        .thenBy { it.chunkIndex }
                )
        } else {
            emptyList()
        }

        val fallback = if (matched.isEmpty()) {
            val latestChunks = attachmentDao.getChunksForAttachment(
                attachmentId = latest.id,
                limit = AttachmentLimits.PROMPT_MAX_CHUNKS,
            )
            if (latestChunks.isNotEmpty()) {
                latestChunks
            } else {
                attachmentDao.getChunksForConversation(
                    conversationId = conversationId,
                    limit = AttachmentLimits.PROMPT_MAX_CHUNKS,
                ).filter { allowedAttachmentIds.isEmpty() || it.attachmentId in allowedAttachmentIds }
            }
        } else {
            emptyList()
        }

        val picked = (matched + fallback)
            .distinctBy { it.id }
            .take(AttachmentLimits.PROMPT_MAX_CHUNKS)
        if (picked.isEmpty()) return@withContext null

        val promptChunks = picked.mapNotNull { chunk ->
            val parent = byId[chunk.attachmentId] ?: return@mapNotNull null
            AttachmentPromptChunk(
                attachmentId = parent.id,
                displayName = parent.displayName,
                kind = AttachmentKind.fromStorage(parent.kind),
                sectionLabel = chunk.sectionLabel,
                content = chunk.content,
                isPartiallyRead = parent.isPartiallyRead,
            )
        }
        DocumentChunker.buildPromptContext(promptChunks)
    }

    companion object {
        private val GENERIC_ATTACHMENT_WORDS = setOf(
            "see", "look", "read", "check", "open", "show", "view", "find",
            "file", "files", "attached", "attachment", "attachments",
            "document", "documents", "doc", "docx", "pdf", "text",
            "image", "images", "photo", "photos", "picture", "pictures", "pic", "pics", "screenshot",
            "inside", "content", "contents", "whats", "explain", "describe",
            "analyze", "analyse", "review", "summary", "summarize", "summarise",
            "overview", "mean", "means", "mate", "bro", "pls", "plz", "help", "here", "this", "that",
        )

        /**
         * Strips generic file-reference words ("see this file", "what's in this image")
         * so FTS4 only runs for specific topic keywords and generic prompts cleanly fall
         * back to the start of the most recently attached file.
         */
        fun sanitizeAttachmentSearchQuery(raw: String): String {
            val base = MemoryRepository.sanitizeFtsQueryForRetrieval(raw)
            if (base.isBlank()) return ""
            val kept = base
                .split(" OR ")
                .map { it.trim() }
                .filter { token ->
                    val plain = token.removeSuffix("*").lowercase()
                    plain.length >= 3 && plain !in GENERIC_ATTACHMENT_WORDS
                }
            return kept.joinToString(" OR ")
        }
    }

    /**
     * Groups chunks into section batches for whole-file summarization.
     * Reports whether any batches had to be skipped beyond [maxBatches].
     */
    suspend fun buildWholeFileSummaryBatches(
        conversationId: String,
        maxBatches: Int = AttachmentLimits.SUMMARY_MAX_BATCHES,
        charsPerBatch: Int = AttachmentLimits.SUMMARY_CHARS_PER_BATCH,
    ): SummaryBatchPlan? = withContext(Dispatchers.IO) {
        val attachments = attachmentDao.getAttachmentsForConversation(conversationId)
            .filterNot { AttachmentKind.fromStorage(it.kind) == AttachmentKind.GENERATED_IMAGE }
        if (attachments.isEmpty()) return@withContext null
        val target = attachments.last()
        val allChunks = attachmentDao.getChunksForAttachment(target.id, limit = AttachmentLimits.MAX_CHUNKS_PER_ATTACHMENT)
        if (allChunks.isEmpty()) return@withContext null

        val batches = mutableListOf<AttachmentPromptContext>()
        val current = mutableListOf<AttachmentPromptChunk>()
        var currentChars = 0
        var truncated = target.isPartiallyRead

        for (chunk in allChunks) {
            val cleanContent = DocumentChunker.sanitizeUntrustedText(chunk.content, maxChars = charsPerBatch)
            if (cleanContent.isEmpty()) continue
            val item = AttachmentPromptChunk(
                attachmentId = target.id,
                displayName = target.displayName,
                kind = AttachmentKind.fromStorage(target.kind),
                sectionLabel = chunk.sectionLabel,
                content = cleanContent,
                isPartiallyRead = target.isPartiallyRead,
            )
            if (current.isNotEmpty() && currentChars + cleanContent.length > charsPerBatch) {
                val ctx = DocumentChunker.buildPromptContext(current, maxTotalChars = charsPerBatch)
                if (ctx != null) batches.add(ctx)
                current.clear()
                currentChars = 0
                if (batches.size >= maxBatches) {
                    truncated = true
                    break
                }
            }
            current.add(item)
            currentChars += cleanContent.length
        }
        if (current.isNotEmpty() && batches.size < maxBatches) {
            val ctx = DocumentChunker.buildPromptContext(current, maxTotalChars = charsPerBatch)
            if (ctx != null) batches.add(ctx)
        } else if (current.isNotEmpty()) {
            truncated = true
        }

        if (batches.isEmpty()) return@withContext null
        SummaryBatchPlan(
            attachment = target,
            batches = batches,
            totalChunks = allChunks.size,
            isPartiallyRead = truncated,
        )
    }

    suspend fun saveGeneratedImage(
        conversationId: String,
        imageBytes: ByteArray,
        mimeType: String,
        fileExtension: String,
        modelName: String,
    ): Result<AttachmentEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val shortId = UUID.randomUUID().toString().take(8)
            val (savedFile, displayName) = com.example.online.OnlineImageStorage.saveImageBytesToDir(
                attachmentsDir = attachmentsDir,
                imageBytes = imageBytes,
                preferredExtension = fileExtension,
                shortId = shortId,
            )
            try {
                val entity = AttachmentEntity(
                    id = "gen-$shortId",
                    conversationId = conversationId,
                    displayName = displayName,
                    mimeType = mimeType.ifBlank { "image/png" },
                    kind = AttachmentKind.GENERATED_IMAGE.storageValue,
                    localFilePath = savedFile.absolutePath,
                    fileSizeBytes = imageBytes.size.toLong(),
                    extractedCharCount = 0,
                    totalSections = 1,
                    isPartiallyRead = false,
                    statusNote = "Generated online · $modelName",
                    createdAt = System.currentTimeMillis(),
                )
                attachmentDao.insertAttachment(entity)
                entity
            } catch (t: Throwable) {
                savedFile.delete()
                throw t
            }
        }
    }

    suspend fun removeAttachment(attachmentId: String): Boolean = withContext(Dispatchers.IO) {
        val existing = attachmentDao.getAttachmentById(attachmentId) ?: return@withContext false
        deletePrivateFileSafely(existing.localFilePath)
        attachmentDao.deleteAttachmentById(attachmentId)
        true
    }

    suspend fun deleteFilesForConversation(conversationId: String) = withContext(Dispatchers.IO) {
        val paths = attachmentDao.getAttachmentFilePathsForConversation(conversationId)
        paths.forEach { deletePrivateFileSafely(it) }
    }

    suspend fun deleteAllAttachmentFiles() = withContext(Dispatchers.IO) {
        attachmentsDir.listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
    }

    suspend fun reconcileOrphanedFiles() = withContext(Dispatchers.IO) {
        val knownPaths = attachmentDao.getAllAttachmentFilePaths().map { File(it).canonicalPath }.toSet()
        attachmentsDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val canon = runCatching { file.canonicalPath }.getOrNull()
                if (canon != null && canon !in knownPaths) {
                    file.delete()
                }
            }
        }
    }

    private fun deletePrivateFileSafely(path: String) {
        runCatching {
            val dirCanon = attachmentsDir.canonicalPath
            val file = File(path)
            if (file.exists() && file.canonicalPath.startsWith(dirCanon)) {
                file.delete()
            }
        }
    }

    private fun copyUriToPrivateFile(uri: Uri, targetFile: File, maxBytes: Long): Long {
        var total = 0L
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Could not open the selected file.")
        input.use { src ->
            FileOutputStream(targetFile).use { dst ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = src.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IllegalArgumentException(
                            "File is larger than ${formatBytes(maxBytes)}. Choose a smaller file."
                        )
                    }
                    dst.write(buf, 0, read)
                }
                dst.flush()
            }
        }
        require(total > 0L) { "The selected file is empty." }
        return total
    }

    private fun queryMetadata(uri: Uri): Triple<String, String, Long> {
        var name = uri.lastPathSegment.orEmpty().substringAfterLast('/')
        var size = -1L
        val mime = context.contentResolver.getType(uri).orEmpty()
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        return Triple(name, mime, size)
    }

    private fun resolveDocumentKind(displayName: String, mimeType: String): AttachmentKind {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val mime = mimeType.lowercase()
        return when {
            ext == "pdf" || mime == "application/pdf" -> AttachmentKind.PDF
            ext == "docx" || mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ->
                AttachmentKind.DOCX
            ext in AttachmentLimits.TEXT_EXTENSIONS ||
                mime.startsWith("text/") ||
                mime == "application/json" ||
                mime == "application/xml" ||
                mime == "application/javascript" ||
                mime == "application/csv" -> AttachmentKind.TEXT
            mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "bmp") ->
                AttachmentKind.IMAGE_OCR
            else -> throw IllegalArgumentException(
                "Unsupported file type ($displayName). Supported: TXT, MD, CSV, code, PDF, DOCX, and images (reads text in images)."
            )
        }
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024f * 1024f)
        return if (mb >= 1f) String.format(java.util.Locale.US, "%.1f MB", mb)
        else String.format(java.util.Locale.US, "%.0f KB", (bytes / 1024f).coerceAtLeast(1f))
    }
}

data class SummaryBatchPlan(
    val attachment: AttachmentEntity,
    val batches: List<AttachmentPromptContext>,
    val totalChunks: Int,
    val isPartiallyRead: Boolean,
)
