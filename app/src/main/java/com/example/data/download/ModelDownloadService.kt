package com.example.data.download

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.JarvisApplication
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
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
                    val cancelledJob = activeJobs.remove(modelId)
                    cancelledJob?.cancel()
                    serviceScope.launch {
                        cancelledJob?.cancelAndJoin()
                        if (!activeJobs.containsKey(modelId)) {
                            (application as JarvisApplication).modelStorageRepository.markCancelled(modelId)
                        }
                        if (activeJobs.isEmpty()) stopForegroundAndSelf()
                    }
                } else if (activeJobs.isEmpty()) {
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_CANCEL_ALL_DOWNLOADS -> {
                val cancelledEntries = activeJobs.keys.toList().mapNotNull { id ->
                    val job = activeJobs.remove(id)
                    job?.cancel()
                    id to job
                }
                serviceScope.launch {
                    val repo = (application as JarvisApplication).modelStorageRepository
                    cancelledEntries.forEach { (id, job) ->
                        job?.cancelAndJoin()
                        if (!activeJobs.containsKey(id)) {
                            repo.markCancelled(id)
                        }
                    }
                    if (activeJobs.isEmpty()) stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_START_DOWNLOAD -> {
                val modelId = intent.getStringExtra(EXTRA_MODEL_ID)
                if (modelId.isNullOrBlank()) {
                    if (activeJobs.isEmpty()) stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                val app = application as JarvisApplication
                val startedForeground = runCatching {
                    startForegroundWithNotification("Preparing download...", 0, modelId)
                }.isSuccess
                if (!startedForeground) {
                    serviceScope.launch {
                        app.modelStorageRepository.markCancelled(modelId)
                        if (activeJobs.isEmpty()) stopForegroundAndSelf()
                    }
                    return START_NOT_STICKY
                }
                lateinit var job: Job
                var previousJob: Job? = null
                job = serviceScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        previousJob?.cancelAndJoin()
                        app.modelStorageRepository.executeForegroundDownload(
                            modelId = modelId,
                            onNotifyProgress = { title, pct ->
                                updateNotification(title, pct, modelId)
                            },
                        )
                    } finally {
                        activeJobs.remove(modelId, job)
                        if (activeJobs.isEmpty()) {
                            stopForegroundAndSelf()
                        }
                    }
                }
                previousJob = activeJobs.put(modelId, job)
                previousJob?.cancel()
                job.start()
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

    private fun canPostNotifications(): Boolean {
        val osAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        return osAllowed && NotificationManagerCompat.from(this).areNotificationsEnabled()
    }

    private fun updateNotification(text: String, progressPct: Int, modelId: String) {
        if (!canPostNotifications()) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.notify(NOTIFICATION_ID, buildNotification(text, progressPct, modelId))
        }
    }

    private fun buildNotification(text: String, progressPct: Int, modelId: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("PALM Model Download")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification_palm)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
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
