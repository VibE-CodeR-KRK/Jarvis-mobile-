package com.example

import com.example.voice.PiperRamCheckResult
import com.example.voice.PiperSha256Validator
import com.example.voice.PiperSpeakResult
import com.example.voice.PiperTtsEngine
import com.example.voice.PiperVoiceCatalog
import com.example.voice.PiperVoiceManager
import com.example.voice.PiperVoiceSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Step4PiperVoiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun catalog_usesOfficialHttpsSherpaUrlsAndNoInventedHashes() {
        val voices = PiperVoiceCatalog.defaultVoices()
        assertTrue(voices.size >= 3)
        for (v in voices) {
            assertTrue(v.archiveUrl.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"))
            assertTrue(v.archiveUrl.endsWith(".tar.bz2"))
            assertEquals("", v.expectedSha256)
            assertFalse(v.hasPinnedSha256)
            assertTrue(v.estimatedSizeMb > 0)
            assertTrue(v.estimatedRamMb > 0)
        }
    }

    @Test
    fun ramCheck_enforcesPhysicalRamCapAndSafetyMargin() {
        assertTrue(
            PiperVoiceCatalog.checkPhysicalRamForVoice(
                voiceRamMb = 180,
                activeModelRamMb = 1800,
                availablePhysicalRamMb = 2500,
                maxModelRamMb = 4096,
                safetyMarginMb = 512,
            ) is PiperRamCheckResult.Allowed
        )

        val overCap = PiperVoiceCatalog.checkPhysicalRamForVoice(
            voiceRamMb = 250,
            activeModelRamMb = 3900,
            availablePhysicalRamMb = 2000,
            maxModelRamMb = 4096,
        )
        assertTrue(overCap is PiperRamCheckResult.Blocked)
        assertTrue((overCap as PiperRamCheckResult.Blocked).reason.contains("RAM cap", ignoreCase = true))

        val lowFree = PiperVoiceCatalog.checkPhysicalRamForVoice(
            voiceRamMb = 210,
            activeModelRamMb = 1000,
            availablePhysicalRamMb = 600,
            maxModelRamMb = 4096,
            safetyMarginMb = 512,
        )
        assertTrue(lowFree is PiperRamCheckResult.Blocked)
        assertTrue((lowFree as PiperRamCheckResult.Blocked).reason.contains("safety margin", ignoreCase = true))
    }

    @Test
    fun sha256Validator_checksFormatAndMatchesDigest() {
        val payload = "palm-piper-voice-test".toByteArray(Charsets.UTF_8)
        val digest = PiperSha256Validator.sha256Hex(payload)
        assertEquals(64, digest.length)
        assertTrue(PiperSha256Validator.isValidSha256Hex(digest))
        assertTrue(PiperSha256Validator.matches(digest.uppercase(), digest))
        assertFalse(PiperSha256Validator.matches("0".repeat(64), digest))
        assertFalse(PiperSha256Validator.isValidSha256Hex("not-a-hash"))
    }

    @Test
    fun voiceManager_rejectsOfflineWithoutApprovalAndMissingSha256() = runBlocking {
        val root = tempFolder.newFolder("voices")
        val manager = PiperVoiceManager(voicesRootDirProvider = { root })
        val id = PiperVoiceCatalog.defaultVoices().first().id

        val offlineBlocked = manager.downloadVoice(
            voiceId = id,
            expectedSha256Input = "a".repeat(64),
            offlineOnly = true,
            allowThisDownloadOffline = false,
        )
        assertTrue(offlineBlocked.isFailure)
        assertTrue(offlineBlocked.exceptionOrNull()!!.message!!.contains("Offline mode", ignoreCase = true))

        val missingHash = manager.downloadVoice(
            voiceId = id,
            expectedSha256Input = "",
            offlineOnly = false,
            allowThisDownloadOffline = true,
        )
        assertTrue(missingHash.isFailure)
        assertTrue(missingHash.exceptionOrNull()!!.message!!.contains("SHA-256", ignoreCase = true))
    }

    @Test
    fun speakWithRamCheckAndRelease_fallsBackOrInvokesEngineAndRecordsRam() = runBlocking {
        val root = tempFolder.newFolder("voices_speak")
        val id = PiperVoiceCatalog.defaultVoices().first().id
        var invokeCount = 0
        val fakeEngine = object : PiperTtsEngine {
            override fun isRuntimeBundled(): Boolean = true
            override suspend fun speakOnceAndRelease(
                voiceDir: File,
                spec: PiperVoiceSpec,
                text: String,
                speedPercent: Int,
            ): PiperSpeakResult {
                invokeCount++
                return PiperSpeakResult.Spoken(measuredPeakRamMb = 142)
            }
        }

        // Not installed -> falls back to system TTS without invoking engine.
        val notInstalledMgr = PiperVoiceManager(voicesRootDirProvider = { root }, engine = fakeEngine)
        val missingRes = notInstalledMgr.speakWithRamCheckAndRelease(
            voiceId = id,
            text = "Hello",
            activeModelRamMb = 1000,
            availablePhysicalRamMb = 3000,
            maxModelRamMb = 4096,
        )
        assertTrue(missingRes is PiperSpeakResult.FallbackToSystemTts)
        assertEquals(0, invokeCount)

        // Create installed voice marker file on disk.
        val voiceDir = File(root, id).apply { mkdirs() }
        File(voiceDir, "voice.bin").writeBytes(byteArrayOf(1, 2, 3, 4))
        val installedMgr = PiperVoiceManager(voicesRootDirProvider = { root }, engine = fakeEngine)

        // RAM blocked -> falls back cleanly.
        val ramBlocked = installedMgr.speakWithRamCheckAndRelease(
            voiceId = id,
            text = "Hello",
            activeModelRamMb = 3950,
            availablePhysicalRamMb = 2500,
            maxModelRamMb = 4096,
        )
        assertTrue(ramBlocked is PiperSpeakResult.FallbackToSystemTts)
        assertEquals(0, invokeCount)

        // Safe RAM -> invokes engine and records measured RAM.
        val spoken = installedMgr.speakWithRamCheckAndRelease(
            voiceId = id,
            text = "Hello",
            activeModelRamMb = 1000,
            availablePhysicalRamMb = 3000,
            maxModelRamMb = 4096,
        )
        assertTrue(spoken is PiperSpeakResult.Spoken)
        assertEquals(142, (spoken as PiperSpeakResult.Spoken).measuredPeakRamMb)
        assertEquals(1, invokeCount)
        assertEquals(142, installedMgr.voices.value.first { it.id == id }.measuredPeakRamMb)

        // Delete removes voice directory and resets state.
        assertTrue(installedMgr.deleteVoice(id))
        assertFalse(installedMgr.voices.value.first { it.id == id }.isInstalled)
    }
}
