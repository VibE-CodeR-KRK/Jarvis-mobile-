package com.example.voice

import java.security.MessageDigest
import java.util.Locale

enum class PiperVoiceDownloadState {
    NOT_INSTALLED,
    DOWNLOADING,
    VERIFYING_SHA256,
    INSTALLED,
    FAILED,
}

/**
 * Official Piper VITS voice pack metadata compatible with `k2-fsa/sherpa-onnx` (Apache-2.0).
 * Base APK stays small: voices are optional downloads stored in app-private `filesDir/voices/`.
 *
 * NOTE: Static SHA-256 manifests are not published separately by k2-fsa/sherpa-onnx releases.
 * PALM refuses to install unverified archives — supply the verified SHA-256 from your download
 * source before installing so integrity is always checked before use.
 */
data class PiperVoiceSpec(
    val id: String,
    val displayName: String,
    val languageLabel: String,
    val qualityLabel: String,
    val archiveUrl: String,
    val modelFileName: String,
    val estimatedSizeMb: Int,
    val estimatedRamMb: Int,
    val licenseNote: String,
    val expectedSha256: String = "",
    val downloadState: PiperVoiceDownloadState = PiperVoiceDownloadState.NOT_INSTALLED,
    val downloadProgress: Float = 0f,
    val measuredSizeBytes: Long = 0L,
    val measuredPeakRamMb: Int? = null,
    val errorMessage: String? = null,
) {
    val isInstalled: Boolean get() = downloadState == PiperVoiceDownloadState.INSTALLED
    val hasPinnedSha256: Boolean get() = PiperSha256Validator.isValidSha256Hex(expectedSha256)
}

sealed interface PiperRamCheckResult {
    data object Allowed : PiperRamCheckResult
    data class Blocked(val reason: String) : PiperRamCheckResult
}

object PiperVoiceCatalog {
    const val VOICE_ID_SYSTEM_TTS = "android_system_tts"

    /**
     * Exact official release URLs under `k2-fsa/sherpa-onnx` `tts-models` release tag.
     * `expectedSha256` is intentionally blank instead of inventing unverified checksums.
     */
    fun defaultVoices(): List<PiperVoiceSpec> = listOf(
        PiperVoiceSpec(
            id = "vits-piper-en_US-lessac-low",
            displayName = "Lessac (US English)",
            languageLabel = "en-US",
            qualityLabel = "Low · Fast",
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-low.tar.bz2",
            modelFileName = "en_US-lessac-low.onnx",
            estimatedSizeMb = 64,
            estimatedRamMb = 180,
            licenseNote = "sherpa-onnx: Apache-2.0 · Piper/Lessac dataset (verify model card before redistribution)",
        ),
        PiperVoiceSpec(
            id = "vits-piper-hi_IN-pratham-medium",
            displayName = "Pratham (Hindi)",
            languageLabel = "hi-IN",
            qualityLabel = "Medium · Male",
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-pratham-medium.tar.bz2",
            modelFileName = "hi_IN-pratham-medium.onnx",
            estimatedSizeMb = 64,
            estimatedRamMb = 210,
            licenseNote = "sherpa-onnx: Apache-2.0 · Piper Hindi voice (verify model card before redistribution)",
        ),
        PiperVoiceSpec(
            id = "vits-piper-hi_IN-priyamvada-medium",
            displayName = "Priyamvada (Hindi)",
            languageLabel = "hi-IN",
            qualityLabel = "Medium · Female",
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium.tar.bz2",
            modelFileName = "hi_IN-priyamvada-medium.onnx",
            estimatedSizeMb = 64,
            estimatedRamMb = 210,
            licenseNote = "sherpa-onnx: Apache-2.0 · Piper Hindi voice (verify model card before redistribution)",
        ),
    )

    /**
     * Reuses PALM's exact physical-RAM-only safety rule (no swap):
     * - activeModelRamMb + voiceRamMb <= maxModelRamMb
     * - availablePhysicalRamMb >= voiceRamMb + safetyMarginMb
     */
    fun checkPhysicalRamForVoice(
        voiceRamMb: Int,
        activeModelRamMb: Int,
        availablePhysicalRamMb: Int,
        maxModelRamMb: Int,
        safetyMarginMb: Int = 512,
    ): PiperRamCheckResult {
        val combinedMb = activeModelRamMb + voiceRamMb
        if (combinedMb > maxModelRamMb) {
            return PiperRamCheckResult.Blocked(
                "Loading this voice ($voiceRamMb MB) plus your loaded AI model ($activeModelRamMb MB) exceeds your RAM cap ($maxModelRamMb MB). Using Android TTS instead."
            )
        }
        val neededAvailableMb = voiceRamMb + safetyMarginMb
        if (availablePhysicalRamMb < neededAvailableMb) {
            return PiperRamCheckResult.Blocked(
                "Not enough free physical RAM for this voice (needs $neededAvailableMb MB incl. safety margin, only $availablePhysicalRamMb MB free). Using Android TTS instead."
            )
        }
        return PiperRamCheckResult.Allowed
    }
}

object PiperSha256Validator {
    private val hex64Regex = Regex("^[0-9a-fA-F]{64}$")

    fun isValidSha256Hex(value: String): Boolean = hex64Regex.matches(value.trim())

    fun matches(expectedHex: String, actualHex: String): Boolean {
        val expected = expectedHex.trim().lowercase(Locale.ROOT)
        val actual = actualHex.trim().lowercase(Locale.ROOT)
        return isValidSha256Hex(expected) && expected == actual
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
