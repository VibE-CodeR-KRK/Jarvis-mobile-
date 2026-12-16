package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Debug
import com.example.online.OnlineUrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Runtime contract for speaking with an optional Piper VITS voice.
 * Implementations load native resources ONLY inside [speakOnceAndRelease] and release them
 * in a `finally` block so zero voice RAM is held while idle.
 */
interface PiperTtsEngine {
    fun isRuntimeBundled(): Boolean
    suspend fun speakOnceAndRelease(
        voiceDir: File,
        spec: PiperVoiceSpec,
        text: String,
        speedPercent: Int = 100,
    ): PiperSpeakResult
}

sealed interface PiperSpeakResult {
    data class Spoken(val measuredPeakRamMb: Int) : PiperSpeakResult
    data class FallbackToSystemTts(val reason: String) : PiperSpeakResult
}

object PiperVoiceStatusLabels {
    const val RUNTIME_NOT_BUNDLED_LABEL =
        "Optional downloads keep the base APK small. The sherpa-onnx AAR (Apache-2.0) is not bundled in this build, so Android TTS stays active as the fallback."
    const val RUNTIME_BUNDLED_LABEL =
        "sherpa-onnx runtime detected (Apache-2.0). Voices load only while speaking and are released immediately afterwards."
    const val RUNTIME_NOT_BUNDLED_FALLBACK_REASON =
        "Optional sherpa-onnx runtime AAR is not bundled in this APK — using Android TTS."
}

/**
 * Reflectively binds to the official `com.k2fsa.sherpa.onnx.OfflineTts` AAR (Apache-2.0)
 * when added to `app/libs/` or built via GitHub Actions. Falls back cleanly to Android's
 * built-in `TextToSpeech` when the optional AAR is not bundled in the base APK.
 */
class ReflectiveSherpaOnnxTtsEngine : PiperTtsEngine {

    override fun isRuntimeBundled(): Boolean = runCatching {
        Class.forName("com.k2fsa.sherpa.onnx.OfflineTts")
        true
    }.getOrDefault(false)

