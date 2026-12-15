package com.example

import com.example.online.OnlineApiClient
import com.example.online.OnlineApiConfig
import com.example.online.OnlineConnectivityChecker
import com.example.online.OnlineImageOutcome
import com.example.online.OnlineImageStorage
import com.example.online.OnlineJsonCodec
import com.example.online.ParsedImageResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

class Step3ImageGenerationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakePngBytes(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    )

    private fun fakeJpegBytes(): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01,
    )

    private fun fakeWebpBytes(): ByteArray = byteArrayOf(
        'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
        0x24, 0x00, 0x00, 0x00,
        'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(),
    )

    @Test
    fun encodeImageRequest_escapesPromptAndSetsDefaults() {
        val raw = OnlineJsonCodec.encodeImageRequest(
            model = "gpt-image-1",
            prompt = "A \"minimalist\" sunset\nover Mumbai",
            size = "1024x1024",
        )
        val parsed = OnlineJsonCodec.parse(raw) as Map<*, *>
        assertEquals("gpt-image-1", parsed["model"])
        assertEquals("A \"minimalist\" sunset\nover Mumbai", parsed["prompt"])
        assertEquals(1L, parsed["n"])
        assertEquals("1024x1024", parsed["size"])
    }

    @Test
    fun parseImageGenerationResponse_handlesBase64HttpsUrlBlocksHttpAndErrors() {
        val png = fakePngBytes()
        val b64 = Base64.getEncoder().encodeToString(png)
        val b64Resp = """{"data":[{"b64_json":"$b64","revised_prompt":"Clean sunset"}]}"""
        val parsedB64 = OnlineApiClient.parseImageGenerationResponse(b64Resp)
        assertTrue(parsedB64 is ParsedImageResponse.Base64Bytes)
        parsedB64 as ParsedImageResponse.Base64Bytes
        assertArrayEquals(png, parsedB64.bytes)
        assertEquals("Clean sunset", parsedB64.revisedPrompt)

        val urlResp = """{"data":[{"url":"https://cdn.example.com/out.png"}]}"""
        val parsedUrl = OnlineApiClient.parseImageGenerationResponse(urlResp)
        assertTrue(parsedUrl is ParsedImageResponse.RemoteHttpsUrl)
        assertEquals("https://cdn.example.com/out.png", (parsedUrl as ParsedImageResponse.RemoteHttpsUrl).url)

        val httpResp = """{"data":[{"url":"http://insecure.example.com/out.png"}]}"""
        assertTrue(OnlineApiClient.parseImageGenerationResponse(httpResp) is ParsedImageResponse.Error)

        val errResp = """{"error":{"message":"Safety blocked"}}"""
        assertEquals("Safety blocked", (OnlineApiClient.parseImageGenerationResponse(errResp) as ParsedImageResponse.Error).reason)

        assertTrue(OnlineApiClient.parseImageGenerationResponse("""{"data":[]}""") is ParsedImageResponse.Error)
    }

    @Test
    fun detectImageFormat_validatesMagicBytes() {
        assertEquals("image/png" to "png", OnlineApiClient.detectImageFormat(fakePngBytes()))
        assertEquals("image/jpeg" to "jpg", OnlineApiClient.detectImageFormat(fakeJpegBytes()))
        assertEquals("image/webp" to "webp", OnlineApiClient.detectImageFormat(fakeWebpBytes()))
        assertNull(OnlineApiClient.detectImageFormat("not an image at all".toByteArray()))
        assertNull(OnlineApiClient.detectImageFormat(byteArrayOf(0x89.toByte(), 0x50)))
    }

    @Test
    fun saveImageBytesToDir_savesInsideAttachmentsAndBlocksTraversalOrGarbage() {
        val dir = tempFolder.newFolder("attachments")
        val png = fakePngBytes()
        val (savedFile, displayName) = OnlineImageStorage.saveImageBytesToDir(
            attachmentsDir = dir,
            imageBytes = png,
            shortId = "../../etc/passwd!",
        )
        assertTrue(savedFile.exists())
        assertTrue(savedFile.canonicalPath.startsWith(dir.canonicalPath + File.separator))
        assertTrue(displayName.endsWith(".png"))
        assertArrayEquals(png, savedFile.readBytes())

        var failedGarbage = false
        try {
            OnlineImageStorage.saveImageBytesToDir(dir, "<html>bad</html>".toByteArray(), shortId = "g1")
        } catch (_: IllegalArgumentException) {
            failedGarbage = true
        }
        assertTrue(failedGarbage)

        var failedEmpty = false
        try {
            OnlineImageStorage.saveImageBytesToDir(dir, ByteArray(0), shortId = "e1")
        } catch (_: IllegalArgumentException) {
            failedEmpty = true
        }
        assertTrue(failedEmpty)
    }

    @Test
    fun generateImage_offlineReturnsClearNoLocalImageModelMessage() = runBlocking {
        val client = OnlineApiClient(connectivityChecker = OnlineConnectivityChecker { false })
        val outcome = client.generateImage(
            config = OnlineApiConfig(enabled = true, hasApiKey = true),
            apiKey = "sk-test",
            prompt = "A calm lake at dawn",
        )
        assertTrue(outcome is OnlineImageOutcome.Offline)
        val msg = (outcome as OnlineImageOutcome.Offline).reason
        assertNotNull(msg)
        assertTrue(msg.contains("never runs image models on the phone", ignoreCase = true))
    }

    @Test
    fun decodeBase64OrNull_handlesWhitespacePaddingAndRejectsInvalidInput() {
        val sample = "PALM image test!".toByteArray(Charsets.UTF_8)
        val encoded = Base64.getEncoder().encodeToString(sample)
        val withNewlines = encoded.chunked(8).joinToString("\n ")
        assertArrayEquals(sample, OnlineApiClient.decodeBase64OrNull(withNewlines))

        val oneByte = byteArrayOf(0x42)
        assertArrayEquals(oneByte, OnlineApiClient.decodeBase64OrNull(Base64.getEncoder().encodeToString(oneByte)))

        val twoBytes = byteArrayOf(0x42, 0x43)
        assertArrayEquals(twoBytes, OnlineApiClient.decodeBase64OrNull(Base64.getEncoder().encodeToString(twoBytes)))

        assertNull(OnlineApiClient.decodeBase64OrNull(""))
        assertNull(OnlineApiClient.decodeBase64OrNull("abc"))
        assertNull(OnlineApiClient.decodeBase64OrNull("!!!!"))
        assertNull(OnlineApiClient.decodeBase64OrNull("AA=A"))
    }
}
