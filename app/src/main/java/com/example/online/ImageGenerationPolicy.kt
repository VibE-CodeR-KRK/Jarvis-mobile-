package com.example.online

import java.util.Locale

data class GallerySavePlan(
    val displayName: String,
    val mimeType: String,
    val relativePath: String,
    val isPending: Int,
)

data class ShareIntentPlan(
    val authority: String,
    val safeFileName: String,
    val mimeType: String,
    val chooserTitle: String,
    val grantReadPermission: Boolean,
)

/**
 * Pure-Kotlin privacy and storage rules for generated images.
 * Enforces strict API key separation (never reuses a chat provider's key for image requests)
 * and builds scoped MediaStore (`Pictures/PALM`) and FileProvider share plans.
 */
object ImageGenerationPolicy {

    const val GALLERY_RELATIVE_PATH = "Pictures/PALM"

    /**
     * Returns only the dedicated image-generation API key.
     * Never falls back to any chat provider's key, even when base URLs match.
     */
    fun resolveImageApiKey(imageSlotKey: String?): String? =
        imageSlotKey?.trim()?.takeIf { it.isNotEmpty() }

    fun canSendImageRequest(imageSlotKey: String?): Boolean =
        resolveImageApiKey(imageSlotKey) != null

    fun sanitizeFileName(rawDisplayName: String, fallback: String = "palm-image.png"): String =
        rawDisplayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .replace(Regex("\\.{2,}"), "_")
            .trim('.')
            .takeIf { it.isNotBlank() }
            ?: fallback

    fun buildGallerySavePlan(
        displayName: String,
        mimeType: String,
    ): GallerySavePlan = GallerySavePlan(
        displayName = sanitizeFileName(displayName),
        mimeType = mimeType.trim().lowercase(Locale.US).ifBlank { "image/png" },
        relativePath = GALLERY_RELATIVE_PATH,
        isPending = 1,
    )

    fun buildShareIntentPlan(
        packageName: String,
        displayName: String,
        mimeType: String,
        chooserTitle: String = "Share image",
    ): ShareIntentPlan = ShareIntentPlan(
        authority = "${packageName.trim()}.fileprovider",
        safeFileName = sanitizeFileName(displayName),
        mimeType = mimeType.trim().lowercase(Locale.US).ifBlank { "image/png" },
        chooserTitle = chooserTitle.ifBlank { "Share image" },
        grantReadPermission = true,
    )
}