    override suspend fun speakOnceAndRelease(
        voiceDir: File,
        spec: PiperVoiceSpec,
        text: String,
        speedPercent: Int,
    ): PiperSpeakResult = withContext(Dispatchers.IO) {
        if (!isRuntimeBundled()) {
            return@withContext PiperSpeakResult.FallbackToSystemTts(
                PiperVoiceStatusLabels.RUNTIME_NOT_BUNDLED_FALLBACK_REASON
            )
        }
        val modelFile = File(voiceDir, spec.modelFileName)
        val tokensFile = File(voiceDir, "tokens.txt")
        if (!modelFile.exists() || !tokensFile.exists()) {
            return@withContext PiperSpeakResult.FallbackToSystemTts(
                "Voice files for ${spec.displayName} are missing (expected extracted .onnx + tokens.txt) — using Android TTS."
            )
        }

        val beforeBytes = measureProcessHeapBytes()
        var ttsInstance: Any? = null
        var audioTrack: AudioTrack? = null
        try {
            val vitsConfigClass = Class.forName("com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig")
            val modelConfigClass = Class.forName("com.k2fsa.sherpa.onnx.OfflineTtsModelConfig")
            val ttsConfigClass = Class.forName("com.k2fsa.sherpa.onnx.OfflineTtsConfig")
            val offlineTtsClass = Class.forName("com.k2fsa.sherpa.onnx.OfflineTts")

            val clampedPercent = PiperVoiceSpeedMath.clampPercent(speedPercent)
            val speedFactor = PiperVoiceSpeedMath.percentToSpeedFactor(clampedPercent)
            val lengthScale = PiperVoiceSpeedMath.percentToLengthScale(clampedPercent)

            val dataDirPath = File(voiceDir, "espeak-ng-data").takeIf { it.isDirectory }?.absolutePath.orEmpty()
            val vitsCfg = vitsConfigClass.getDeclaredConstructor().newInstance()
            setField(vitsCfg, "model", modelFile.absolutePath)
            setField(vitsCfg, "tokens", tokensFile.absolutePath)
            setField(vitsCfg, "dataDir", dataDirPath)
            runCatching { setField(vitsCfg, "lengthScale", lengthScale) }

            val modelCfg = modelConfigClass.getDeclaredConstructor().newInstance()
            setField(modelCfg, "vits", vitsCfg)
            setField(modelCfg, "numThreads", 2)

            val ttsCfg = ttsConfigClass.getDeclaredConstructor().newInstance()
            setField(ttsCfg, "model", modelCfg)

            ttsInstance = offlineTtsClass
                .getConstructor(android.content.res.AssetManager::class.java, ttsConfigClass)
                .newInstance(null, ttsCfg)

            val afterLoadBytes = measureProcessHeapBytes()
            val generateMethod = offlineTtsClass.getMethod(
                "generate",
                String::class.java,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
            )
            val generated = generateMethod.invoke(ttsInstance, text, 0, speedFactor)
                ?: return@withContext PiperSpeakResult.FallbackToSystemTts("Piper returned empty audio — using Android TTS.")

            val samples = generated.javaClass.getMethod("getSamples").invoke(generated) as? FloatArray
                ?: return@withContext PiperSpeakResult.FallbackToSystemTts("Could not read Piper audio samples — using Android TTS.")
            val sampleRate = (generated.javaClass.getMethod("getSampleRate").invoke(generated) as? Int) ?: 22050
            val peakBytes = max(afterLoadBytes, measureProcessHeapBytes())
            val deltaMb = ((peakBytes - beforeBytes).coerceAtLeast(0L) / (1024L * 1024L)).toInt()

            if (samples.isNotEmpty()) {
                val pcm16 = ShortArray(samples.size) { i ->
                    (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
                }
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormatBuilderCompatHelper.build(sampleRate)
                    )
                    .setBufferSizeInBytes(max(minBuf, pcm16.size * 2))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                audioTrack.write(pcm16, 0, pcm16.size)
                audioTrack.play()
                val durationMs = ((samples.size.toLong() * 1000L) / sampleRate.coerceAtLeast(1)) + 150L
                kotlinx.coroutines.delay(durationMs)
            }
            PiperSpeakResult.Spoken(measuredPeakRamMb = deltaMb)
        } catch (t: Throwable) {
            PiperSpeakResult.FallbackToSystemTts(
                "Could not run Piper voice (${t.message ?: "runtime error"}) — using Android TTS."
            )
        } finally {
            runCatching { audioTrack?.stop() }
            runCatching { audioTrack?.release() }
            // Always release native sherpa-onnx memory immediately after speaking.
            runCatching { ttsInstance?.javaClass?.getMethod("release")?.invoke(ttsInstance) }
        }
    }

    private fun setField(target: Any, name: String, value: Any) {
        val setterName = "set" + name.replaceFirstChar { it.uppercaseChar() }
        val setter = target.javaClass.methods.firstOrNull { it.name == setterName && it.parameterCount == 1 }
        if (setter != null) {
            setter.invoke(target, value)
            return
        }
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        field.set(target, value)
    }

    private fun measureProcessHeapBytes(): Long {
        val rt = Runtime.getRuntime()
        val javaHeap = rt.totalMemory() - rt.freeMemory()
        val nativeHeap = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrDefault(0L)
        return javaHeap + nativeHeap
    }
}

private object AudioFormatBuilderCompatHelper {
    fun build(sampleRate: Int): AudioFormat = AudioFormat.Builder()
        .setSampleRate(sampleRate)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .build()
}

/**
 * Manages optional Piper voice packs inside app-private `filesDir/voices/`.
 * Enforces HTTPS-only downloads, mandatory SHA-256 verification, physical-RAM safety checks,
 * real size/RAM measurement, and delete/cleanup controls.
 */
