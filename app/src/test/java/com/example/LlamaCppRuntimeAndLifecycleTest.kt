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
            val firstTokenCollected = kotlinx.coroutines.CompletableDeferred<Unit>()
            bridge.delayPerTokenMs = 80L
            bridge.scriptedBytePieces = List(40) { "tok ".toByteArray() }
            val job = launch {
                runtime.streamCompletion(
                    prompt = "Long stream",
                    model = model,
                    config = InferenceConfig(),
                    injectedMemories = emptyList(),
                    screenContext = null,
                ).collect { chunk ->
                    if (chunk.textDelta.isNotEmpty() && !firstTokenCollected.isCompleted) {
                        firstTokenCollected.complete(Unit)
                    }
                }
            }
            firstTokenCollected.await()
            job.cancel()
            job.join()
            assertTrue(bridge.cancelEverRequested.get())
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

    @Test
    fun `h3 updatePolicy repeated ticks do not prevent idle unload and changing timeout resets timer`() = runTest {
        val tempDir = Files.createTempDirectory("llama-h3-test").toFile()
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
            val manager = RuntimeManager(
                llamaRuntime = runtime,
                telemetryProvider = telemetry,
                memoryPressureObserver = MemoryPressureObserver(),
                idleDelayMillis = { minutes -> minutes * 15L },
            )

            assertTrue(manager.loadModel(model, InferenceConfig()) is ModelLoadResult.Loaded)
            // Repeated ticks with the same autoUnloadMinutes (10 -> 150ms) must NOT postpone unload
            repeat(7) {
                Thread.sleep(40L)
                manager.updatePolicy(autoUnloadMinutes = 10, config = InferenceConfig())
            }
            assertNull("Expected idle unload despite repeated updatePolicy ticks", manager.activeModel.value)
            assertTrue(bridge.unloaded.get())

            // Changing timeout while idle resets timer cleanly (disabling with 0 keeps model loaded)
            bridge.unloaded.set(false)
            assertTrue(manager.loadModel(model, InferenceConfig()) is ModelLoadResult.Loaded)
            manager.updatePolicy(autoUnloadMinutes = 0, config = InferenceConfig())
            Thread.sleep(220L)
            assertEquals(model.id, manager.activeModel.value?.id)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `m2 failed model switch unloads previous model and leaves activeModel null`() = runTest {
        val tempDir = Files.createTempDirectory("llama-m2-test").toFile()
        try {
            val ggufFile = File(tempDir, "model.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val modelA = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )
            val modelB = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-3b-q4km" },
                ggufFile,
            )
            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true)
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val manager = RuntimeManager(runtime, telemetry, MemoryPressureObserver())

            assertTrue(manager.loadModel(modelA, InferenceConfig()) is ModelLoadResult.Loaded)
            assertEquals(modelA.id, manager.activeModel.value?.id)

            bridge.scriptedLoadHandle = 0L
            val switchRes = manager.loadModel(modelB, InferenceConfig())
            assertTrue(switchRes is ModelLoadResult.LoadError)
            assertTrue("Expected old model to be unloaded before loading replacement", bridge.unloaded.get())
            assertNull("Expected activeModel to be null after failed switch", manager.activeModel.value)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `unloadActiveModel preempts running decode cancels and joins generation job and avoids stale cancel`() = runTest {
        val tempDir = Files.createTempDirectory("llama-unload-join-test").toFile()
        try {
            val ggufFile = File(tempDir, "model.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val model = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )
            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true).apply {
                delayPerTokenMs = 60L
                scriptedBytePieces = List(40) { "tok ".toByteArray() }
            }
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val manager = RuntimeManager(runtime, telemetry, MemoryPressureObserver())

            assertTrue(manager.loadModel(model, InferenceConfig()) is ModelLoadResult.Loaded)
            var genFinished = false
            val genJob = launch {
                try {
                    manager.streamCompletion("Long", emptyList(), null).collect { }
                } finally {
                    genFinished = true
                }
            }
            manager.registerGenerationJob(genJob)
            // Wait until native completion actually starts
            var waited = 0
            while (bridge.startCompletionCalls == 0 && waited < 100) {
                delay(10L)
                waited++
            }
            assertTrue("Expected streamCompletion to enter native startCompletion", bridge.startCompletionCalls > 0)

            manager.unloadActiveModel("Manual unload")
            assertTrue("Expected unloadActiveModel to join active generation job", genFinished)
            assertTrue("Expected cancel before unload", bridge.cancelEverRequested.get())
            assertTrue("Expected native unload called", bridge.unloaded.get())
            assertNull(manager.activeModel.value)
            assertFalse(manager.isGenerating.value)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `runtime manager defers config updates during generation and guards against stale completion`() = runTest {
        val tempDir = Files.createTempDirectory("llama-gen-guard-test").toFile()
        try {
            val ggufFile = File(tempDir, "model.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val model = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )
            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true)
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val manager = RuntimeManager(runtime, telemetry, MemoryPressureObserver())
            assertTrue(manager.loadModel(model, InferenceConfig(maxOutputTokens = 128)) is ModelLoadResult.Loaded)

            // Pause stream #1 mid-flight, update policy, and ensure stale expectedJob cancellation does not stop stream #2
            val firstStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseFirst = kotlinx.coroutines.CompletableDeferred<Unit>()
            bridge.onBeforeFirstToken = {
                firstStarted.complete(Unit)
                kotlinx.coroutines.runBlocking { releaseFirst.await() }
            }
            val job1 = launch {
                manager.streamCompletion("First", emptyList(), null).collect { }
            }
            manager.registerGenerationJob(job1)
            firstStarted.await()
            assertTrue(manager.isGenerating.value)

            // Update policy mid-generation: must be deferred until generation completes
            manager.updatePolicy(autoUnloadMinutes = 10, config = InferenceConfig(maxOutputTokens = 64))

            // Start a mock newer job registration and ensure cancelling stale job1 is ignored
            val fakeNewJob = launch { delay(500L) }
            manager.registerGenerationJob(fakeNewJob)
            manager.cancelGeneration(expectedJob = job1)
            assertTrue("Expected newer registered job to remain active", fakeNewJob.isActive)
            fakeNewJob.cancel()

            releaseFirst.complete(Unit)
            job1.join()
            assertFalse(manager.isGenerating.value)
            assertEquals(128, bridge.lastMaxTokens)

            // Next generation picks up the deferred config (64)
            bridge.onBeforeFirstToken = null
            manager.streamCompletion("Second", emptyList(), null).toList()
            assertEquals(64, bridge.lastMaxTokens)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `streamCompletion cancelled before native start does not invoke startCompletion or leak cancel`() = runTest {
        val tempDir = Files.createTempDirectory("llama-prestart-cancel-test").toFile()
        try {
            val ggufFile = File(tempDir, "model.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val model = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )
            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true)
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            assertTrue(runtime.loadModel(model, InferenceConfig()) is ModelLoadResult.Loaded)

            // Cancel a queued stream immediately using an undispatched/cancelled flow collector
            val job1 = launch {
                runtime.streamCompletion("Queued", model, InferenceConfig(), emptyList(), null).collect { }
            }
            job1.cancel()
            job1.join()

            // Wait briefly for any queued executor task to settle
            delay(40L)
            assertFalse("Pre-start cancelled stream must not leak cancel onto handle", bridge.cancelRequested.get())

            bridge.scriptedBytePieces = listOf("ok".toByteArray())
            val chunks = runtime.streamCompletion("Next", model, InferenceConfig(), emptyList(), null).toList()
            assertEquals("ok", chunks.joinToString("") { it.textDelta })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `cancelGeneration joins expected job before returning`() = runTest {
        val tempDir = Files.createTempDirectory("llama-cancel-join-test").toFile()
        try {
            val ggufFile = File(tempDir, "model.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val model = createInstalledSpec(
                JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" },
                ggufFile,
            )
            val telemetry = FakeSystemTelemetryReader(availableRamMb = 4500)
            val bridge = FakeNativeLlamaBridge(nativeLoaded = true).apply {
                delayPerTokenMs = 60L
                scriptedBytePieces = List(20) { "x".toByteArray() }
            }
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val manager = RuntimeManager(runtime, telemetry, MemoryPressureObserver())
            assertTrue(manager.loadModel(model, InferenceConfig()) is ModelLoadResult.Loaded)

            var cleanedUp = false
            val job = launch {
                try {
                    manager.streamCompletion("Slow", emptyList(), null).collect { }
                } finally {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        delay(40L)
                        cleanedUp = true
                    }
                }
            }
            manager.registerGenerationJob(job)
            var waited = 0
            while (bridge.startCompletionCalls == 0 && waited < 100) {
                delay(10L)
                waited++
            }
            manager.cancelGeneration(expectedJob = job)
            assertTrue("Expected cancelGeneration to join job cleanup", cleanedUp)
            assertFalse(manager.isGenerating.value)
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
    val cancelEverRequested = AtomicBoolean(false)
    val unloaded = AtomicBoolean(false)
    @Volatile
    var startCompletionCalls: Int = 0
    @Volatile
    var lastMaxTokens: Int = 0
    var onBeforeFirstToken: (() -> Unit)? = null
    var scriptedBytePieces: List<ByteArray> = listOf("ok".toByteArray())
    var delayPerTokenMs: Long = 0L
    var scriptedReturnCode: Int = 0
    var scriptedLoadHandle: Long = 42L

    override fun isNativeLibraryLoaded(): Boolean = nativeLoaded
    override fun loadErrorReason(): String? = if (nativeLoaded) null else "Fake missing .so"

    override fun loadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        kvQuant: String,
        useMmap: Boolean,
    ): Long = if (nativeLoaded) scriptedLoadHandle else 0L

    override fun readChatTemplate(handle: Long): String = "<|im_start|>{{prompt}}<|im_end|>"

    override fun startCompletion(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        callback: NativeTokenCallback,
    ): Int {
        startCompletionCalls++
        lastMaxTokens = maxTokens
        if (scriptedReturnCode != 0) return scriptedReturnCode
        if (cancelRequested.compareAndSet(true, false)) return -4
        onBeforeFirstToken?.invoke()
        for ((idx, piece) in scriptedBytePieces.withIndex()) {
            if (cancelRequested.compareAndSet(true, false)) return -4
            if (delayPerTokenMs > 0L) Thread.sleep(delayPerTokenMs)
            if (cancelRequested.compareAndSet(true, false)) return -4
            callback.onTokenBytes(piece, idx == 0)
        }
        return 0
    }

    override fun requestCancel(handle: Long) {
        cancelEverRequested.set(true)
        cancelRequested.set(true)
    }

    override fun unloadModel(handle: Long) {
        unloaded.set(true)
    }
}
