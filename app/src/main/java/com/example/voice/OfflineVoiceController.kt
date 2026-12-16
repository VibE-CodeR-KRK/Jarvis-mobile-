package com.example.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.example.domain.model.OfflineSpeechEngine
import com.example.domain.model.VoiceAssistantState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.UUID

class OfflineVoiceController(private val context: Context) {

    private val _state = MutableStateFlow(VoiceAssistantState())
    val state: StateFlow<VoiceAssistantState> = _state.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false
    private var offlineTtsVoiceFound: Boolean = false
    private var speechRatePercent: Int = 100

    init {
        refreshCapabilities()
        initOfflineTts()
    }

    fun setSpeechRatePercent(percent: Int) {
        val clamped = percent.coerceIn(50, 200)
        speechRatePercent = clamped
        tts?.setSpeechRate(clamped / 100f)
    }

    fun refreshCapabilities() {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        val onDeviceSttReady = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } else {
            false
        }

        _state.update { current ->
            val note = when {
                !hasMic -> "Grant Microphone permission to enable offline Push-to-Talk."
                !onDeviceSttReady -> "Android on-device speech pack unavailable; cloud STT blocked by offline-only policy."
                else -> "On-device SpeechRecognizer ready. Hold or tap Push-to-Talk."
            }
            current.copy(
                selectedSttEngine = OfflineSpeechEngine.ANDROID_OFFLINE_STT,
                statusMessage = if (current.isListening) current.statusMessage else note,
            )
        }
    }

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isOnDeviceSttAvailable(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } else {
            false
        }
    }

    fun startListening() {
        if (!hasRecordAudioPermission()) {
            _state.update { it.copy(statusMessage = "Microphone permission is required for Push-to-Talk.") }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            _state.update {
                it.copy(
                    isListening = false,
                    statusMessage = "On-device SpeechRecognizer is not available on this device/ROM. Cloud fallback is disabled.",
                )
            }
            return
        }

        stopListeningInternal()
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.update {
                    it.copy(
                        isListening = true,
                        statusMessage = "Listening locally (on-device STT)...",
                        lastTranscript = "",
                    )
                }
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.1f, 1.0f)
                _state.update { it.copy(waveformPhase = normalized) }
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                _state.update { it.copy(isListening = false, waveformPhase = 0f) }
            }

            override fun onError(error: Int) {
                _state.update {
                    it.copy(
                        isListening = false,
                        waveformPhase = 0f,
                        statusMessage = "On-device STT error code $error (offline-only, no cloud fallback).",
                    )
                }
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull().orEmpty().trim()
                _state.update {
                    it.copy(
                        isListening = false,
                        waveformPhase = 0f,
                        statusMessage = if (text.isNotEmpty()) "Speech captured locally." else "No speech detected.",
                        lastTranscript = text,
                    )
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    _state.update { it.copy(lastTranscript = partial) }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        recognizer.startListening(intent)
        _state.update { it.copy(isListening = true) }
    }

    fun stopListening() {
        speechRecognizer?.stopListening()
        _state.update { it.copy(isListening = false, waveformPhase = 0f) }
    }

    private fun stopListeningInternal() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    fun speakOffline(text: String) {
        val engine = tts ?: return
        if (!ttsReady || !offlineTtsVoiceFound) {
            _state.update {
                it.copy(ttsVoiceLabel = "No offline TTS voice installed on device")
            }
            return
        }
        engine.setSpeechRate(speechRatePercent / 100f)
        val utteranceId = UUID.randomUUID().toString()
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stopSpeaking() {
        tts?.stop()
        _state.update { it.copy(isSpeaking = false) }
    }

    fun toggleWakeWordNote(): String {
        return "Always-on wake-word DSP requires an integrated Sherpa-ONNX / KWS native engine (not active in v1). Use Push-to-Talk."
    }

    private fun initOfflineTts() {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                val offlineVoice = engine.voices
                    ?.firstOrNull { !it.isNetworkConnectionRequired && it.locale.language == Locale.getDefault().language }
                    ?: engine.voices?.firstOrNull { !it.isNetworkConnectionRequired }

                if (offlineVoice != null) {
                    engine.voice = offlineVoice
                    ttsReady = true
                    offlineTtsVoiceFound = true
                    _state.update { it.copy(ttsVoiceLabel = "Offline TTS: ${offlineVoice.name}") }
                } else {
                    ttsReady = false
                    offlineTtsVoiceFound = false
                    _state.update { it.copy(ttsVoiceLabel = "Offline TTS pack not installed") }
                }

                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = true) }
                    }

                    override fun onDone(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = false) }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = false) }
                    }
                })
            } else {
                ttsReady = false
                _state.update { it.copy(ttsVoiceLabel = "System TTS unavailable") }
            }
        }
    }
}
