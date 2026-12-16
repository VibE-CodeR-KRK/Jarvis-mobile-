package com.example.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WakeWordSessionState(
    val isEnabled: Boolean = false,
    val isActivelyListening: Boolean = false,
    val statusNote: String = "Off. Requires explicit consent and on-device speech recognition.",
    val lastDetectedPhrase: String? = null,
)

/**
 * Pure-Kotlin state machine for opt-in, visible on-device wake-word listening.
 * Never activates hidden monitoring; callers must surface a visible indicator
 * and Stop action whenever [WakeWordSessionState.isActivelyListening] is true.
 */
class WakeWordListenerController(
    private val wakePhrases: List<String> = WakeWordPhraseMatcher.DEFAULT_WAKE_PHRASES,
) {
    private val _state = MutableStateFlow(WakeWordSessionState())
    val state: StateFlow<WakeWordSessionState> = _state.asStateFlow()

    fun start(
        hasMicPermission: Boolean,
        isOnDeviceSttAvailable: Boolean,
        consentAcknowledged: Boolean = true,
    ): Boolean {
        if (!consentAcknowledged) {
            _state.value = WakeWordSessionState(
                isEnabled = false,
                isActivelyListening = false,
                statusNote = CONSENT_REQUIRED_MESSAGE,
            )
            return false
        }
        if (!isOnDeviceSttAvailable) {
            _state.value = WakeWordSessionState(
                isEnabled = false,
                isActivelyListening = false,
                statusNote = UNAVAILABLE_MESSAGE,
            )
            return false
        }
        if (!hasMicPermission) {
            _state.value = WakeWordSessionState(
                isEnabled = false,
                isActivelyListening = false,
                statusNote = "Microphone permission is required for wake-word detection.",
            )
            return false
        }
        _state.value = WakeWordSessionState(
            isEnabled = true,
            isActivelyListening = true,
            statusNote = "Listening locally for 'Hey PALM'. Tap Stop anytime.",
        )
        return true
    }

    fun stop() {
        _state.value = WakeWordSessionState(
            isEnabled = false,
            isActivelyListening = false,
            statusNote = "Stopped. Wake-word detection is off.",
        )
    }

    fun processTranscript(transcript: String): Boolean {
        if (!_state.value.isActivelyListening) return false
        val matched = WakeWordPhraseMatcher.matchesWakeWord(transcript, wakePhrases)
        if (matched) {
            _state.value = _state.value.copy(
                lastDetectedPhrase = transcript.trim(),
                statusNote = "Wake phrase detected.",
            )
        }
        return matched
    }

    companion object {
        const val UNAVAILABLE_MESSAGE =
            "Wake word needs on-device speech recognition, which this device does not have"
        const val CONSENT_REQUIRED_MESSAGE =
            "Review and accept the wake-word consent notice before turning it on."

        fun shouldShowConsentDialog(consentAcknowledged: Boolean): Boolean = !consentAcknowledged
    }
}
