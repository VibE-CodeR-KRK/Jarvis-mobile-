package com.example.screen

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.JarvisApplication
import com.example.R

import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureService : Service() {

    private val sessionLock = Any()
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var activeSessionCompleted: AtomicBoolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_CAPTURE) {
            completeActiveSession()
            cleanupProjection()
            (application as JarvisApplication).screenController.markSessionStopped()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_DATA_INTENT)
        }

        if (resultCode != Activity.RESULT_OK || dataIntent == null) {
            (application as JarvisApplication).screenController.onCaptureFailed(
                "MediaProjection consent token was invalid or cancelled."
            )
            stopSelf()
            return START_NOT_STICKY
        }

        val stopPendingIntent = android.app.PendingIntent.getService(
            this,
            NOTIFICATION_ID,
            Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_STOP_CAPTURE },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("PALM Screen View (Active)")
            .setContentText("User-consented single-frame metadata capture (view-only)")
            .setSmallIcon(R.drawable.ic_notification_palm)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stopPendingIntent)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            (application as JarvisApplication).screenController.onCaptureFailed(
                "Foreground screen capture blocked by OS: ${t.message ?: "error"}"
            )
            stopSelf()
            return START_NOT_STICKY
        }

        captureSingleFrame(resultCode, dataIntent)
        return START_NOT_STICKY
    }

    private fun captureSingleFrame(resultCode: Int, dataIntent: Intent) {
        val app = application as JarvisApplication
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            mpm.getMediaProjection(resultCode, dataIntent)
        } catch (t: Throwable) {
            app.screenController.onCaptureFailed("MediaProjection denied: ${t.message ?: "error"}")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (projection == null) {
            app.screenController.onCaptureFailed("MediaProjection returned null.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val thread = HandlerThread("jarvis-screen-capture").apply { start() }
        val completed = AtomicBoolean(false)
        synchronized(sessionLock) {
            mediaProjection = projection
            captureThread = thread
            activeSessionCompleted = completed
        }
        val handler = Handler(thread.looper)

        val timeoutRunnable = Runnable {
            if (completed.compareAndSet(false, true)) {
                app.screenController.onCaptureFailed(
                    "Timed out waiting for MediaProjection display frame."
                )
                cleanupProjection()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        handler.postDelayed(timeoutRunnable, CAPTURE_TIMEOUT_MS)

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (completed.compareAndSet(false, true)) {
                    handler.removeCallbacks(timeoutRunnable)
                    app.screenController.onCaptureFailed(
                        "Screen capture session stopped before a frame was read."
                    )
                    cleanupProjection()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }, handler)

        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(720)
        val height = metrics.heightPixels.coerceAtLeast(1280)
        val density = metrics.densityDpi

        try {
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            synchronized(sessionLock) {
                imageReader = reader
            }

            reader.setOnImageAvailableListener({ r ->
                if (!completed.compareAndSet(false, true)) return@setOnImageAvailableListener
                handler.removeCallbacks(timeoutRunnable)
                val image = r.acquireLatestImage()
                if (image == null) {
                    app.screenController.onCaptureFailed("No image buffer available.")
                    cleanupProjection()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@setOnImageAvailableListener
                }
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val bitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888,
                    )
                    bitmap.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height)
                    bitmap.recycle()

                    val isSecureBlank = isLikelySecureBlankFrame(cropped)
                    app.screenController.onCapturedFrame(
                        width = cropped.width,
                        height = cropped.height,
                        isLikelySecureBlank = isSecureBlank,
                    )
                    cropped.recycle()
                } catch (t: Throwable) {
                    app.screenController.onCaptureFailed("Frame processing error: ${t.message ?: "error"}")
                } finally {
                    image.close()
                    cleanupProjection()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }, handler)

            val createdDisplay = projection.createVirtualDisplay(
                "jarvis_single_frame",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )
            synchronized(sessionLock) {
                virtualDisplay = createdDisplay
            }
        } catch (t: Throwable) {
            if (completed.compareAndSet(false, true)) {
                handler.removeCallbacks(timeoutRunnable)
                app.screenController.onCaptureFailed(
                    "Unable to create VirtualDisplay: ${t.message ?: "error"}"
                )
            }
            cleanupProjection()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun completeActiveSession(): Boolean {
        return synchronized(sessionLock) {
            activeSessionCompleted?.compareAndSet(false, true) ?: false
        }
    }

    private fun isLikelySecureBlankFrame(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 10).coerceAtLeast(1)
        val stepY = (bitmap.height / 10).coerceAtLeast(1)
        var nonBlackPixels = 0
        for (x in 0 until bitmap.width step stepX) {
            for (y in 0 until bitmap.height step stepY) {
                val px = bitmap.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                if (r > 6 || g > 6 || b > 6) {
                    nonBlackPixels++
                    if (nonBlackPixels >= 3) return false
                }
            }
        }
        return true
    }

    private fun cleanupProjection() {
        val displayToRelease: VirtualDisplay?
        val readerToClose: ImageReader?
        val projectionToStop: MediaProjection?
        val threadToQuit: HandlerThread?
        synchronized(sessionLock) {
            displayToRelease = virtualDisplay
            virtualDisplay = null
            readerToClose = imageReader
            imageReader = null
            projectionToStop = mediaProjection
            mediaProjection = null
            threadToQuit = captureThread
            captureThread = null
            activeSessionCompleted = null
        }
        // Release outside sessionLock because MediaProjection.stop() may invoke Callback.onStop().
        runCatching { displayToRelease?.release() }
        runCatching { readerToClose?.close() }
        runCatching { projectionToStop?.stop() }
        runCatching { threadToQuit?.quitSafely() }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Screen Frame Capture",
                        NotificationManager.IMPORTANCE_LOW,
                    )
                )
            }
        }
    }

    override fun onDestroy() {
        cleanupProjection()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_screen_capture"
        private const val NOTIFICATION_ID = 4201
        private const val CAPTURE_TIMEOUT_MS = 5_000L
        const val ACTION_STOP_CAPTURE = "com.example.action.STOP_SCREEN_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA_INTENT = "extra_data_intent"

        fun startCaptureIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA_INTENT, data)
            }
    }
}
