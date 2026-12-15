package com.example.attachments

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.example.runtime.VisionImageInput
import java.io.File

/**
 * Decodes a copied image file inside `filesDir/attachments/` into a downscaled,
 * EXIF-oriented RGB24 buffer suitable for `llama.cpp` `mtmd_bitmap_init()`.
 * Recycles every intermediate [Bitmap] immediately to minimize peak memory on 8 GB phones.
 */
object VisionImageDecoder {

    fun decodeToRgb(
        file: File,
        displayName: String,
        maxDimensionPx: Int = AttachmentLimits.MAX_VISION_IMAGE_DIMENSION_PX,
    ): Result<VisionImageInput> = runCatching {
        require(file.exists() && file.isFile) { "Attached image file is missing." }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) {
            "Could not read image dimensions."
        }

        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
            ?: throw IllegalArgumentException("Could not decode image file.")

        var rotated: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            val orientation = readExifOrientation(file)
            rotated = applyExifOrientation(raw, orientation)
            if (rotated !== raw) {
                raw.recycle()
            }

            scaled = scaleDownIfNeeded(rotated, maxDimensionPx)
            if (scaled !== rotated) {
                rotated.recycle()
            }

            val width = scaled.width
            val height = scaled.height
            val pixels = IntArray(width * height)
            scaled.getPixels(pixels, 0, width, 0, 0, width, height)
            val rgb = argbPixelsToRgbBytes(pixels)

            VisionImageInput(
                width = width,
                height = height,
                rgbBytes = rgb,
                displayName = displayName,
            )
        } finally {
            scaled?.takeIf { !it.isRecycled }?.recycle()
            rotated?.takeIf { !it.isRecycled }?.recycle()
            if (!raw.isRecycled) raw.recycle()
        }
    }

    internal fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        val safeMax = maxDim.coerceAtLeast(64)
        while ((width / sample) > safeMax * 2 || (height / sample) > safeMax * 2) {
            sample *= 2
        }
        return sample
    }

    internal fun argbPixelsToRgbBytes(pixels: IntArray): ByteArray {
        val rgb = ByteArray(pixels.size * 3)
        var out = 0
        for (pixel in pixels) {
            rgb[out++] = ((pixel ushr 16) and 0xFF).toByte()
            rgb[out++] = ((pixel ushr 8) and 0xFF).toByte()
            rgb[out++] = (pixel and 0xFF).toByte()
        }
        return rgb
    }

    private fun readExifOrientation(file: File): Int = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = maxOf(w, h)
        if (longest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / longest.toFloat()
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}
