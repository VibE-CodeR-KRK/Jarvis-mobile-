package com.example.runtime

import com.example.data.local.MemoryFactEntity
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class LlamaCppInferenceRuntime(
    private val telemetryProvider: SystemTelemetryReader,
    private val bridge: NativeLlamaBridge = LlamaCppBridge,
) : LocalInferenceRuntime {

    override val backend: RuntimeBackend = RuntimeBackend.LLAMA_CPP
    override val isSimulated: Boolean = false

    private val nativeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "jarvis-llama-native").apply { isDaemon = true }
    }
    private val nativeDispatcher = nativeExecutor.asCoroutineDispatcher()

    @Volatile
    private var nativeHandle: Long = 0L

    @Volatile
    private var loadedModelId: String? = null

    @Volatile
    private var chatTemplate: String? = null

    override fun isRuntimeAvailable(): Boolean = bridge.isNativeLibraryLoaded()

    override suspend fun loadModel(model: LocalModelSpec, config: InferenceConfig): ModelLoadResult {
        if (!model.isCompatibleWith(backend)) {
            return ModelLoadResult.IncompatibleRuntime(
                "${model.format.extension} weights require ${model.compatibleBackend.displayName}, not llama.cpp."
            )
        }
        val path = model.localFilePath
        if (!model.isInstalledOnDisk || path.isNullOrBlank()) {
            return ModelLoadResult.NotInstalled(
                "Model weights are not installed in app-private storage. Download or import a .gguf file first."
            )
        }
        if (path.endsWith(".part", ignoreCase = true)) {
            return ModelLoadResult.NotInstalled(
                "Partially downloaded .part file cannot be loaded into llama.cpp."
            )
        }
        val modelFile = File(path)
        if (!modelFile.exists()) {
            return ModelLoadResult.LoadError("Missing GGUF file at $path")
        }
        if (model.expectedBytes > 0L && modelFile.length() != model.expectedBytes) {
            return ModelLoadResult.LoadError(
                "Incomplete GGUF file on disk (${modelFile.length()} / ${model.expectedBytes} bytes)."
            )
        }

        val ggufMeta = GgufHeaderReader.validateForLlamaCpp(modelFile).getOrElse { err ->
            return ModelLoadResult.LoadError("Invalid or incompatible GGUF binary: ${err.message}")
        }

        val requiredMb = (model.estimatedRamGb * 1024f).toInt()
        if (requiredMb > config.maxModelRamMb) {
            return ModelLoadResult.InsufficientRam(
                requiredMb = requiredMb,
                availableMb = telemetryProvider.readCurrentAvailableRamMb(),
                limitMb = config.maxModelRamMb,
            )
        }
        val availableMb = telemetryProvider.readCurrentAvailableRamMb()
        if (availableMb > 0 && availableMb - config.safetyMarginMb < requiredMb) {
            return ModelLoadResult.InsufficientRam(
                requiredMb = requiredMb,
                availableMb = availableMb,
                limitMb = config.maxModelRamMb,
            )
        }

        if (!bridge.isNativeLibraryLoaded()) {
            return ModelLoadResult.NativeUnavailable(
                bridge.loadErrorReason()
                    ?: "Native libjarvis_llama.so is unavailable in this build. Compile with Android NDK and -PenableNativeLlama=true."
            )
        }

        return withContext(nativeDispatcher) {
            if (nativeHandle != 0L) {
                bridge.unloadModel(nativeHandle)
                nativeHandle = 0L
                loadedModelId = null
            }
            val effectiveCtx = ggufMeta.contextLength?.let { minOf(it, config.contextWindow) } ?: config.contextWindow
            val handle = bridge.loadModel(
                modelPath = modelFile.absolutePath,
                nCtx = effectiveCtx,
                nThreads = config.threads.coerceIn(1, 4),
                nBatch = config.batchSize,
                kvQuant = config.kvCacheQuant,
                useMmap = true,
            )
            if (handle == 0L) {
                ModelLoadResult.LoadError("llama_model_load_from_file failed for ${modelFile.name}")
            } else {
                nativeHandle = handle
                loadedModelId = model.id
                chatTemplate = ggufMeta.chatTemplate ?: bridge.readChatTemplate(handle)
                ModelLoadResult.Loaded(
                    model = model,
                    allocatedMb = requiredMb,
                    architecture = ggufMeta.architecture,
                )
            }
        }
    }

    override suspend fun unloadModel() {
        withContext(nativeDispatcher) {
            val handle = nativeHandle
            if (handle != 0L) {
                bridge.requestCancel(handle)
                bridge.unloadModel(handle)
                nativeHandle = 0L
                loadedModelId = null
                chatTemplate = null
            }
        }
    }

    override fun streamCompletion(
        prompt: String,
        model: LocalModelSpec,
        config: InferenceConfig,
        injectedMemories: List<MemoryFactEntity>,
        screenContext: ScreenCaptureContext?,
    ): Flow<InferenceChunk> {
        val activeHandle = nativeHandle
        if (!bridge.isNativeLibraryLoaded() || activeHandle == 0L || loadedModelId != model.id) {
            return flow {
                error("No active native llama.cpp model handle loaded for ${model.displayName}.")
            }
        }

        val formattedPrompt = formatPrompt(
            userPrompt = prompt,
            memories = injectedMemories,
            screenContext = screenContext,
            templateHint = chatTemplate,
        )

        return callbackFlow {
            val startNs = System.nanoTime()
            var ttftMs = 0
            var tokenCount = 0
            val pendingUtf8 = java.io.ByteArrayOutputStream()

            val future = nativeExecutor.submit {
                val rc = bridge.startCompletion(
                    handle = activeHandle,
                    prompt = formattedPrompt,
                    maxTokens = config.maxOutputTokens,
                ) { bytes, isFirst ->
                    val thermal = telemetryProvider.readThermalStatus()
                    if (thermal.shouldThrottleInference) {
                        Thread.sleep(60L)
                    }
                    pendingUtf8.write(bytes)
                    val decoded = pendingUtf8.toString(StandardCharsets.UTF_8.name())
                    // Emit cleanly when no trailing replacement char indicates partial multi-byte UTF-8
                    if (!decoded.endsWith("\uFFFD")) {
                        pendingUtf8.reset()
                        tokenCount++
                        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
                        if (isFirst) ttftMs = elapsedMs
                        val decodeSec = ((elapsedMs - ttftMs).coerceAtLeast(1)) / 1000f
                        val tps = if (tokenCount > 1) (tokenCount - 1) / decodeSec else 0f
                        trySend(
                            InferenceChunk(
                                textDelta = decoded,
                                isFinished = false,
                                tokensPerSecond = tps,
                                ttftMs = ttftMs,
                                totalTokens = tokenCount,
                                isSimulated = false,
                            )
                        )
                    }
                }

                if (rc == 0) {
                    val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
                    val decodeSec = ((elapsedMs - ttftMs).coerceAtLeast(1)) / 1000f
                    val tps = if (tokenCount > 1) (tokenCount - 1) / decodeSec else 0f
                    trySend(
                        InferenceChunk(
                            textDelta = "",
                            isFinished = true,
                            tokensPerSecond = tps,
                            ttftMs = ttftMs,
                            totalTokens = tokenCount,
                            isSimulated = false,
                        )
                    )
                    close()
                } else if (rc == -4) {
                    close() // Cancelled cleanly
                } else if (rc == -5) {
                    close(IllegalStateException("Prompt exceeds active context window (n_ctx). Shorten prompt or increase context window."))
                } else {
                    close(IllegalStateException("Native llama.cpp decode failed with code $rc"))
                }
            }

            awaitClose {
                bridge.requestCancel(activeHandle)
                future.cancel(false)
            }
        }
    }

    companion object {
        fun formatPrompt(
            userPrompt: String,
            memories: List<MemoryFactEntity>,
            screenContext: ScreenCaptureContext?,
            templateHint: String?,
        ): String {
            val systemContext = buildString {
                append("You are PALM, a private offline-first Android AI assistant.")
                if (memories.isNotEmpty()) {
                    append("\nRelevant local memory:\n")
                    memories.forEach { append("- ${it.keyLabel}: ${it.content}\n") }
                }
                if (screenContext != null && screenContext.isExplicitVisibleSession) {
                    append("\nVisible screen context (${screenContext.sourceApp}): ${screenContext.summary}\n")
                }
            }

            return when {
                templateHint?.contains("<|im_start|>") == true -> {
                    "<|im_start|>system\n$systemContext<|im_end|>\n" +
                        "<|im_start|>user\n$userPrompt<|im_end|>\n<|im_start|>assistant\n"
                }
                templateHint?.contains("<|user|>") == true -> {
                    "<|system|>\n$systemContext<|end|>\n<|user|>\n$userPrompt<|end|>\n<|assistant|>\n"
                }
                else -> {
                    "System: $systemContext\n\nUser: $userPrompt\nAssistant:"
                }
            }
        }
    }
}
