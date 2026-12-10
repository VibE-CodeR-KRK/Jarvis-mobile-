package com.example

import android.content.ComponentCallbacks2
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.runtime.InferenceConfig
import com.example.runtime.LlamaCppInferenceRuntime
import com.example.runtime.MemoryPressureObserver
import com.example.runtime.ModelLoadResult
import com.example.runtime.NativeLlamaBridge
import com.example.runtime.NativeTokenCallback
import com.example.runtime.RuntimeManager
import com.example.runtime.SystemTelemetryReader
import com.example.runtime.ThermalStatusSnapshot
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class LlamaCppRuntimeAndLifecycleTest {

    private fun createInstalledSpec(
        base: LocalModelSpec,
        ggufFile: File,
    ): LocalModelSpec = base.copy(
        downloadState = ModelDownloadState.INSTALLED,
        localFilePath = ggufFile.absolutePath,
        expectedSha256 = "0".repeat(64),
        expectedBytes = ggufFile.length(),
        downloadedBytes = ggufFile.length(),
    )

    @Test
    fun `rejects incompatible litert model uninstalled model insufficient ram and missing native library`() = runTest {
        val tempDir = Files.createTempDirectory("llama-runtime-test").toFile()
        try {
            val ggufFile = File(tempDir, "qwen15.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val catalog = JarvisSampleCatalog.initialModels()
            val liteRtTask = catalog.first { it.id == "gemma2-2b-it-int4" }
            val uninstalled = catalog.first { it.id == "qwen25-1.5b-q4km" }
            val installed15b = createInstalledSpec(uninstalled, ggufFile)
            val installed7b = createInstalledSpec(catalog.first { it.id == "qwen25-7b-q4km" }, ggufFile)

            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = false)
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)

            assertTrue(runtime.loadModel(liteRtTask, InferenceConfig()) is ModelLoadResult.IncompatibleRuntime)
            assertTrue(runtime.loadModel(uninstalled, InferenceConfig()) is ModelLoadResult.NotInstalled)
            assertTrue(runtime.loadModel(installed7b, InferenceConfig(maxModelRamMb = 3800)) is ModelLoadResult.InsufficientRam)

            // Low physical RAM headroom (only 1600 MB free with 600 MB safety margin < 1484 MB needed)
            telemetry.availableRamMb = 1600
            assertTrue(runtime.loadModel(installed15b, InferenceConfig()) is ModelLoadResult.InsufficientRam)

            // Restore RAM, native library still missing
            telemetry.availableRamMb = 4500
            assertTrue(runtime.loadModel(installed15b, InferenceConfig()) is ModelLoadResult.NativeUnavailable)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `loads gguf streams utf8 multi-byte tokens cleanly and supports cancellation`() = runTest {
        val tempDir = Files.createTempDirectory("llama-stream-test").toFile()
        try {
            val ggufFile = File(tempDir, "qwen15.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val model = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )

            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true)
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)

            val loadRes = runtime.loadModel(model, InferenceConfig())
            assertTrue(loadRes is ModelLoadResult.Loaded)
            assertEquals("qwen2", (loadRes as ModelLoadResult.Loaded).architecture)

            // Stream tokens including a split 4-byte UTF-8 emoji sequence (F0 9F 9A 80) across two callbacks
            bridge.scriptedBytePieces = listOf(
                "Hello ".toByteArray(),
                byteArrayOf(0xF0.toByte(), 0x9F.toByte()),
                byteArrayOf(0x9A.toByte(), 0x80.toByte()),
                " Mi10T".toByteArray(),
            )
            val chunks = runtime.streamCompletion(
                prompt = "Status",
                model = model,
                config = InferenceConfig(),
                injectedMemories = emptyList(),
                screenContext = null,
            ).toList()

            val fullText = chunks.joinToString("") { it.textDelta }
            assertEquals("Hello 🚀 Mi10T", fullText)
            assertFalse(fullText.contains("\uFFFD"))
            assertTrue(chunks.last().isFinished)

            // Cancellation check on long generation
            bridge.delayPerTokenMs = 80L
            bridge.scriptedBytePieces = List(40) { "tok ".toByteArray() }
            val job = launch {
                runtime.streamCompletion(
                    prompt = "Long stream",
                    model = model,
                    config = InferenceConfig(),
                    injectedMemories = emptyList(),
                    screenContext = null,
                ).collect { }
            }
            delay(100L)
            job.cancel()
            job.join()
            assertTrue(bridge.cancelRequested.get())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `runtime manager unloads active model on critical memory pressure`() = runTest {
        val tempDir = Files.createTempDirectory("llama-manager-test").toFile()
        try {
            val ggufFile = File(tempDir, "qwen15.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val model = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )
            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true)
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val pressureObserver = MemoryPressureObserver()
            val manager = RuntimeManager(runtime, telemetry, pressureObserver)

            val res = manager.loadModel(model, InferenceConfig())
            assertTrue(res is ModelLoadResult.Loaded)
            assertEquals(model.id, manager.activeModel.value?.id)

            // Non-critical UI_HIDDEN must NOT unload the active model
            pressureObserver.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            delay(50L)
            assertEquals(model.id, manager.activeModel.value?.id)

            // Subscribe first so SharedFlow emission isn't missed, then trigger RUNNING_CRITICAL
            val notice = coroutineScope {
                val noticeDeferred = async { manager.runtimeNotices.first() }
                kotlinx.coroutines.yield()
                pressureObserver.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                noticeDeferred.await()
            }
            assertTrue(notice.contains("memory pressure"))
            assertNull(manager.activeModel.value)
            assertTrue(bridge.unloaded.get())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `formatPrompt injects memories and only explicit visible screen context`() {
        val memory = com.example.data.local.MemoryFactEntity(
            id = "m1",
            category = "FACT",
            keyLabel = "Device",
            content = "Xiaomi Mi 10T",
            sourceConversationId = null,
            createdAt = 1L,
            isPinned = true,
        )
        val idleScreen = JarvisSampleCatalog.initialEmptyScreenCapture()
        val explicitScreen = idleScreen.copy(
            sourceApp = "Settings",
            summary = "Battery saver disabled",
            isExplicitVisibleSession = true,
        )

        val withoutScreen = LlamaCppInferenceRuntime.formatPrompt(
            userPrompt = "Summarize",
            memories = listOf(memory),
            screenContext = idleScreen,
            templateHint = "<|im_start|>user\n{{prompt}}<|im_end|>",
        )
        assertTrue(withoutScreen.contains("<|im_start|>system"))
        assertTrue(withoutScreen.contains("Xiaomi Mi 10T"))
        assertFalse(withoutScreen.contains("No frame captured"))

        val withScreen = LlamaCppInferenceRuntime.formatPrompt(
            userPrompt = "Summarize",
            memories = listOf(memory),
            screenContext = explicitScreen,
            templateHint = "<|im_start|>user\n{{prompt}}<|im_end|>",
        )
        assertTrue(withScreen.contains("Battery saver disabled"))
    }

    @Test
    fun `thermal severe status throttles inference and accessibility filters protected packages`() = runTest {
        val tempDir = Files.createTempDirectory("llama-thermal-test").toFile()
        try {
            val ggufFile = File(tempDir, "qwen15.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val model = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )
            val telemetry = FakeSystemTelemetryReader(
                availableRamMb = 4500,
                thermal = ThermalStatusSnapshot(44.5f, 3, "Severe — Throttle Decode", shouldThrottleInference = true),
            )
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true)
            bridge.scriptedBytePieces = listOf("a".toByteArray(), "b".toByteArray())
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            assertTrue(runtime.loadModel(model, InferenceConfig()) is ModelLoadResult.Loaded)

            val startMs = System.currentTimeMillis()
            val chunks = runtime.streamCompletion("Hi", model, InferenceConfig(), emptyList(), null).toList()
            val elapsed = System.currentTimeMillis() - startMs
            assertTrue("Expected thermal pacing >= 100ms, got ${elapsed}ms", elapsed >= 100L)
            assertEquals("ab", chunks.joinToString("") { it.textDelta })

            assertTrue(com.example.agent.JarvisAccessibilityService.isProtectedPackage("com.android.systemui"))
            assertTrue(com.example.agent.JarvisAccessibilityService.isProtectedPackage("com.android.permissioncontroller"))
            assertTrue(com.example.agent.JarvisAccessibilityService.isProtectedPackage("com.miui.securitycenter"))
            assertTrue(com.example.agent.JarvisAccessibilityService.isProtectedPackage("com.lbe.security.miui"))
            assertTrue(com.example.agent.JarvisAccessibilityService.isProtectedPackage("com.miui.packageinstaller"))
            assertFalse(com.example.agent.JarvisAccessibilityService.isProtectedPackage("com.example.notes"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects partial file loading size mismatch and reports prompt overflow code`() = runTest {
        val tempDir = Files.createTempDirectory("llama-part-test").toFile()
        try {
            val partFile = File(tempDir, "incomplete.gguf.part").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val validFile = File(tempDir, "valid.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val base = JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" }
            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true)
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)

            val partResult = runtime.loadModel(createInstalledSpec(base, partFile), InferenceConfig())
            assertTrue(partResult is ModelLoadResult.NotInstalled)

            val sizeMismatch = runtime.loadModel(
                createInstalledSpec(base, validFile).copy(expectedBytes = validFile.length() + 512L),
                InferenceConfig(),
            )
            assertTrue(sizeMismatch is ModelLoadResult.LoadError)
            assertTrue((sizeMismatch as ModelLoadResult.LoadError).reason.contains("Incomplete GGUF file on disk"))

            val loaded = runtime.loadModel(createInstalledSpec(base, validFile), InferenceConfig())
            assertTrue(loaded is ModelLoadResult.Loaded)

            bridge.scriptedReturnCode = -5
            val err = runCatching {
                runtime.streamCompletion(
                    prompt = "Too huge prompt",
                    model = createInstalledSpec(base, validFile),
                    config = InferenceConfig(),
                    injectedMemories = emptyList(),
                    screenContext = null,
                ).toList()
            }.exceptionOrNull()
            assertTrue(err != null && err.message?.contains("n_ctx") == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

private class FakeSystemTelemetryReader(
    var availableRamMb: Int,
    var freeStorageBytes: Long = 20L * 1024L * 1024L * 1024L,
    var thermal: ThermalStatusSnapshot = ThermalStatusSnapshot(34.0f, 0, "Nominal", false),
) : SystemTelemetryReader {
    override fun readCurrentAvailableRamMb(): Int = availableRamMb
    override fun readFreeStorageBytes(): Long = freeStorageBytes
    override fun readThermalStatus(): ThermalStatusSnapshot = thermal
}

private class FakeNativeLlamaBridge(
    private val nativeLoaded: Boolean,
) : NativeLlamaBridge {
    val cancelRequested = AtomicBoolean(false)
    val unloaded = AtomicBoolean(false)
    var scriptedBytePieces: List<ByteArray> = listOf("ok".toByteArray())
    var delayPerTokenMs: Long = 0L
    var scriptedReturnCode: Int = 0

    override fun isNativeLibraryLoaded(): Boolean = nativeLoaded
    override fun loadErrorReason(): String? = if (nativeLoaded) null else "Fake missing .so"

    override fun loadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        kvQuant: String,
        useMmap: Boolean,
    ): Long = if (nativeLoaded) 42L else 0L

    override fun readChatTemplate(handle: Long): String = "<|im_start|>{{prompt}}<|im_end|>"

    override fun startCompletion(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        callback: NativeTokenCallback,
    ): Int {
        if (scriptedReturnCode != 0) return scriptedReturnCode
        cancelRequested.set(false)
        for ((idx, piece) in scriptedBytePieces.withIndex()) {
            if (cancelRequested.get()) return -4
            if (delayPerTokenMs > 0L) Thread.sleep(delayPerTokenMs)
            if (cancelRequested.get()) return -4
            callback.onTokenBytes(piece, idx == 0)
        }
        return 0
    }

    override fun requestCancel(handle: Long) {
        cancelRequested.set(true)
    }

    override fun unloadModel(handle: Long) {
        unloaded.set(true)
    }
}
