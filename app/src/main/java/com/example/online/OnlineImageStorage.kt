package com.example.online

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Handles saving, decoding, sharing, and MediaStore gallery export for generated images.
 * Uses app-private `filesDir/attachments/` and zero broad storage permissions.
 */
object OnlineImageStorage {
    private const val ATTACHMENTS_DIR = "attachments"
    private const val SHARE_CACHE_DIR = "exports"
    private const val STALE_SHARE_AGE_MS = 60L * 60L * 1000L

    /**
     * Pure-JVM testable writer that verifies image magic bytes, size limit, and canonical
     * path containment inside [attachmentsDir].
     */
    fun saveImageBytesToDir(
        attachmentsDir: File,
        imageBytes: ByteArray,
        preferredExtension: String = "png",
        shortId: String = UUID.randomUUID().toString().take(8),
    ): Pair<File, String> {
        if (imageBytes.isEmpty()) {
            throw IllegalArgumentException("Image data is empty.")
        }
        if (imageBytes.size.toLong() > OnlineApiLimits.MAX_IMAGE_BINARY_BYTES) {
            throw IllegalArgumentException("Generated image is too large to save.")
        }
        val detected = OnlineApiClient.detectImageFormat(imageBytes)
            ?: throw IllegalArgumentException("Unsupported image format. Expected PNG, JPEG, or WebP.")
        val ext = detected.second.ifBlank { preferredExtension.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "png" } }

        if (!attachmentsDir.exists() && !attachmentsDir.mkdirs()) {
            throw IOException("Could not create private attachments folder.")
        }

        val safeId = shortId.lowercase().replace(Regex("[^a-z0-9]"), "").take(12).ifBlank { "img" }
        val displayName = "palm-img-$safeId.$ext"
        val target = File(attachmentsDir, "gen-$safeId.$ext")
        val canonDir = attachmentsDir.canonicalPath
        val canonTarget = target.canonicalPath
        if (!canonTarget.startsWith(canonDir + File.separator)) {
            throw SecurityException("Blocked invalid image save path.")
        }

        try {
            target.outputStream().buffered().use { out ->
                out.write(imageBytes)
                out.flush()
            }
            return target to displayName
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
    }

    fun decodePreviewBitmap(
        file: File,
        maxDimensionPx: Int = 1024,
    ): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return@runCatching null

            var sample = 1
            while (width / sample > maxDimensionPx || height / sample > maxDimensionPx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    /**
     * Copies a generated image into `cacheDir/exports/` and opens the system share sheet
     * via the existing FileProvider (no broad storage permissions required).
     */
    fun shareGeneratedImage(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        chooserTitle: String = "Share image",
    ) {
        val attachmentsDir = File(context.filesDir, ATTACHMENTS_DIR)
        if (!sourceFile.exists() || !sourceFile.canonicalPath.startsWith(attachmentsDir.canonicalPath + File.separator)) {
            throw SecurityException("Blocked invalid image share path.")
        }

        val exportsDir = File(context.cacheDir, SHARE_CACHE_DIR)
        if (!exportsDir.exists() && !exportsDir.mkdirs()) {
            throw IOException("Could not create temporary share folder.")
        }
        val cutoff = System.currentTimeMillis() - STALE_SHARE_AGE_MS
        exportsDir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) {
                runCatching { f.delete() }
            }
        }

        val plan = ImageGenerationPolicy.buildShareIntentPlan(
            packageName = context.packageName,
            displayName = displayName,
            mimeType = mimeType,
            chooserTitle = chooserTitle,
        )
        val tempFile = File(exportsDir, plan.safeFileName)
        if (!tempFile.canonicalPath.startsWith(exportsDir.canonicalPath + File.separator)) {
            throw SecurityException("Blocked invalid temporary share path.")
        }
        sourceFile.copyTo(tempFile, overwrite = true)

        val uri = FileProvider.getUriForFile(context, plan.authority, tempFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = plan.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            if (plan.grantReadPermission) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, plan.chooserTitle).apply {
            if (plan.grantReadPermission) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    /**
     * Saves an image directly to the device gallery via scoped MediaStore (Android 10+).
     * Returns `false` on Android 7–9 so the UI can fall back to `CreateDocument` with zero permissions.
     */
    fun saveToMediaStoreIfSupported(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return false
        }
        val plan = ImageGenerationPolicy.buildGallerySavePlan(
            displayName = displayName,
            mimeType = mimeType,
        )
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, plan.displayName)
            put(MediaStore.Images.Media.MIME_TYPE, plan.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, plan.relativePath)
            put(MediaStore.Images.Media.IS_PENDING, plan.isPending)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create gallery entry.")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
                out.flush()
            } ?: throw IOException("Could not write image to gallery.")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return true
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }
}
