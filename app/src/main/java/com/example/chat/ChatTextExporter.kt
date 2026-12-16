package com.example.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.local.MessageEntity
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure-Kotlin and Android SAF exporter for conversation history in Markdown and JSON formats.
 * Zero broad storage permissions; uses private cache with FileProvider for sharing.
 */
object ChatTextExporter {

    private const val SHARE_CACHE_DIR = "chat_exports"

    fun exportAsMarkdown(
        conversationTitle: String,
        messages: List<MessageEntity>,
    ): String = buildString {
        append("# ").append(conversationTitle.ifBlank { "PALM Chat Session" }).append("\n\n")
        append("*Exported on: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())).append("*\n\n---\n\n")

        for (msg in messages) {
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
        append("{\n")
        append("  \"title\": \"").append(escapeJson(conversationTitle)).append("\",\n")
        append("  \"exportedAt\": ").append(System.currentTimeMillis()).append(",\n")
        append("  \"messageCount\": ").append(messages.size).append(",\n")
        append("  \"messages\": [\n")
        messages.forEachIndexed { index, msg ->
            append("    {\n")
            append("      \"id\": \"").append(escapeJson(msg.id)).append("\",\n")
            append("      \"role\": \"").append(escapeJson(msg.role)).append("\",\n")
            append("      \"content\": \"").append(escapeJson(msg.content)).append("\",\n")
            append("      \"modelName\": \"").append(escapeJson(msg.modelName)).append("\",\n")
            append("      \"backend\": \"").append(escapeJson(msg.backendName)).append("\",\n")
            append("      \"sourceNote\": \"").append(escapeJson(msg.sourceNote)).append("\",\n")
            append("      \"timestamp\": ").append(msg.createdAt).append("\n")
            append("    }")
            if (index < messages.lastIndex) append(",")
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

    fun shareTextFile(
        context: Context,
        content: String,
        filename: String,
        mimeType: String,
        chooserTitle: String,
    ): Result<Unit> = runCatching {
        val dir = File(context.cacheDir, SHARE_CACHE_DIR).apply { if (!exists()) mkdirs() }
        val file = File(dir, filename)
        FileOutputStream(file).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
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
