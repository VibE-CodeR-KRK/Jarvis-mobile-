package com.example.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.JarvisApplication
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class ModelDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_DOWNLOAD -> {
                val modelId = intent.getStringExtra(EXTRA_MODEL_ID)
                if (modelId != null) {
                    activeJobs.remove(modelId)?.cancel()
                    serviceScope.launch {
                        (application as JarvisApplication).modelStorageRepository.markCancelled(modelId)
                        if (activeJobs.isEmpty()) stopForegroundAndSelf()
                    }
                } else if (activeJobs.isEmpty()) {
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_CANCEL_ALL_DOWNLOADS -> {
                val cancelledIds = activeJobs.keys.toList()
                cancelledIds.forEach { id -> activeJobs.remove(id)?.cancel() }
                serviceScope.launch {
                    val repo = (application as JarvisApplication).modelStorageRepository
                    cancelledIds.forEach { id -> repo.markCancelled(id) }
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_START_DOWNLOAD -> {
                val modelId = intent.getStringExtra(EXTRA_MODEL_ID)
                if (modelId.isNullOrBlank()) {
                    if (activeJobs.isEmpty()) stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithNotification("Preparing model download...", 0, modelId)
                val app = application as JarvisApplication
                val job = serviceScope.launch {
                    app.modelStorageRepository.executeForegroundDownload(
                        modelId = modelId,
                        onNotifyProgress = { title, pct ->
                            updateNotification(title, pct, modelId)
                        },
                    )
                    activeJobs.remove(modelId)
                    if (activeJobs.isEmpty()) {
                        stopForegroundAndSelf()
                    }
                }
                activeJobs[modelId] = job
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification(text: String, progressPct: Int, modelId: String) {
        val notification = buildNotification(text, progressPct, modelId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String, progressPct: Int, modelId: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.notify(NOTIFICATION_ID, buildNotification(text, progressPct, modelId))
        }
    }

    private fun buildNotification(text: String, progressPct: Int, modelId: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("JARVIS Model Download")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPct.coerceIn(0, 100), progressPct <= 0)
            .addAction(
                0,
                "Cancel",
                PendingIntent.getService(
                    this,
                    modelId.hashCode(),
                    cancelIntent(this, modelId),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    private fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Model Downloads",
                        NotificationManager.IMPORTANCE_LOW,
                    )
                )
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_model_downloads"
        private const val NOTIFICATION_ID = 4101
        const val ACTION_START_DOWNLOAD = "com.example.action.START_MODEL_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "com.example.action.CANCEL_MODEL_DOWNLOAD"
        const val ACTION_CANCEL_ALL_DOWNLOADS = "com.example.action.CANCEL_ALL_MODEL_DOWNLOADS"
        const val EXTRA_MODEL_ID = "extra_model_id"

        fun startIntent(context: Context, modelId: String): Intent =
            Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_MODEL_ID, modelId)
            }

        fun cancelIntent(context: Context, modelId: String): Intent =
            Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
                putExtra(EXTRA_MODEL_ID, modelId)
            }

        fun cancelAllIntent(context: Context): Intent =
            Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_CANCEL_ALL_DOWNLOADS
            }
    }
}
