package com.example.attachments

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Bundled on-device OCR using com.google.mlkit:text-recognition (Latin model bundled in APK).
 * Works 100% offline with zero Play Services download. Explicitly labeled "reads text in images"
 * — it does not interpret photos visually.
 */
class BundledImageOcrExtractor {

    suspend fun extractText(
        imageFile: File,
        maxChars: Int = AttachmentLimits.MAX_EXTRACTED_CHARS,
    ): Result<ExtractionResult> = runCatching {
        require(imageFile.exists() && imageFile.isFile) { "Image file is missing." }
        require(imageFile.length() <= AttachmentLimits.MAX_IMAGE_FILE_BYTES) {
            "Image is larger than ${AttachmentLimits.MAX_IMAGE_FILE_BYTES / (1024 * 1024)} MB. Choose a smaller image."
        }

        val bitmap = decodeDownscaledBitmap(imageFile, AttachmentLimits.MAX_OCR_IMAGE_DIMENSION_PX)
            ?: throw IllegalArgumentException("Could not open this image. Try a JPG or PNG file.")

        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val visionText = suspendCancellableCoroutine { cont ->
                recognizer.process(inputImage)
                    .addOnSuccessListener { result ->
                        if (cont.isActive) cont.resume(result)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }

            val raw = visionText.text.orEmpty().trim()
            require(raw.isNotEmpty()) {
                "No readable text found in this image. PALM reads text in images offline; clear, well-lit printed text works best."
            }

            val truncated = raw.length > maxChars
            val kept = if (truncated) raw.substring(0, maxChars).trim() else raw
            val sections = listOf(ExtractedSection(label = "Image text", text = kept))
            val note = if (truncated) {
                "Reads text in images · Read first ${maxChars / 1000}k of ${raw.length / 1000}k characters."
            } else {
                "Reads text in images · ${kept.length} characters found."
            }

            ExtractionResult(
                kind = AttachmentKind.IMAGE_OCR,
                sections = sections,
                totalCharsRead = kept.length,
                totalSectionsInDocument = 1,
                isPartiallyRead = truncated,
                statusNote = note,
            )
        } finally {
            recognizer.close()
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun decodeDownscaledBitmap(file: File, maxDimensionPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sample = 1
        while (rawW / sample > maxDimensionPx * 2 || rawH / sample > maxDimensionPx * 2) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        val rotation = readExifRotationDegrees(file)
        val maxSide = maxOf(decoded.width, decoded.height)
        val scale = if (maxSide > maxDimensionPx) maxDimensionPx.toFloat() / maxSide.toFloat() else 1f
        if (rotation == 0f && scale == 1f) return decoded

        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (rotation != 0f) postRotate(rotation)
        }
        val transformed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (transformed !== decoded && !decoded.isRecycled) {
            decoded.recycle()
        }
        return transformed
    }

    private fun readExifRotationDegrees(file: File): Float {
        return runCatching {
            when (ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
    }
}
