package com.example.data.download

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed class DownloadOutcome {
    data class Verified(
        val finalFile: File,
        val sha256Hex: String,
        val totalBytes: Long,
    ) : DownloadOutcome()

    data class Failed(val reason: String) : DownloadOutcome()
    data object Cancelled : DownloadOutcome()
}

class ResumableModelDownloader(
    private val allowLoopbackHttpForTesting: Boolean = false,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            if (!allowLoopbackHttpForTesting && !req.isHttps) {
                throw IOException("Blocked non-HTTPS request or redirect: ${req.url.scheme}")
            }
            chain.proceed(req)
        }
        .build(),
) {

    suspend fun downloadAndVerify(
        url: String,
        partialFile: File,
        destinationFile: File,
        expectedSha256: String,
        expectedBytesHint: Long = 0L,
        requireGgufMagic: Boolean = true,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): DownloadOutcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val parsedUrl = url.trim().toHttpUrlOrNull()
            ?: return@withContext DownloadOutcome.Failed("Malformed download URL.")
        val isAllowedLoopback = allowLoopbackHttpForTesting &&
            parsedUrl.scheme == "http" &&
            (parsedUrl.host == "127.0.0.1" || parsedUrl.host == "localhost")
        if (parsedUrl.scheme != "https" && !isAllowedLoopback) {
            return@withContext DownloadOutcome.Failed("Blocked non-HTTPS download URL.")
        }
        val normalizedExpectedSha = expectedSha256.trim().lowercase()
        if (normalizedExpectedSha.length != 64 || !normalizedExpectedSha.all { it in '0'..'9' || it in 'a'..'f' }) {
            return@withContext DownloadOutcome.Failed("Valid 64-character SHA-256 checksum is required before download.")
        }

        partialFile.parentFile?.mkdirs()
        destinationFile.parentFile?.mkdirs()

        val existingLength = if (partialFile.exists()) partialFile.length() else 0L
        val requestBuilder = Request.Builder().url(parsedUrl)
        if (existingLength > 0L) {
            requestBuilder.header("Range", "bytes=$existingLength-")
        }

        val call = httpClient.newCall(requestBuilder.build())
        val cancelRegistration = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }
        try {
            call.execute().use { response ->
                val isResumed = response.code == 206
                if (response.code == 416 && existingLength > 0L) {
                    return@withContext finalizeAndVerify(
                        partialFile = partialFile,
                        destinationFile = destinationFile,
                        expectedSha256 = normalizedExpectedSha,
                        expectedBytesHint = expectedBytesHint,
                        requireGgufMagic = requireGgufMagic,
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext DownloadOutcome.Failed("HTTP ${response.code}: ${response.message}")
                }

                val body = response.body ?: return@withContext DownloadOutcome.Failed("Empty response body.")
                val contentLength = body.contentLength().coerceAtLeast(0L)
                val baseOffset = if (isResumed) existingLength else 0L
                val totalBytes = when {
                    isResumed && contentLength > 0L -> baseOffset + contentLength
                    contentLength > 0L -> contentLength
                    else -> expectedBytesHint
                }

                var currentBytes = baseOffset
                val append = isResumed
                if (!append && partialFile.exists()) {
                    partialFile.delete()
                }

                body.byteStream().use { input ->
                    FileOutputStream(partialFile, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastReportMs = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            currentBytes += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 250L) {
                                lastReportMs = now
                                onProgress(currentBytes, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(currentBytes, totalBytes.coerceAtLeast(currentBytes))
            }

            finalizeAndVerify(
                partialFile = partialFile,
                destinationFile = destinationFile,
                expectedSha256 = normalizedExpectedSha,
                expectedBytesHint = expectedBytesHint,
                requireGgufMagic = requireGgufMagic,
            )
        } catch (ce: kotlinx.coroutines.CancellationException) {
            call.cancel()
            throw ce
        } catch (ioe: IOException) {
            currentCoroutineContext().ensureActive()
            DownloadOutcome.Failed(ioe.message ?: "Network I/O error during download.")
        } finally {
            cancelRegistration?.dispose()
        }
    }

    private suspend fun finalizeAndVerify(
        partialFile: File,
        destinationFile: File,
        expectedSha256: String,
        expectedBytesHint: Long,
        requireGgufMagic: Boolean,
    ): DownloadOutcome {
        if (!partialFile.exists() || partialFile.length() == 0L) {
            return DownloadOutcome.Failed("Downloaded file is empty.")
        }
        if (expectedBytesHint > 0L && partialFile.length() != expectedBytesHint) {
            partialFile.delete()
            return DownloadOutcome.Failed(
                "File size mismatch: expected $expectedBytesHint bytes, got ${partialFile.length()} bytes."
            )
        }
        if (requireGgufMagic) {
            if (!hasValidGgufMagic(partialFile)) {
                partialFile.delete()
                return DownloadOutcome.Failed("Invalid GGUF header magic (expected 'GGUF'). File rejected.")
            }
            val ggufCheck = com.example.runtime.GgufHeaderReader.validateForLlamaCpp(
                file = partialFile,
                allowStagingFile = true,
            )
            if (ggufCheck.isFailure) {
                partialFile.delete()
                val reason = ggufCheck.exceptionOrNull()?.message ?: "Incompatible or invalid GGUF metadata."
                return DownloadOutcome.Failed("Invalid GGUF model: $reason")
            }
        }
        val actualSha = computeSha256(partialFile)
        if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
            partialFile.delete()
            return DownloadOutcome.Failed(
                "SHA-256 mismatch: expected ${expectedSha256.take(12)}..., got ${actualSha.take(12)}..."
            )
        }
        if (destinationFile.exists()) {
            destinationFile.delete()
        }
        val renamed = partialFile.renameTo(destinationFile)
        if (!renamed) {
            partialFile.copyTo(destinationFile, overwrite = true)
            partialFile.delete()
        }
        return DownloadOutcome.Verified(
            finalFile = destinationFile,
            sha256Hex = actualSha,
            totalBytes = destinationFile.length(),
        )
    }

    companion object {
        suspend fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun hasValidGgufMagic(file: File): Boolean {
            if (!file.exists() || file.length() < 4L) return false
            return FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                val read = input.read(magic)
                read == 4 &&
                    magic[0] == 'G'.code.toByte() &&
                    magic[1] == 'G'.code.toByte() &&
                    magic[2] == 'U'.code.toByte() &&
                    magic[3] == 'F'.code.toByte()
            }
        }
    }
}
