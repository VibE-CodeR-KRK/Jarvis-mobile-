package com.example

import com.example.data.download.DownloadOutcome
import com.example.data.download.ResumableModelDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.atomic.AtomicInteger

class ResumableModelDownloaderTest {

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sampleGgufPayload(size: Int = 8192): ByteArray {
        val header = GgufHeaderReaderTest.buildSyntheticGguf()
        return ByteArray(size) { idx ->
            if (idx < header.size) header[idx] else ((idx * 31) and 0xFF).toByte()
        }
    }

    @Test
    fun `downloads gguf verifies sha256 and promotes partial file atomically`() = runTest {
        val tempDir = Files.createTempDirectory("dl-full").toFile()
        val payload = sampleGgufPayload()
        val expectedSha = sha256Hex(payload)
        val server = LocalRangeHttpServer(payload)
        server.start()
        try {
            val downloader = ResumableModelDownloader(allowLoopbackHttpForTesting = true)
            val part = File(tempDir, "model.part")
            val dest = File(tempDir, "model.gguf")
            val outcome = downloader.downloadAndVerify(
                url = "http://127.0.0.1:${server.port}/model.gguf",
                partialFile = part,
                destinationFile = dest,
                expectedSha256 = expectedSha,
                expectedBytesHint = payload.size.toLong(),
                requireGgufMagic = true,
                onProgress = { _, _ -> },
            )
            assertTrue(outcome is DownloadOutcome.Verified)
            assertTrue(dest.exists())
            assertFalse(part.exists())
            assertEquals(payload.size.toLong(), dest.length())
            assertEquals(expectedSha, (outcome as DownloadOutcome.Verified).sha256Hex)
        } finally {
            server.stop()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `resumes interrupted partial file with HTTP Range 206 Partial Content`() = runTest {
        val tempDir = Files.createTempDirectory("dl-resume").toFile()
        val payload = sampleGgufPayload(16_384)
        val expectedSha = sha256Hex(payload)
        val server = LocalRangeHttpServer(payload)
        server.start()
        try {
            val part = File(tempDir, "resume.part")
            // Pre-seed first 4096 bytes to simulate an interrupted download
            part.writeBytes(payload.copyOfRange(0, 4096))
            val dest = File(tempDir, "resume.gguf")

            val downloader = ResumableModelDownloader(allowLoopbackHttpForTesting = true)
            val outcome = downloader.downloadAndVerify(
                url = "http://127.0.0.1:${server.port}/resume.gguf",
                partialFile = part,
                destinationFile = dest,
                expectedSha256 = expectedSha,
                expectedBytesHint = payload.size.toLong(),
                requireGgufMagic = true,
                onProgress = { _, _ -> },
            )

            assertTrue(outcome is DownloadOutcome.Verified)
            assertEquals("bytes=4096-", server.lastRangeHeader)
            assertEquals(payload.size.toLong(), dest.length())
        } finally {
            server.stop()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects sha256 mismatch and non gguf magic and cleans corrupt partial file`() = runTest {
        val tempDir = Files.createTempDirectory("dl-reject").toFile()
        val payload = sampleGgufPayload(4096)
        val nonGguf = ByteArray(4096) { 0x55 }
        val serverGoodBytes = LocalRangeHttpServer(payload).apply { start() }
        val serverBadMagic = LocalRangeHttpServer(nonGguf).apply { start() }
        try {
            val downloader = ResumableModelDownloader(allowLoopbackHttpForTesting = true)

            // 1) SHA-256 mismatch
            val part1 = File(tempDir, "badsha.part")
            val dest1 = File(tempDir, "badsha.gguf")
            val mismatch = downloader.downloadAndVerify(
                url = "http://127.0.0.1:${serverGoodBytes.port}/model.gguf",
                partialFile = part1,
                destinationFile = dest1,
                expectedSha256 = "f".repeat(64),
                onProgress = { _, _ -> },
            )
            assertTrue(mismatch is DownloadOutcome.Failed)
            assertTrue((mismatch as DownloadOutcome.Failed).reason.contains("SHA-256 mismatch"))
            assertFalse(part1.exists())
            assertFalse(dest1.exists())

            // 2) Non-GGUF magic even if SHA-256 matches
            val part2 = File(tempDir, "badmagic.part")
            val dest2 = File(tempDir, "badmagic.gguf")
            val badMagic = downloader.downloadAndVerify(
                url = "http://127.0.0.1:${serverBadMagic.port}/fake.gguf",
                partialFile = part2,
                destinationFile = dest2,
                expectedSha256 = sha256Hex(nonGguf),
                requireGgufMagic = true,
                onProgress = { _, _ -> },
            )
            assertTrue(badMagic is DownloadOutcome.Failed)
            assertTrue((badMagic as DownloadOutcome.Failed).reason.contains("GGUF header magic"))
            assertFalse(dest2.exists())

            // 3) Cleartext remote URL blocked
            val cleartext = downloader.downloadAndVerify(
                url = "http://example.com/model.gguf",
                partialFile = File(tempDir, "clear.part"),
                destinationFile = File(tempDir, "clear.gguf"),
                expectedSha256 = "0".repeat(64),
                onProgress = { _, _ -> },
            )
            assertTrue(cleartext is DownloadOutcome.Failed)
            assertTrue((cleartext as DownloadOutcome.Failed).reason.contains("HTTPS"))
        } finally {
            serverGoodBytes.stop()
            serverBadMagic.stop()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `cooperative cancellation aborts transfer and retains partial bytes`() = kotlinx.coroutines.runBlocking {
        val tempDir = Files.createTempDirectory("dl-cancel").toFile()
        val payload = sampleGgufPayload(128 * 1024)
        val server = LocalRangeHttpServer(payload, chunkDelayMs = 40L).apply { start() }
        try {
            val downloader = ResumableModelDownloader(allowLoopbackHttpForTesting = true)
            val part = File(tempDir, "cancel.part")
            val dest = File(tempDir, "cancel.gguf")
            var threwCancel = false

            val job = launch {
                try {
                    downloader.downloadAndVerify(
                        url = "http://127.0.0.1:${server.port}/slow.gguf",
                        partialFile = part,
                        destinationFile = dest,
                        expectedSha256 = sha256Hex(payload),
                        onProgress = { _, _ -> },
                    )
                } catch (_: CancellationException) {
                    threwCancel = true
                }
            }
            delay(150L)
            job.cancel()
            job.join()

            assertTrue(threwCancel)
            assertFalse(dest.exists())
            assertTrue(part.exists() && part.length() > 0L)
        } finally {
            server.stop()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `default downloader blocks loopback http urls unless explicitly enabled for tests`() = runTest {
        val tempDir = Files.createTempDirectory("dl-loopback-block").toFile()
        try {
            val defaultDownloader = ResumableModelDownloader()
            val blockedIp = defaultDownloader.downloadAndVerify(
                url = "http://127.0.0.1:8080/model.gguf",
                partialFile = File(tempDir, "a.part"),
                destinationFile = File(tempDir, "a.gguf"),
                expectedSha256 = "0".repeat(64),
                onProgress = { _, _ -> },
            )
            assertTrue(blockedIp is DownloadOutcome.Failed)
            assertTrue((blockedIp as DownloadOutcome.Failed).reason.contains("HTTPS"))

            val blockedHost = defaultDownloader.downloadAndVerify(
                url = "http://localhost:8080/model.gguf",
                partialFile = File(tempDir, "b.part"),
                destinationFile = File(tempDir, "b.gguf"),
                expectedSha256 = "0".repeat(64),
                onProgress = { _, _ -> },
            )
            assertTrue(blockedHost is DownloadOutcome.Failed)
            assertTrue((blockedHost as DownloadOutcome.Failed).reason.contains("HTTPS"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects expected byte mismatch and unsupported gguf architecture`() = runTest {
        val tempDir = Files.createTempDirectory("dl-strict-gguf").toFile()
        val payload = sampleGgufPayload(4096)
        val unsupportedArchBytes = GgufHeaderReaderTest.buildSyntheticGguf(
            architecture = "unsupported_net",
            tensorCount = 10L,
        )
        val serverValid = LocalRangeHttpServer(payload).apply { start() }
        val serverBadArch = LocalRangeHttpServer(unsupportedArchBytes).apply { start() }
        try {
            val downloader = ResumableModelDownloader(allowLoopbackHttpForTesting = true)

            val sizeMismatch = downloader.downloadAndVerify(
                url = "http://127.0.0.1:${serverValid.port}/model.gguf",
                partialFile = File(tempDir, "size.part"),
                destinationFile = File(tempDir, "size.gguf"),
                expectedSha256 = sha256Hex(payload),
                expectedBytesHint = 2048L,
                requireGgufMagic = true,
                onProgress = { _, _ -> },
            )
            assertTrue(sizeMismatch is DownloadOutcome.Failed)
            assertTrue((sizeMismatch as DownloadOutcome.Failed).reason.contains("size mismatch", ignoreCase = true))

            val badArch = downloader.downloadAndVerify(
                url = "http://127.0.0.1:${serverBadArch.port}/badarch.gguf",
                partialFile = File(tempDir, "arch.part"),
                destinationFile = File(tempDir, "arch.gguf"),
                expectedSha256 = sha256Hex(unsupportedArchBytes),
                expectedBytesHint = unsupportedArchBytes.size.toLong(),
                requireGgufMagic = true,
                onProgress = { _, _ -> },
            )
            assertTrue(badArch is DownloadOutcome.Failed)
            assertTrue((badArch as DownloadOutcome.Failed).reason.contains("Unsupported or missing GGUF general.architecture"))
        } finally {
            serverValid.stop()
            serverBadArch.stop()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects malformed urls cleanly inside downloader without throwing`() = runTest {
        val tempDir = Files.createTempDirectory("dl-malformed-url").toFile()
        try {
            val downloader = ResumableModelDownloader()
            val malformedUrls = listOf("https://[", "https://", "not a url", "ftp://example.com/a.gguf")
            for (badUrl in malformedUrls) {
                val outcome = downloader.downloadAndVerify(
                    url = badUrl,
                    partialFile = File(tempDir, "bad.part"),
                    destinationFile = File(tempDir, "bad.gguf"),
                    expectedSha256 = "a".repeat(64),
                    onProgress = { _, _ -> },
                )
                assertTrue("Expected DownloadOutcome.Failed for '$badUrl'", outcome is DownloadOutcome.Failed)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

private class LocalRangeHttpServer(
    private val payload: ByteArray,
    private val chunkDelayMs: Long = 0L,
) {
    private val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(true)
    val port: Int get() = serverSocket.localPort
    val requestCount = AtomicInteger(0)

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
                        requestCount.incrementAndGet()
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
                            val headers = "HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Length: $remaining\r\n" +
                                "Content-Range: bytes $offset-${payload.size - 1}/${payload.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(headers.toByteArray())
                        } else {
                            val headers = "HTTP/1.1 200 OK\r\n" +
                                "Content-Length: ${payload.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(headers.toByteArray())
                        }

                        var cursor = offset
                        while (cursor < payload.size) {
                            val step = minOf(4096, payload.size - cursor)
                            out.write(payload, cursor, step)
                            out.flush()
                            cursor += step
                            if (chunkDelayMs > 0L) Thread.sleep(chunkDelayMs)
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
