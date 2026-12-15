package com.example

import com.example.attachments.AttachmentKind
import com.example.attachments.VisionImageDecoder
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.ModelDownloadState
import com.example.runtime.ChatTurn
import com.example.runtime.GgufHeaderReader
import com.example.runtime.InferenceConfig
import com.example.runtime.LlamaCppInferenceRuntime
import com.example.runtime.LocalInferenceRuntime
import com.example.runtime.ModelLoadResult
import com.example.runtime.NativeLlamaBridge
import com.example.runtime.NativeTokenCallback
import com.example.runtime.SystemTelemetryReader
import com.example.runtime.ThermalStatusSnapshot
import com.example.runtime.VisionImageInput
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class Phase4VisionMtmdTest {

    @Test
    fun `validateMmprojForMtmd accepts clip projector and rejects part or empty tensors`() {
        val dir = Files.createTempDirectory("mmproj-test").toFile()
        try {
            val validMmproj = File(dir, "mmproj-test.gguf")
            validMmproj.writeBytes(buildMinimalGguf(architecture = "clip", tensorCount = 12L))
            val ok = GgufHeaderReader.validateMmprojForMtmd(validMmproj)
            assertTrue(ok.isSuccess)
            assertEquals("clip", ok.getOrNull()?.architecture)

            val partFile = File(dir, "mmproj-test.gguf.part")
            partFile.writeBytes(buildMinimalGguf(architecture = "clip", tensorCount = 12L))
            assertTrue(GgufHeaderReader.validateMmprojForMtmd(partFile).isFailure)
            assertTrue(GgufHeaderReader.validateMmprojForMtmd(partFile, allowStagingFile = true).isSuccess)

            val zeroTensor = File(dir, "empty.gguf")
            zeroTensor.writeBytes(buildMinimalGguf(architecture = "clip", tensorCount = 0L))
            assertTrue(GgufHeaderReader.validateMmprojForMtmd(zeroTensor).isFailure)

            val noArch = File(dir, "no-arch.gguf")
            noArch.writeBytes(buildMinimalGguf(architecture = null, tensorCount = 4L))
            assertTrue(GgufHeaderReader.validateMmprojForMtmd(noArch).isFailure)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `formatPrompt injects single image marker and strips spoofed markers`() {
        val marker = LocalInferenceRuntime.VISION_IMAGE_MARKER
        val templates = listOf(
            "<|im_start|>user\n{content}<|im_end|>",
            "<start_of_turn>user\n{content}<end_of_turn>",
            "<|start_header_id|>user<|end_header_id|>",
            "<|user|>\n{content}<|end|>",
            "fallback",
        )
        templates.forEach { hint ->
            val prompt = LlamaCppInferenceRuntime.formatPrompt(
                userPrompt = "Describe this $marker photo",
                memories = emptyList(),
                screenContext = null,
                templateHint = hint,
                history = listOf(ChatTurn("old $marker msg", "reply")),
                includeImageMarker = true,
            )
            assertEquals(1, prompt.split(marker).size - 1)
            assertTrue(prompt.contains("$marker\nDescribe this  photo"))

            val textOnly = LlamaCppInferenceRuntime.formatPrompt(
                userPrompt = "No image $marker here",
                memories = emptyList(),
                screenContext = null,
                templateHint = hint,
                history = listOf(ChatTurn("old $marker msg", "reply")),
                includeImageMarker = false,
            )
            assertEquals(0, textOnly.split(marker).size - 1)
        }
    }

    @Test
    fun `runtime routes vision turns through startVisionCompletion and resets on unload`() = runBlocking {
        val dir = Files.createTempDirectory("vision-rt-test").toFile()
        try {
            val modelFile = File(dir, "model.gguf").apply {
                writeBytes(buildMinimalGguf(architecture = "llama", tensorCount = 8L))
            }
            val mmprojFile = File(dir, "mmproj.gguf").apply {
                writeBytes(buildMinimalGguf(architecture = "clip", tensorCount = 8L))
            }
            val bridge = FakeVisionBridge()
            val runtime = LlamaCppInferenceRuntime(FakeTelemetry(), bridge)
            val model = JarvisSampleCatalog.initialModels()
                .first { it.id == JarvisSampleCatalog.MODEL_ID_FAST }
                .copy(
                    downloadState = ModelDownloadState.INSTALLED,
                    localFilePath = modelFile.absolutePath,
                    expectedBytes = modelFile.length(),
                )
            val loaded = runtime.loadModel(model, InferenceConfig())
            assertTrue(loaded is ModelLoadResult.Loaded)
            assertFalse(runtime.isVisionProjectorLoaded())

            val img = VisionImageInput(2, 2, ByteArray(12) { 120 }, "cat.jpg")

            // Without mmproj loaded -> falls back to text startCompletion
            runtime.streamCompletion(
                prompt = "What is this?",
                model = model,
                config = InferenceConfig(),
                injectedMemories = emptyList(),
                screenContext = null,
                visionImage = img,
            ).toList()
            assertEquals(1, bridge.textCalls)
            assertEquals(0, bridge.visionCalls)

            // Attach mmproj -> routes through startVisionCompletion with <__image__> marker
            assertTrue(runtime.loadVisionProjector(mmprojFile.absolutePath, threads = 2).isSuccess)
            assertTrue(runtime.isVisionProjectorLoaded())
            val chunks = runtime.streamCompletion(
                prompt = "Describe this cat",
                model = model,
                config = InferenceConfig(),
                injectedMemories = emptyList(),
                screenContext = null,
                visionImage = img,
            ).toList()
            assertEquals(1, bridge.visionCalls)
            assertTrue(bridge.lastVisionPrompt.contains(LocalInferenceRuntime.VISION_IMAGE_MARKER))
            assertTrue(chunks.any { it.textDelta == "A cat." })

            // Mismatched projector fails cleanly and clears loaded flag
            bridge.acceptMmproj = false
            assertTrue(runtime.loadVisionProjector(mmprojFile.absolutePath, threads = 2).isFailure)
            assertFalse(runtime.isVisionProjectorLoaded())

            // Unload clears everything cleanly
            bridge.acceptMmproj = true
            assertTrue(runtime.loadVisionProjector(mmprojFile.absolutePath, threads = 2).isSuccess)
            runtime.unloadModel()
            assertFalse(runtime.isVisionProjectorLoaded())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `vision decoder sampling and rgb byte conversion stay exact`() {
        assertEquals(1, VisionImageDecoder.computeInSampleSize(800, 600, 768))
        assertEquals(2, VisionImageDecoder.computeInSampleSize(2400, 1200, 768))
        assertEquals(4, VisionImageDecoder.computeInSampleSize(4000, 3000, 768))

        val argb = intArrayOf(
            0xFF112233.toInt(),
            0x80AABBCC.toInt(),
        )
        assertArrayEquals(
            byteArrayOf(0x11, 0x22, 0x33, 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte()),
            VisionImageDecoder.argbPixelsToRgbBytes(argb),
        )
    }

    @Test
    fun `attachment kinds keep honest labels for OCR vs vision`() {
        assertEquals("Reads text in images", AttachmentKind.fromStorage("IMAGE_OCR").displayLabel)
        assertEquals("Sees images", AttachmentKind.fromStorage("IMAGE_VISION").displayLabel)
    }

    private class FakeTelemetry : SystemTelemetryReader {
        override fun readCurrentAvailableRamMb(): Int = 4096
        override fun readFreeStorageBytes(): Long = 10L * 1024L * 1024L * 1024L
        override fun readThermalStatus(): ThermalStatusSnapshot =
            ThermalStatusSnapshot(32f, 0, "Nominal", shouldThrottleInference = false)
    }

    private class FakeVisionBridge : NativeLlamaBridge {
        var acceptMmproj = true
        var textCalls = 0
        var visionCalls = 0
        var lastVisionPrompt = ""
        private var projectorLoaded = false

        override fun isNativeLibraryLoaded(): Boolean = true
        override fun loadErrorReason(): String? = null
        override fun loadModel(modelPath: String, nCtx: Int, nThreads: Int, nBatch: Int, kvQuant: String, useMmap: Boolean): Long = 42L
        override fun startCompletion(handle: Long, prompt: String, maxTokens: Int, callback: NativeTokenCallback): Int {
            textCalls++
            callback.onTokenBytes("Text".toByteArray(), true)
            return 0
        }
        override fun requestCancel(handle: Long) {}
        override fun unloadModel(handle: Long) { projectorLoaded = false }
        override fun readChatTemplate(handle: Long): String? = "<|im_start|>"
        override fun loadVisionProjector(handle: Long, mmprojPath: String, nThreads: Int): Boolean {
            projectorLoaded = acceptMmproj
            return acceptMmproj
        }
        override fun unloadVisionProjector(handle: Long) { projectorLoaded = false }
        override fun hasVisionProjector(handle: Long): Boolean = projectorLoaded
        override fun startVisionCompletion(
            handle: Long,
            prompt: String,
            rgbBytes: ByteArray,
            width: Int,
            height: Int,
            maxTokens: Int,
            callback: NativeTokenCallback,
        ): Int {
            visionCalls++
            lastVisionPrompt = prompt
            callback.onTokenBytes("A cat.".toByteArray(), true)
            return 0
        }
    }

    private fun buildMinimalGguf(architecture: String?, tensorCount: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        fun writeIntLE(v: Int) = data.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeLongLE(v: Long) = data.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun writeStr(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            writeLongLE(bytes.size.toLong())
            data.write(bytes)
        }

        writeIntLE(0x46554747) // GGUF
        writeIntLE(3) // version
        writeLongLE(tensorCount)
        writeLongLE(if (architecture != null) 1L else 0L)
        if (architecture != null) {
            writeStr("general.architecture")
            writeIntLE(8) // GGUF_TYPE_STRING
            writeStr(architecture)
        }
        return out.toByteArray()
    }
}
