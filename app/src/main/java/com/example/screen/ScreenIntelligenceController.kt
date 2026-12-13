package com.example.screen

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import androidx.core.content.ContextCompat
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.ScreenCaptureContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class ScreenIntelligenceController(private val context: Context) {

    private val _captureContext = MutableStateFlow(JarvisSampleCatalog.initialEmptyScreenCapture())
    val captureContext: StateFlow<ScreenCaptureContext> = _captureContext.asStateFlow()

    private val _isSessionActive = MutableStateFlow(false)
    val isSessionActive: StateFlow<Boolean> = _isSessionActive.asStateFlow()

    fun createConsentIntent(): Intent {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return mpm.createScreenCaptureIntent()
    }

    fun startSingleFrameCapture(resultCode: Int, data: Intent) {
        _isSessionActive.value = true
        runCatching {
            ContextCompat.startForegroundService(
                context,
                ScreenCaptureService.startCaptureIntent(context, resultCode, data),
            )
        }.onFailure { err ->
            onCaptureFailed("Unable to start ScreenCaptureService: ${err.message ?: "error"}")
        }
    }

    fun onCaptureFailed(reason: String) {
        _isSessionActive.value = false
        val timeLabel = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _captureContext.value = JarvisSampleCatalog.initialEmptyScreenCapture().copy(
            capturedAtLabel = "Failed $timeLabel",
            summary = reason,
            isExplicitVisibleSession = false,
        )
    }

    fun onCapturedFrame(width: Int, height: Int, isLikelySecureBlank: Boolean) {
        val timeLabel = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

        val summary = when {
            isLikelySecureBlank ->
                "Captured frame ($width × $height) appears blank/black. The active window likely uses FLAG_SECURE (protected by Android/MIUI)."
            else ->
                "View-only capture ($width × $height) completed via MediaProjection. Volatile bitmap was disposed immediately; nothing was written to disk or uploaded."
        }

        val keyValues = buildList {
            add("Mode" to "View-Only (No Device Control)")
            add("Frame Resolution" to "$width × $height")
            add("FLAG_SECURE Blank" to if (isLikelySecureBlank) "Yes (Protected)" else "No")
        }

        _captureContext.value = ScreenCaptureContext(
            id = "cap-${UUID.randomUUID().toString().take(8)}",
            sourceApp = "Android Display Frame (View-Only)",
            resolution = "$width × $height",
            capturedAtLabel = "Captured $timeLabel",
            summary = summary,
            extractedKeyValues = keyValues,
            detectedUiElements = emptyList(),
            isExplicitVisibleSession = true,
        )
        _isSessionActive.value = false
    }

    fun stopActiveCapture() {
        runCatching {
            val stopIntent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_STOP_CAPTURE
            }
            context.startService(stopIntent)
        }
        _isSessionActive.value = false
    }

    fun clearCapture() {
        stopActiveCapture()
        _captureContext.value = JarvisSampleCatalog.initialEmptyScreenCapture()
    }
}
