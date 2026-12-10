package com.example.runtime

import com.example.data.local.MemoryFactEntity
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.RamFitStatus
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class InferenceChunk(
    val textDelta: String,
    val isFinished: Boolean,
    val tokensPerSecond: Float,
    val ttftMs: Int,
    val totalTokens: Int,
)

sealed class ModelLoadResult {
    data class Loaded(val model: LocalModelSpec, val allocatedMb: Int) : ModelLoadResult()
    data class IncompatibleRuntime(val reason: String) : ModelLoadResult()
    data class InsufficientRam(val requiredGb: Float, val availableGb: Float) : ModelLoadResult()
}

interface LocalInferenceRuntime {
    val backend: RuntimeBackend
    val isSimulated: Boolean
    suspend fun loadModel(model: LocalModelSpec, availablePhysicalRamGb: Float): ModelLoadResult
    suspend fun unloadModel()
    fun streamCompletion(
        prompt: String,
        model: LocalModelSpec,
        injectedMemories: List<MemoryFactEntity>,
        screenContext: ScreenCaptureContext?,
    ): Flow<InferenceChunk>
}

/**
 * Prototype adapter simulating LiteRT-LM and llama.cpp inference behavior for UI validation.
 * In production Android builds, this interface is implemented by JNI bridges to llama.cpp
 * (for .gguf) and MediaPipe/LiteRT-LM (for .task / .tflite).
 */
