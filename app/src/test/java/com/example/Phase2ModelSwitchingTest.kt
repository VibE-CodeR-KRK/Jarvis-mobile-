package com.example

import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.runtime.ChatTurn
import com.example.runtime.InferenceConfig
import com.example.runtime.LlamaCppInferenceRuntime
import com.example.runtime.MemoryPressureObserver
import com.example.runtime.ModelLoadResult
import com.example.runtime.NativeLlamaBridge
import com.example.runtime.NativeTokenCallback
import com.example.runtime.RuntimeManager
import com.example.runtime.SystemTelemetryReader
import com.example.runtime.ThermalStatusSnapshot
import kotlinx.coroutines.delay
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class Phase2ModelSwitchingTest {

    private fun installed(base: LocalModelSpec, file: File): LocalModelSpec = base.copy(
        downloadState = ModelDownloadState.INSTALLED,
        localFilePath = file.absolutePath,
        expectedSha256 = "0".repeat(64),
        expectedBytes = file.length(),
        downloadedBytes = file.length(),
    )

    @Test
    fun `switchModel stops generation, unloads old model, checks RAM, and restores previous on failure`() = runTest {
        val tempDir = Files.createTempDirectory("phase2-switch-rollback").toFile()
        try {
            val fileA = File(tempDir, "fast.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val fileB = File(tempDir, "smart.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val catalog = JarvisSampleCatalog.initialModels()
            val fast = installed(catalog.first { it.id == JarvisSampleCatalog.MODEL_ID_FAST }, fileA)
            val smart = installed(catalog.first { it.id == JarvisSampleCatalog.MODEL_ID_SMART }, fileB)

            val telemetry = SwitchTelemetryReader(availableRamMb = 4500)
            val bridge = SwitchFakeNativeBridge()
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val manager = RuntimeManager(runtime, telemetry, MemoryPressureObserver())

            // Start on Fast
            assertTrue(manager.loadModel(fast, InferenceConfig()) is ModelLoadResult.Loaded)
            assertEquals(fast.id, manager.activeModel.value?.id)

            // Start long generation, then switch to Smart when Smart does NOT fit in RAM (2.55 GB + 0.75 GB > 2.2 GB free)
            bridge.delayPerTokenMs = 60L
            bridge.scriptedBytePieces = List(40) { "tok ".toByteArray() }
            var genFinished = false
            val genJob = launch {
                try {
                    manager.streamCompletion("Long", emptyList(), null).collect { }
                } finally {
                    genFinished = true
                }
            }
            manager.registerGenerationJob(genJob)
            var waited = 0
            while (bridge.startCalls.get() == 0 && waited < 100) {
                delay(10L)
                waited++
            }
            assertTrue(bridge.startCalls.get() > 0)

            telemetry.availableRamMb = 2200
            val ramFailSwitch = manager.switchModel(smart, InferenceConfig())
            assertTrue("Expected generation job to be stopped and joined before switch", genFinished)
            assertTrue(ramFailSwitch.result is ModelLoadResult.InsufficientRam)
            assertTrue("Expected previous model to be restored", ramFailSwitch.restoredPrevious)
            assertEquals(fast.id, ramFailSwitch.previousModel?.id)
            assertEquals(fast.id, manager.activeModel.value?.id)
            assertTrue(bridge.cancelEverRequested.get())
            assertTrue(bridge.unloadCalls.get() >= 1)

            // Now fail native load handle for Smart specifically, verify Fast is restored again
            telemetry.availableRamMb = 4500
            bridge.failPathSuffix = "smart.gguf"
            val loadErrSwitch = manager.switchModel(smart, InferenceConfig())
            assertTrue(loadErrSwitch.result is ModelLoadResult.LoadError)
            assertTrue(loadErrSwitch.restoredPrevious)
            assertEquals(fast.id, manager.activeModel.value?.id)

            // Fail BOTH Smart load and Fast restore -> activeModel becomes null and restoreError is populated
            bridge.failAllLoads = true
            val totalFail = manager.switchModel(smart, InferenceConfig())
            assertTrue(totalFail.result is ModelLoadResult.LoadError)
            assertFalse(totalFail.restoredPrevious)
            assertTrue(!totalFail.restoreError.isNullOrBlank())
            assertNull(manager.activeModel.value)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `switchModel rejects uninstalled and incompatible models without unloading active model`() = runTest {
        val tempDir = Files.createTempDirectory("phase2-switch-guard").toFile()
        try {
            val fileA = File(tempDir, "fast.gguf").apply {
                writeBytes(GgufHeaderReaderTest.buildSyntheticGguf())
            }
            val catalog = JarvisSampleCatalog.initialModels()
            val fast = installed(catalog.first { it.id == JarvisSampleCatalog.MODEL_ID_FAST }, fileA)
            val uninstalledSmart = catalog.first { it.id == JarvisSampleCatalog.MODEL_ID_SMART }
            val incompatibleTask = catalog.first { it.id == "gemma2-2b-it-int4" }

            val telemetry = SwitchTelemetryReader(availableRamMb = 4500)
            val bridge = SwitchFakeNativeBridge()
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val manager = RuntimeManager(runtime, telemetry, MemoryPressureObserver())

            assertTrue(manager.loadModel(fast, InferenceConfig()) is ModelLoadResult.Loaded)
            val unloadsBefore = bridge.unloadCalls.get()

            val notInstalled = manager.switchModel(uninstalledSmart, InferenceConfig())
            assertTrue(notInstalled.result is ModelLoadResult.NotInstalled)
            assertEquals(fast.id, manager.activeModel.value?.id)
            assertEquals(unloadsBefore, bridge.unloadCalls.get())

            val incompat = manager.switchModel(incompatibleTask, InferenceConfig())
            assertTrue(incompat.result is ModelLoadResult.IncompatibleRuntime)
            assertEquals(fast.id, manager.activeModel.value?.id)
            assertEquals(unloadsBefore, bridge.unloadCalls.get())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `switchModel formats history with the new model's own chat template and trims to its context window`() = runTest {
        val tempDir = Files.createTempDirectory("phase2-switch-template").toFile()
        try {
            val fileQwen = File(tempDir, "qwen.gguf").apply {
                writeBytes(
                    GgufHeaderReaderTest.buildSyntheticGguf(
                        architecture = "qwen2",
                        contextLength = 4096,
                        chatTemplate = "<|im_start|>system\n{{prompt}}<|im_end|>",
                    )
                )
            }
            val fileLlama = File(tempDir, "llama.gguf").apply {
                writeBytes(
                    GgufHeaderReaderTest.buildSyntheticGguf(
                        architecture = "llama",
                        contextLength = 1280,
                        chatTemplate = "<|start_header_id|>user<|end_header_id|>",
                    )
                )
            }
            val catalog = JarvisSampleCatalog.initialModels()
            val modelA = installed(catalog.first { it.id == JarvisSampleCatalog.MODEL_ID_FAST }, fileQwen)
            val modelB = installed(catalog.first { it.id == JarvisSampleCatalog.MODEL_ID_BALANCED }, fileLlama)

            val telemetry = SwitchTelemetryReader(availableRamMb = 4500)
            val bridge = SwitchFakeNativeBridge()
            val runtime = LlamaCppInferenceRuntime(telemetry, bridge)
            val manager = RuntimeManager(runtime, telemetry, MemoryPressureObserver())

            val history = listOf(
                ChatTurn(user = "OLDER_TURN_1 " + "x".repeat(400), assistant = "OLD_REPLY_1 " + "y".repeat(400)),
                ChatTurn(user = "My name is Sam", assistant = "Hi Sam!"),
            )

            // Model A receives ChatML (<|im_start|>) with 4096 context window
            assertTrue(manager.switchModel(modelA, InferenceConfig(contextWindow = 4096, maxOutputTokens = 1024)).result is ModelLoadResult.Loaded)
            manager.streamCompletion("What is my name?", emptyList(), null, history = history).toList()
            assertTrue(bridge.lastPrompt.contains("<|im_start|>user\nMy name is Sam<|im_end|>"))
            assertTrue("Expected Model A with 4096 ctx to retain older turn", bridge.lastPrompt.contains("OLDER_TURN_1"))

            // Switch to Model B whose own GGUF header has contextLength=1280 (budget = (1280-1024)*3 = 768 bytes)
            // and Llama header template — even though InferenceConfig.contextWindow is still 4096!
            val switchRes = manager.switchModel(modelB, InferenceConfig(contextWindow = 4096, maxOutputTokens = 1024))
            assertTrue(switchRes.result is ModelLoadResult.Loaded)
            manager.streamCompletion("What is my name?", emptyList(), null, history = history).toList()
            assertTrue(bridge.lastPrompt.contains("<|start_header_id|>user<|end_header_id|>\n\nMy name is Sam<|eot_id|>"))
            assertFalse("Expected bloated old reply to be compacted/dropped for smaller context window", bridge.lastPrompt.contains("y".repeat(250)))
            assertFalse("Expected bloated old body to be compacted/dropped for smaller context window", bridge.lastPrompt.contains("x".repeat(250)))
            assertFalse("Expected old template markers not to leak into new model", bridge.lastPrompt.contains("<|im_start|>"))

            // Also verify a topic-agnostic earlier fact survives when forced out of verbatim turns
            val pythonHistory = listOf(
                ChatTurn(
                    user = "My favourite language in coding is Python.",
                    assistant = "Awesome! " + "detail ".repeat(180),
                ),
                ChatTurn(user = "Hello again", assistant = "Hi!"),
            )
            manager.streamCompletion("What is my favourite coding language?", emptyList(), null, history = pythonHistory).toList()
            assertTrue("Expected Python fact to survive via digest or compacted history", bridge.lastPrompt.contains("Python"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

private class SwitchTelemetryReader(var availableRamMb: Int) : SystemTelemetryReader {
    override fun readCurrentAvailableRamMb(): Int = availableRamMb
    override fun readFreeStorageBytes(): Long = 20L * 1024L * 1024L * 1024L
    override fun readThermalStatus(): ThermalStatusSnapshot = ThermalStatusSnapshot(34f, 0, "Nominal", false)
}

private class SwitchFakeNativeBridge : NativeLlamaBridge {
    private val nextHandle = AtomicLong(10L)
    private val handleTemplates = mutableMapOf<Long, String>()

    val unloadCalls = AtomicInteger(0)
    val startCalls = AtomicInteger(0)
    val cancelRequested = AtomicBoolean(false)
    val cancelEverRequested = AtomicBoolean(false)
    val templateByPathSuffix = mutableMapOf<String, String>()

    @Volatile var failPathSuffix: String? = null
    @Volatile var failAllLoads: Boolean = false
    @Volatile var delayPerTokenMs: Long = 0L
    @Volatile var lastPrompt: String = ""
    var scriptedBytePieces: List<ByteArray> = listOf("ok".toByteArray())

    override fun isNativeLibraryLoaded(): Boolean = true
    override fun loadErrorReason(): String? = null

    override fun loadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        kvQuant: String,
        useMmap: Boolean,
    ): Long {
        if (failAllLoads) return 0L
        val failSuffix = failPathSuffix
        if (failSuffix != null && modelPath.endsWith(failSuffix)) return 0L
        val handle = nextHandle.incrementAndGet()
        val matched = templateByPathSuffix.entries.firstOrNull { modelPath.endsWith(it.key) }?.value
            ?: "<|im_start|>{{prompt}}<|im_end|>"
        handleTemplates[handle] = matched
        return handle
    }

    override fun readChatTemplate(handle: Long): String =
        handleTemplates[handle] ?: "<|im_start|>{{prompt}}<|im_end|>"

    override fun startCompletion(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        callback: NativeTokenCallback,
    ): Int {
        startCalls.incrementAndGet()
        lastPrompt = prompt
        if (cancelRequested.compareAndSet(true, false)) return -4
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
        unloadCalls.incrementAndGet()
    }
}
