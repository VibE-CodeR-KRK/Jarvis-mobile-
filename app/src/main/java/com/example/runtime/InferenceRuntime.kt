package com.example.runtime

import com.example.attachments.AttachmentPromptContext
import com.example.data.local.MemoryFactEntity
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import kotlinx.coroutines.flow.Flow

data class InferenceChunk(
    val textDelta: String,
    val isFinished: Boolean,
    val tokensPerSecond: Float,
    val ttftMs: Int,
    val totalTokens: Int,
    val isSimulated: Boolean = false,
    val hitTokenLimit: Boolean = false,
)

data class InferenceConfig(
    val contextWindow: Int = 4096,
    val threads: Int = 4,
    val batchSize: Int = 256,
    val kvCacheQuant: String = "Q8_0",
    val maxModelRamMb: Int = 3800,
    val safetyMarginMb: Int = 750,
    val maxOutputTokens: Int = 1024,
)

data class VisionImageInput(
    val width: Int,
    val height: Int,
    val rgbBytes: ByteArray,
    val displayName: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VisionImageInput) return false
        return width == other.width &&
            height == other.height &&
            displayName == other.displayName &&
            rgbBytes.contentEquals(other.rgbBytes)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + displayName.hashCode()
        result = 31 * result + rgbBytes.contentHashCode()
        return result
    }
}

sealed class ModelLoadResult {
    data class Loaded(
        val model: LocalModelSpec,
        val allocatedMb: Int,
        val architecture: String? = null,
    ) : ModelLoadResult()

    data class IncompatibleRuntime(val reason: String) : ModelLoadResult()
    data class NotInstalled(val reason: String) : ModelLoadResult()
    data class InsufficientRam(val requiredMb: Int, val availableMb: Int, val limitMb: Int) : ModelLoadResult()
    data class NativeUnavailable(val reason: String) : ModelLoadResult()
    data class LoadError(val reason: String) : ModelLoadResult()
}

interface LocalInferenceRuntime {
    val backend: RuntimeBackend
    val isSimulated: Boolean
    fun isRuntimeAvailable(): Boolean
    suspend fun loadModel(model: LocalModelSpec, config: InferenceConfig): ModelLoadResult
    suspend fun unloadModel()
    suspend fun loadVisionProjector(mmprojPath: String, threads: Int = 4): Result<Unit> =
        Result.failure(UnsupportedOperationException("Vision projector is not supported by this runtime."))
    suspend fun unloadVisionProjector() {}
    fun isVisionProjectorLoaded(): Boolean = false

    fun streamCompletion(
        prompt: String,
        model: LocalModelSpec,
        config: InferenceConfig,
        injectedMemories: List<MemoryFactEntity>,
        screenContext: ScreenCaptureContext?,
        history: List<ChatTurn> = emptyList(),
        extraUserContext: List<String> = emptyList(),
        attachmentContext: AttachmentPromptContext? = null,
        visionImage: VisionImageInput? = null,
        webSearchContext: com.example.search.WebSearchPromptContext? = null,
    ): Flow<InferenceChunk>

    companion object {
        const val VISION_IMAGE_MARKER = "<__image__>"
    }
}
