package com.example.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.local.MessageEntity
import com.example.memory.SensitiveDataGuard
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure-Kotlin and Android SAF exporter for conversation history in Markdown and JSON formats.
 * Zero broad storage permissions; uses private cache with FileProvider for sharing.
 * Strips secret-screen notices and any messages containing detected secrets before export.
 */
object ChatTextExporter {

    const val SHARE_CACHE_DIR = "exports"
    const val MARKDOWN_FILENAME = "palm_chat_export.md"
    const val MARKDOWN_MIME_TYPE = "text/markdown"
    const val JSON_FILENAME = "palm_chat_export.json"
    const val JSON_MIME_TYPE = "application/json"
    private const val PRIVACY_GUARD_MODEL = "PALM Privacy Guard"

    private fun containsSecret(text: String): Boolean =
        SensitiveDataGuard.containsSensitiveData(text) || SensitiveDataGuard.isSecretAssignment(text)

    private fun safeTitle(raw: String): String {
        val clean = raw.trim()
        return if (clean.isBlank() || containsSecret(clean)) "PALM Chat Session" else clean
    }

    fun filterExportableMessages(messages: List<MessageEntity>): List<MessageEntity> {
        val result = ArrayList<MessageEntity>(messages.size)
        for (msg in messages) {
            if (msg.role.equals("ASSISTANT", ignoreCase = true) &&
                msg.modelName.equals(PRIVACY_GUARD_MODEL, ignoreCase = true)
            ) {
                // Drop the secret-screen notice and the preceding user message if it held a secret.
                val prev = result.lastOrNull()
                if (prev != null && prev.role.equals("USER", ignoreCase = true) &&
                    containsSecret(prev.content)
                ) {
                    result.removeAt(result.lastIndex)
                }
                continue
            }
            if (containsSecret(msg.content)) {
                continue
            }
            val safeSourceNote = if (containsSecret(msg.sourceNote)) "" else msg.sourceNote
            val safeModelName = if (containsSecret(msg.modelName)) "PALM" else msg.modelName
            result.add(
                if (safeSourceNote == msg.sourceNote && safeModelName == msg.modelName) msg
                else msg.copy(sourceNote = safeSourceNote, modelName = safeModelName)
            )
        }
        return result
    }

    fun exportAsMarkdown(
        conversationTitle: String,
        messages: List<MessageEntity>,
    ): String = buildString {
        val safeMessages = filterExportableMessages(messages)
        append("# ").append(safeTitle(conversationTitle)).append("\n\n")
        append("*Exported on: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())).append("*\n\n---\n\n")

        for (msg in safeMessages) {
            val roleHeader = if (msg.role.equals("USER", ignoreCase = true)) "### You" else "### ${msg.modelName.ifBlank { "PALM" }}"
            val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(msg.createdAt))
            append(roleHeader).append(" (").append(time).append(")\n\n")
            append(msg.content.trim()).append("\n\n")
            if (msg.sourceNote.isNotBlank()) {
                append("> *").append(msg.sourceNote).append("*\n\n")
            }
            append("---\n\n")
        }
    }

    fun exportAsJson(
        conversationTitle: String,
        messages: List<MessageEntity>,
    ): String = buildString {
        val safeMessages = filterExportableMessages(messages)
        append("{\n")
        append("  \"title\": \"").append(escapeJson(safeTitle(conversationTitle))).append("\",\n")
        append("  \"exportedAt\": ").append(System.currentTimeMillis()).append(",\n")
        append("  \"messageCount\": ").append(safeMessages.size).append(",\n")
        append("  \"messages\": [\n")
        safeMessages.forEachIndexed { index, msg ->
            append("    {\n")
            append("      \"id\": \"").append(escapeJson(msg.id)).append("\",\n")
            append("      \"role\": \"").append(escapeJson(msg.role)).append("\",\n")
            append("      \"content\": \"").append(escapeJson(msg.content)).append("\",\n")
            append("      \"modelName\": \"").append(escapeJson(msg.modelName)).append("\",\n")
            append("      \"backend\": \"").append(escapeJson(msg.backendName)).append("\",\n")
            append("      \"sourceNote\": \"").append(escapeJson(msg.sourceNote)).append("\",\n")
            append("      \"timestamp\": ").append(msg.createdAt).append("\n")
            append("    }")
            if (index < safeMessages.lastIndex) append(",")
            append("\n")
        }
        append("  ]\n")
        append("}\n")
    }

    fun writeToUri(
        context: Context,
        uri: Uri,
        content: String,
    ): Result<Unit> = runCatching {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: error("Could not open destination URI for writing.")
    }

    fun buildShareIntent(
        uri: Uri,
        filename: String,
        mimeType: String,
    ): Intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, filename)
        clipData = android.content.ClipData.newRawUri(filename, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun shareTextFile(
        context: Context,
        content: String,
        filename: String,
        mimeType: String,
        chooserTitle: String,
    ): Result<Unit> = runCatching {
        val dir = File(context.cacheDir, SHARE_CACHE_DIR)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create temporary export folder.")
        }
        val safeName = File(filename).name
        val file = File(dir, safeName)
        if (!file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            throw SecurityException("Blocked invalid export file path.")
        }
        FileOutputStream(file).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = buildShareIntent(uri, safeName, mimeType)
        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun escapeJson(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(String.format(Locale.US, "\\u%04x", ch.code)) else append(ch)
            }
        }
    }
}
