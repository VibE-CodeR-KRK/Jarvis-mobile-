package com.example.voice

/**
 * Pure-Kotlin phrase matcher for offline wake-word detection.
 * Matches user-spoken transcripts against configured trigger phrases
 * without external dependencies.
 */
object WakeWordPhraseMatcher {
    val DEFAULT_WAKE_PHRASES = listOf("hey palm", "palm", "ok palm", "jarvis", "hey jarvis")

    /**
     * Checks if [transcript] contains any of the configured [wakePhrases].
     * Normalizes punctuation, casing, and extra whitespace.
     */
    fun matchesWakeWord(
        transcript: String,
        wakePhrases: List<String> = DEFAULT_WAKE_PHRASES,
    ): Boolean {
        if (transcript.isBlank()) return false
        val clean = transcript.trim().lowercase().replace(Regex("[^a-z0-9\\s]"), " ")
        val tokens = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        val normalized = tokens.joinToString(" ")

        return wakePhrases.any { phrase ->
            val p = phrase.trim().lowercase().replace(Regex("[^a-z0-9\\s]"), " ")
            val pTokens = p.split(Regex("\\s+")).filter { it.isNotBlank() }
            val pNormalized = pTokens.joinToString(" ")
            pNormalized.isNotEmpty() && (normalized == pNormalized || normalized.contains(pNormalized) || tokens.contains(pNormalized))
        }
    }
}
