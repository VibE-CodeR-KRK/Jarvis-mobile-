package com.example.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Opt-in foreground service for on-device wake-word listening.
 * Enforces:
 * - Visible persistent notification with an explicit Stop action.
 * - Strict RECORD_AUDIO permission check and SpeechRecognizer.isOnDeviceRecognitionAvailable check.
 * - Immediately stops itself if on-device recognition is unavailable (no hidden/fake monitoring).
 */
class WakeWordService : Service() {

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                _statusNote.value = "Stopped from notification. Wake-word detection is off."
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (!hasMicPermission(this)) {
                    _statusNote.value = "Microphone permission is required for wake-word detection."
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!isOnDeviceSttAvailable(this)) {
                    _statusNote.value = "On-device speech recognition is not available on this device. Wake-word service stopped."
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithNotification()
                startOnDeviceListening()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopOnDeviceListening()
        _isRunning.value = false
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        ensureNotificationChannel()
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("PALM Wake-Word Active")
            .setContentText("Listening locally for \"Hey PALM\". Tap Stop anytime.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        _isRunning.value = true
        _statusNote.value = "Listening locally for 'Hey PALM'. Use Stop in the notification or Voice screen."
    }

    private fun startOnDeviceListening() {
        if (isListening) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            _statusNote.value = "On-device wake-word listening requires Android 12+."
            stopSelf()
            return
        }
        val recognizer = runCatching {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        }.getOrNull() ?: run {
            _statusNote.value = "On-device speech recognizer could not be created on this device."
            stopSelf()
            return
        }
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (!_isRunning.value) return
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> restartRecognizer()
                    else -> {
                        _statusNote.value = "Wake-word stopped (on-device recognizer error $error)."
                        stopSelf()
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                handleMatches(results)
                if (_isRunning.value) restartRecognizer()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                handleMatches(partialResults)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        isListening = true
        launchRecognitionIntent()
    }

    private fun handleMatches(bundle: Bundle?) {
        val matches = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        for (phrase in matches) {
            if (WakeWordPhraseMatcher.matchesWakeWord(phrase)) {
                _detectedPhrase.value = phrase.trim()
                _statusNote.value = "Wake phrase detected: \"${phrase.trim()}\""
                break
            }
        }
    }

    private fun launchRecognitionIntent() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        runCatching { speechRecognizer?.startListening(intent) }.onFailure {
            _statusNote.value = "Could not start on-device wake-word listener."
            stopSelf()
        }
    }

    private fun restartRecognizer() {
        if (!_isRunning.value || !isListening) return
        runCatching { speechRecognizer?.cancel() }
        launchRecognitionIntent()
    }

    private fun stopOnDeviceListening() {
        isListening = false
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "PALM Wake-Word Listening",
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "Shown while opt-in on-device wake-word detection is using the microphone."
                    }
                )
            }
        }
    }

    companion object {
        const val ACTION_START = "com.example.voice.action.WAKE_WORD_START"
        const val ACTION_STOP = "com.example.voice.action.WAKE_WORD_STOP"
        private const val CHANNEL_ID = "palm_wake_word_channel"
        private const val NOTIFICATION_ID = 4102

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _statusNote = MutableStateFlow("Off. Requires explicit consent and on-device speech recognition.")
        val statusNote: StateFlow<String> = _statusNote.asStateFlow()

        private val _detectedPhrase = MutableStateFlow<String?>(null)
        val detectedPhrase: StateFlow<String?> = _detectedPhrase.asStateFlow()

        fun consumeDetectedPhrase() {
            _detectedPhrase.value = null
        }

        fun hasMicPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        fun isOnDeviceSttAvailable(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).apply { action = ACTION_START }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }
    }
}