class SimulatedLocalInferenceAdapter(
    override val backend: RuntimeBackend,
) : LocalInferenceRuntime {

    override val isSimulated: Boolean = true
    private var loadedModelId: String? = null

    override suspend fun loadModel(
        model: LocalModelSpec,
        availablePhysicalRamGb: Float,
    ): ModelLoadResult {
        if (!model.isCompatibleWith(backend)) {
            return ModelLoadResult.IncompatibleRuntime(
                "${model.format.extension} weights require ${model.compatibleBackend.displayName}, " +
                    "not ${backend.displayName}. Formats are not interchangeable."
            )
        }
        val fit = model.evaluateRamFit(physicalRamGb = 8.0f, osReservedGb = (8.0f - availablePhysicalRamGb).coerceIn(2.0f, 3.8f))
        if (fit == RamFitStatus.EXCEEDS_SAFE_BUDGET) {
            return ModelLoadResult.InsufficientRam(
                requiredGb = model.estimatedRamGb,
                availableGb = availablePhysicalRamGb,
            )
        }
        delay(320)
        loadedModelId = model.id
        return ModelLoadResult.Loaded(
            model = model,
            allocatedMb = (model.estimatedRamGb * 1024).toInt(),
        )
    }

    override suspend fun unloadModel() {
        delay(120)
        loadedModelId = null
    }

    override fun streamCompletion(
        prompt: String,
        model: LocalModelSpec,
        injectedMemories: List<MemoryFactEntity>,
        screenContext: ScreenCaptureContext?,
    ): Flow<InferenceChunk> = flow {
        val ttftMs = when (model.compatibleBackend) {
            RuntimeBackend.LITERT_LM -> 195
            RuntimeBackend.LLAMA_CPP -> 285
        }
        delay(ttftMs.toLong())

        val response = buildSimulatedResponse(
            prompt = prompt,
            model = model,
            injectedMemories = injectedMemories,
            screenContext = screenContext,
        )
        val tokens = response.split(" ")
        val targetTps = model.tpsEstimateMi10T
        val chunkDelayMs = ((1000f / targetTps) * 2.2f).toLong().coerceIn(22L, 85L)

        val buffer = StringBuilder()
        tokens.forEachIndexed { index, word ->
            if (index > 0) buffer.append(' ')
            buffer.append(word)
            val isLast = index == tokens.lastIndex
            if (index % 2 == 1 || isLast) {
                emit(
                    InferenceChunk(
                        textDelta = buffer.toString(),
                        isFinished = isLast,
                        tokensPerSecond = targetTps,
                        ttftMs = ttftMs,
                        totalTokens = index + 1,
                    )
                )
                buffer.clear()
                if (!isLast) delay(chunkDelayMs)
            }
        }
    }

    private fun buildSimulatedResponse(
        prompt: String,
        model: LocalModelSpec,
        injectedMemories: List<MemoryFactEntity>,
        screenContext: ScreenCaptureContext?,
    ): String {
        val lower = prompt.lowercase()
        val memoryPrefix = if (injectedMemories.isNotEmpty()) {
            "Context loaded from ${injectedMemories.size} Room memory record(s). "
        } else {
            ""
        }

        return when {
            screenContext != null && (lower.contains("screen") || lower.contains("summarize") || lower.contains("visible")) -> {
                "[Prototype Simulation — ${model.displayName} via ${model.compatibleBackend.displayName}]\n\n" +
                    "${memoryPrefix}Analyzed explicit capture from ${screenContext.sourceApp} (${screenContext.resolution}):\n" +
                    "• Summary: ${screenContext.summary}\n" +
                    "• Detected interactive nodes: ${screenContext.detectedUiElements.count { it.isInteractive }} of ${screenContext.detectedUiElements.size}\n" +
                    "• Key data: ${screenContext.extractedKeyValues.joinToString(" | ") { "${it.first}: ${it.second}" }}\n\n" +
                    "Note: Native MediaProjection + OCR/VLM pipeline runs locally on-device in the Android production build."
            }
            lower.contains("ram") || lower.contains("mi 10t") || lower.contains("865") || lower.contains("quant") -> {
                "[Prototype Simulation — ${model.displayName} / ${model.quantization.label}]\n\n" +
                    "${memoryPrefix}On Xiaomi Mi 10T (Snapdragon 865, 8 GB LPDDR5 + 5 GB swap), MIUI + Android 12 typically reserve ~2.4–2.8 GB. " +
                    "That leaves ~5.2 GB physical RAM headroom before touching zRAM swap.\n\n" +
                    "• Recommended sweet spot: 2B–4B models in Q4_K_M or INT4 (${model.estimatedRamGb} GB active footprint).\n" +
                    "• Keep 7B Q4_K_M models (~4.8 GB + KV cache) strictly for single-model sessions with auto-unload enabled."
            }
            lower.contains("litert") || lower.contains("llama") || lower.contains("runtime") -> {
                "[Prototype Simulation — Runtime Architecture Check]\n\n" +
                    "${memoryPrefix}Active weight file uses ${model.format.extension} targeting ${model.compatibleBackend.displayName} " +
                    "(${model.compatibleBackend.accelerationTarget}).\n\n" +
                    "• LiteRT-LM excels on .task/.tflite bundles with Adreno 650 GPU delegates.\n" +
                    "• llama.cpp excels on .gguf quantized weights across Q4_K_M/Q5_K_M with deterministic mmap paging.\n" +
                    "• Format boundaries are enforced in the Model Manager so incompatible weights cannot be hot-swapped."
            }
            lower.contains("agent") || lower.contains("workflow") || lower.contains("open") -> {
                "[Prototype Simulation — Local Agent Planner]\n\n" +
                    "${memoryPrefix}Prepared a staged Accessibility workflow using ${model.displayName}:\n" +
                    "1. Verify explicit user permission for AccessibilityService.\n" +
                    "2. Resolve target UI node via AccessibilityNodeInfo tree.\n" +
                    "3. Pause for mandatory confirmation before any irreversible write or send action.\n\n" +
                    "Open the Agent tab to inspect or approve pending actions."
            }
            else -> {
                "[Prototype Simulation — ${model.displayName} (${model.compatibleBackend.displayName})]\n\n" +
                    "${memoryPrefix}Processed locally in offline mode with zero external API calls. " +
                    "Prompt received (${prompt.length} chars) within a ${model.contextWindow}-token context window " +
                    "at ~${model.tpsEstimateMi10T} tok/s simulated Mi 10T throughput.\n\n" +
                    "In the native build, this response streams token-by-token from JNI ${model.compatibleBackend.displayName} " +
                    "using memory-mapped weights from UFS 3.1 storage."
            }
        }
    }
}