class PiperVoiceManager(
    private val voicesRootDirProvider: () -> File,
    private val engine: PiperTtsEngine = ReflectiveSherpaOnnxTtsEngine(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(60L, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor { chain ->
            if (!chain.request().url.isHttps) {
                throw IOException("Blocked non-HTTPS voice download redirect.")
            }
            chain.proceed(chain.request())
        }
        .build(),
) {
    constructor(
        context: Context,
        engine: PiperTtsEngine = ReflectiveSherpaOnnxTtsEngine(),
    ) : this(
        voicesRootDirProvider = { File(context.applicationContext.filesDir, "voices") },
        engine = engine,
    )

    private val voicesRootDir: File
        get() = voicesRootDirProvider().apply { if (!exists()) mkdirs() }

    private val _voices = MutableStateFlow(reconcileDiskState(PiperVoiceCatalog.defaultVoices()))
    val voices: StateFlow<List<PiperVoiceSpec>> = _voices.asStateFlow()

    val isSherpaRuntimeBundled: Boolean
        get() = engine.isRuntimeBundled()

    fun refreshFromDisk() {
        _voices.update { reconcileDiskState(it) }
    }

    fun getVoiceDir(voiceId: String): File {
        val safeId = voiceId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(voicesRootDir, safeId)
        if (!target.canonicalPath.startsWith(voicesRootDir.canonicalPath + File.separator)) {
            throw SecurityException("Blocked invalid voice storage path.")
        }
        return target
    }

    suspend fun downloadVoice(
        voiceId: String,
        expectedSha256Input: String,
        offlineOnly: Boolean,
        allowThisDownloadOffline: Boolean,
    ): Result<PiperVoiceSpec> = withContext(Dispatchers.IO) {
        val spec = _voices.value.firstOrNull { it.id == voiceId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown voice pack."))
        if (offlineOnly && !allowThisDownloadOffline) {
            return@withContext Result.failure(
                IllegalStateException("Offline mode is ON. Approve this single download to fetch ${spec.displayName}.")
            )
        }
        if (!OnlineUrlValidator.isValidHttpsUrl(spec.archiveUrl)) {
            return@withContext Result.failure(IllegalArgumentException("Voice download URL must be HTTPS."))
        }
        val shaToVerify = expectedSha256Input.trim().ifBlank { spec.expectedSha256.trim() }
        if (!PiperSha256Validator.isValidSha256Hex(shaToVerify)) {
            return@withContext Result.failure(
                IllegalArgumentException(
                    "A verified 64-character SHA-256 checksum is required before downloading ${spec.displayName}."
                )
            )
        }

        val voiceDir = getVoiceDir(spec.id).apply { if (!exists()) mkdirs() }
        val archiveFile = File(voiceDir, "${spec.id}.tar.bz2")
        val partialFile = File(voiceDir, "${spec.id}.tar.bz2.part")
        updateVoice(spec.id) {
            it.copy(
                downloadState = PiperVoiceDownloadState.DOWNLOADING,
                downloadProgress = 0f,
                errorMessage = null,
            )
        }

        try {
            val req = Request.Builder().url(spec.archiveUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Server returned HTTP ${resp.code}.")
                }
                val body = resp.body ?: throw IOException("Empty download response.")
                val totalExpected = body.contentLength()
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L

                body.byteStream().use { input ->
                    partialFile.outputStream().buffered().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            if (written + read > MAX_VOICE_ARCHIVE_BYTES) {
                                throw IOException("Voice archive exceeded safety size limit (200 MB).")
                            }
                            out.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            written += read
                            if (totalExpected > 0L) {
                                val pct = (written.toFloat() / totalExpected.toFloat()).coerceIn(0f, 1f)
                                updateVoice(spec.id) { it.copy(downloadProgress = pct) }
                            }
                        }
                        out.flush()
                    }
                }

                updateVoice(spec.id) { it.copy(downloadState = PiperVoiceDownloadState.VERIFYING_SHA256) }
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!PiperSha256Validator.matches(shaToVerify, actualHex)) {
                    partialFile.delete()
                    throw SecurityException("SHA-256 mismatch! File was deleted to keep your phone safe.")
                }

                if (archiveFile.exists()) archiveFile.delete()
                if (!partialFile.renameTo(archiveFile)) {
                    partialFile.copyTo(archiveFile, overwrite = true)
                    partialFile.delete()
                }
                val finalSize = archiveFile.length()
                val updated = updateAndGet(spec.id) {
                    it.copy(
                        expectedSha256 = shaToVerify.lowercase(),
                        downloadState = PiperVoiceDownloadState.INSTALLED,
                        downloadProgress = 1f,
                        measuredSizeBytes = finalSize,
                        errorMessage = null,
                    )
                }
                Result.success(updated ?: spec)
            }
        } catch (t: Throwable) {
            partialFile.delete()
            updateVoice(spec.id) {
                it.copy(
                    downloadState = PiperVoiceDownloadState.FAILED,
                    downloadProgress = 0f,
                    errorMessage = t.message ?: "Download failed.",
                )
            }
            Result.failure(t)
        }
    }

    suspend fun deleteVoice(voiceId: String): Boolean = withContext(Dispatchers.IO) {
        val dir = getVoiceDir(voiceId)
        val deleted = if (dir.exists()) dir.deleteRecursively() else true
        updateVoice(voiceId) {
            it.copy(
                downloadState = PiperVoiceDownloadState.NOT_INSTALLED,
                downloadProgress = 0f,
                measuredSizeBytes = 0L,
                measuredPeakRamMb = null,
                errorMessage = null,
            )
        }
        deleted
    }

    suspend fun speakWithRamCheckAndRelease(
        voiceId: String,
        text: String,
        activeModelRamMb: Int,
        availablePhysicalRamMb: Int,
        maxModelRamMb: Int,
        speedPercent: Int = 100,
    ): PiperSpeakResult {
        val spec = _voices.value.firstOrNull { it.id == voiceId }
            ?: return PiperSpeakResult.FallbackToSystemTts("Selected Piper voice not found — using Android TTS.")
        if (!spec.isInstalled) {
            return PiperSpeakResult.FallbackToSystemTts("${spec.displayName} is not downloaded — using Android TTS.")
        }
        val ramCheck = PiperVoiceCatalog.checkPhysicalRamForVoice(
            voiceRamMb = spec.estimatedRamMb,
            activeModelRamMb = activeModelRamMb,
            availablePhysicalRamMb = availablePhysicalRamMb,
            maxModelRamMb = maxModelRamMb,
        )
        if (ramCheck is PiperRamCheckResult.Blocked) {
            return PiperSpeakResult.FallbackToSystemTts(ramCheck.reason)
        }
        val result = engine.speakOnceAndRelease(
            getVoiceDir(spec.id),
            spec,
            text,
            PiperVoiceSpeedMath.clampPercent(speedPercent),
        )
        if (result is PiperSpeakResult.Spoken) {
            updateVoice(spec.id) { it.copy(measuredPeakRamMb = result.measuredPeakRamMb) }
        }
        return result
    }

    private fun reconcileDiskState(list: List<PiperVoiceSpec>): List<PiperVoiceSpec> = list.map { spec ->
        val dir = runCatching { getVoiceDir(spec.id) }.getOrNull()
        val sizeBytes = dir?.takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        if (sizeBytes > 0L) {
            spec.copy(
                downloadState = PiperVoiceDownloadState.INSTALLED,
                downloadProgress = 1f,
                measuredSizeBytes = sizeBytes,
            )
        } else {
            spec
        }
    }

    private fun updateVoice(voiceId: String, transform: (PiperVoiceSpec) -> PiperVoiceSpec) {
        _voices.update { list -> list.map { if (it.id == voiceId) transform(it) else it } }
    }

    private fun updateAndGet(voiceId: String, transform: (PiperVoiceSpec) -> PiperVoiceSpec): PiperVoiceSpec? {
        var result: PiperVoiceSpec? = null
        _voices.update { list ->
            list.map {
                if (it.id == voiceId) {
                    transform(it).also { u -> result = u }
                } else {
                    it
                }
            }
        }
        return result
    }

    companion object {
        const val MAX_VOICE_ARCHIVE_BYTES = 200L * 1024L * 1024L
    }
}

object PiperVoiceSpeedMath {
    const val MIN_PERCENT = 50
    const val MAX_PERCENT = 200

    fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)

    fun percentToSpeedFactor(percent: Int): Float = clampPercent(percent) / 100f

    fun percentToLengthScale(percent: Int): Float = 100f / clampPercent(percent)
}
