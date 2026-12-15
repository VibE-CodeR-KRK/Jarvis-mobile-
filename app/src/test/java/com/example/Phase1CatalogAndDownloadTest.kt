package com.example

import com.example.data.download.DownloadOutcome
import com.example.data.download.ResumableModelDownloader
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.ModelDownloadState
import com.example.ui.screens.formatModelSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

class Phase1CatalogAndDownloadTest {

    private val giB = 1_073_741_824L

    @Test
    fun `curated catalog defines Fast Gemma 3 1B Balanced Smart with license notices`() {
        val curated = JarvisSampleCatalog.curatedModels()
        assertEquals(
            listOf(
                JarvisSampleCatalog.MODEL_ID_FAST,
                JarvisSampleCatalog.MODEL_ID_GEMMA_3_1B,
                JarvisSampleCatalog.MODEL_ID_BALANCED,
                JarvisSampleCatalog.MODEL_ID_SMART,
            ),
            curated.map { it.id },
        )
        assertEquals(
            listOf("Fast", "Gemma 3 1B", "Balanced", "Smart"),
            curated.map { JarvisSampleCatalog.friendlyNameFor(it) },
        )

        val fast = curated[0]
        val gemma3 = curated[1]
        val balanced = curated[2]
        val smart = curated[3]

        assertNull(JarvisSampleCatalog.licenseRestrictionFor(fast))
        assertNull(JarvisSampleCatalog.licenseRestrictionFor(balanced))

        assertEquals(
            "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/61333bac858461ec0c309b7baafdc408d7d2c381/gemma-3-1b-it-Q4_K_M.gguf",
            gemma3.downloadUrl,
        )
        assertEquals("8ccc5cd1f1b3602548715ae25a66ed73fd5dc68a210412eea643eb20eb75a135", gemma3.expectedSha256)
        assertEquals(806_058_240L, gemma3.expectedBytes)
        assertEquals("gemma3", gemma3.architecture)
        assertEquals("Gemma Terms of Use", gemma3.license)
        val gemmaRestriction = JarvisSampleCatalog.licenseRestrictionFor(gemma3)
        assertNotNull(gemmaRestriction)
        assertTrue(gemmaRestriction!!.contains("Gemma Terms of Use", ignoreCase = true))

        val smartRestriction = JarvisSampleCatalog.licenseRestrictionFor(smart)
        assertNotNull(smartRestriction)
        assertTrue(smartRestriction!!.contains("non-commercial", ignoreCase = true))
    }

    @Test
    fun `recommendOneModel picks Balanced when it fits, Fast when tighter, and null when nothing fits`() {
        val models = JarvisSampleCatalog.initialModels()

        // Plenty of physical RAM and storage -> prefers Balanced
        val spacious = JarvisSampleCatalog.recommendOneModel(
            models = models,
            availablePhysicalRamGb = 4.6f,
            maxModelRamMb = 3800,
            freeStorageBytes = 10L * giB,
        )
        assertEquals(JarvisSampleCatalog.MODEL_ID_BALANCED, spacious?.id)

        // Tight physical RAM (2.0 GB free - 0.75 GB margin = 1.25 GB usable -> Balanced 1.45 GB disabled, Fast 0.90 GB fits)
        val tightRam = JarvisSampleCatalog.recommendOneModel(
            models = models,
            availablePhysicalRamGb = 2.0f,
            maxModelRamMb = 3800,
            freeStorageBytes = 10L * giB,
        )
        assertEquals(JarvisSampleCatalog.MODEL_ID_FAST, tightRam?.id)

        // Tight storage (1.7 GB free -> Balanced needs ~2.04 GB incl. 1 GiB margin, Fast needs ~1.46 GB)
        val tightStorage = JarvisSampleCatalog.recommendOneModel(
            models = models,
            availablePhysicalRamGb = 4.6f,
            maxModelRamMb = 3800,
            freeStorageBytes = (1.7 * giB).toLong(),
        )
        assertEquals(JarvisSampleCatalog.MODEL_ID_FAST, tightStorage?.id)

        // Neither fits (very low storage)
        val tooSmallStorage = JarvisSampleCatalog.recommendOneModel(
            models = models,
            availablePhysicalRamGb = 4.6f,
            maxModelRamMb = 3800,
            freeStorageBytes = giB,
        )
        assertNull(tooSmallStorage)
    }

    @Test
    fun `evaluateFit disables models exceeding RAM cap, free RAM, or storage with plain reasons`() {
        val models = JarvisSampleCatalog.initialModels()
        val fast = models.first { it.id == JarvisSampleCatalog.MODEL_ID_FAST }
        val balanced = models.first { it.id == JarvisSampleCatalog.MODEL_ID_BALANCED }
        val qwen7b = models.first { it.id == "qwen25-7b-q4km" }

        // Exceeds RAM cap
        val overCap = JarvisSampleCatalog.evaluateFit(
            model = qwen7b,
            availablePhysicalRamGb = 6.0f,
            maxModelRamMb = 3800,
            freeStorageBytes = 20L * giB,
        )
        assertFalse(overCap.fits)
        assertTrue(overCap.reason!!.contains("safety limit", ignoreCase = true))

        // Exceeds current free physical RAM
        val lowRam = JarvisSampleCatalog.evaluateFit(
            model = balanced,
            availablePhysicalRamGb = 1.9f,
            maxModelRamMb = 3800,
            freeStorageBytes = 10L * giB,
        )
        assertFalse(lowRam.fits)
        assertTrue(lowRam.reason!!.contains("free memory", ignoreCase = true))

        // Exceeds free storage (1 GiB margin)
        val lowStorage = JarvisSampleCatalog.evaluateFit(
            model = fast,
            availablePhysicalRamGb = 4.0f,
            maxModelRamMb = 3800,
            freeStorageBytes = 1_200_000_000L,
        )
        assertFalse(lowStorage.fits)
        assertTrue(lowStorage.reason!!.contains("free storage", ignoreCase = true))

        // Already installed skips storage check
        val installedLowStorage = JarvisSampleCatalog.evaluateFit(
            model = fast.copy(
                downloadState = ModelDownloadState.INSTALLED,
                localFilePath = "/tmp/fast.gguf",
            ),
            availablePhysicalRamGb = 4.0f,
            maxModelRamMb = 3800,
            freeStorageBytes = 100_000_000L,
        )
        assertTrue(installedLowStorage.fits)

        // Plain language check: no n_ctx or GGUF jargon in disable reasons
        listOf(overCap.reason, lowRam.reason, lowStorage.reason).forEach { reason ->
            assertFalse(reason!!.contains("n_ctx", ignoreCase = true))
            assertFalse(reason.contains("gguf", ignoreCase = true))
        }
    }

    @Test
    fun `formatModelSize displays MB under 1 GB and GB at or above 1 GB`() {
        assertEquals("468 MB", formatModelSize(491_400_032L, 0.46f))
        assertEquals("1.0 GB", formatModelSize(1_117_320_736L, 1.04f))
        assertEquals("2.0 GB", formatModelSize(2_104_932_768L, 1.96f))
    }

    @Test
    fun `cancelled download preserves partial bytes and cleanly resumes to verified file`() = runBlocking {
        val tempDir = Files.createTempDirectory("dl-cancel-resume").toFile()
        val header = GgufHeaderReaderTest.buildSyntheticGguf()
        val payload = ByteArray(128 * 1024) { idx ->
            if (idx < header.size) header[idx] else ((idx * 17) and 0xFF).toByte()
        }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }
        val server = CancelResumeRangeServer(payload, chunkDelayMs = 35L).apply { start() }
        try {
            val downloader = ResumableModelDownloader(allowLoopbackHttpForTesting = true)
            val part = File(tempDir, "fast.part")
            val dest = File(tempDir, "fast.gguf")
            var cancelled = false

            val firstAttempt = launch {
                try {
                    downloader.downloadAndVerify(
                        url = "http://127.0.0.1:${server.port}/fast.gguf",
                        partialFile = part,
                        destinationFile = dest,
                        expectedSha256 = expectedSha,
                        expectedBytesHint = payload.size.toLong(),
                        requireGgufMagic = true,
                        onProgress = { _, _ -> },
                    )
                } catch (_: CancellationException) {
                    cancelled = true
                }
            }
            delay(140L)
            firstAttempt.cancel()
            firstAttempt.join()

            assertTrue("Expected first download attempt to cancel cooperatively", cancelled)
            assertFalse("Destination file must not exist after cancel", dest.exists())
            val savedPartialBytes = part.length()
            assertTrue("Partial file must remain on disk with >0 bytes for resume", savedPartialBytes in 1L until payload.size.toLong())

            // Resume with no delay and confirm Range header continues from savedPartialBytes
            server.chunkDelayMs = 0L
            val resumed = downloader.downloadAndVerify(
                url = "http://127.0.0.1:${server.port}/fast.gguf",
                partialFile = part,
                destinationFile = dest,
                expectedSha256 = expectedSha,
                expectedBytesHint = payload.size.toLong(),
                requireGgufMagic = true,
                onProgress = { _, _ -> },
            )
            assertTrue("Expected resumed download to verify cleanly", resumed is DownloadOutcome.Verified)
            assertEquals("bytes=$savedPartialBytes-", server.lastRangeHeader)
            assertTrue(dest.exists())
            assertFalse(part.exists())
            assertEquals(payload.size.toLong(), dest.length())
            assertEquals(expectedSha, (resumed as DownloadOutcome.Verified).sha256Hex)
        } finally {
            server.stop()
            tempDir.deleteRecursively()
        }
    }
}

private class CancelResumeRangeServer(
    private val payload: ByteArray,
    @Volatile var chunkDelayMs: Long = 0L,
) {
    private val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(true)
    val port: Int get() = serverSocket.localPort

    @Volatile
    var lastRangeHeader: String? = null

    private val thread = Thread {
        while (running.get()) {
            val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
            Thread {
                socket.use { s ->
                    runCatching {
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        var rangeVal: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                rangeVal = line.substringAfter(":").trim()
                            }
                        }
                        lastRangeHeader = rangeVal

                        val offset = rangeVal
                            ?.removePrefix("bytes=")
                            ?.substringBefore("-")
                            ?.toIntOrNull()
                            ?.coerceIn(0, payload.size)
                            ?: 0
                        val out = s.getOutputStream()
                        val remaining = payload.size - offset
                        if (rangeVal != null && offset > 0) {
                            out.write(
                                (
                                    "HTTP/1.1 206 Partial Content\r\n" +
                                        "Content-Length: $remaining\r\n" +
                                        "Content-Range: bytes $offset-${payload.size - 1}/${payload.size}\r\n" +
                                        "Connection: close\r\n\r\n"
                                    ).toByteArray()
                            )
                        } else {
                            out.write(
                                (
                                    "HTTP/1.1 200 OK\r\n" +
                                        "Content-Length: ${payload.size}\r\n" +
                                        "Connection: close\r\n\r\n"
                                    ).toByteArray()
                            )
                        }
                        var cursor = offset
                        while (cursor < payload.size) {
                            val step = minOf(4096, payload.size - cursor)
                            out.write(payload, cursor, step)
                            out.flush()
                            cursor += step
                            val d = chunkDelayMs
                            if (d > 0L) Thread.sleep(d)
                        }
                    }
                }
            }.apply { isDaemon = true }.start()
        }
    }.apply { isDaemon = true }

    fun start() = thread.start()
    fun stop() {
        running.set(false)
        runCatching { serverSocket.close() }
    }
}
