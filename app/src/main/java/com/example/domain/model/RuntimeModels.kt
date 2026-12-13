package com.example.domain.model

enum class RuntimeBackend(
    val displayName: String,
    val supportedFormats: List<ModelFormat>,
    val accelerationTarget: String,
) {
    LLAMA_CPP(
        displayName = "llama.cpp",
        supportedFormats = listOf(ModelFormat.GGUF),
        accelerationTarget = "ARMv8.2-A NEON (dotprod+fp16) CPU",
    ),
    LITERT_LM(
        displayName = "LiteRT-LM (Deferred)",
        supportedFormats = listOf(ModelFormat.TASK_LITERT, ModelFormat.TFLITE),
        accelerationTarget = "Future Backend — Not Active in v1",
    ),
}

enum class ModelFormat(val extension: String, val label: String) {
    GGUF(".gguf", "GGUF Quantized Binary"),
    TASK_LITERT(".task", "LiteRT Task Bundle"),
    TFLITE(".tflite", "TFLite FlatBuffer"),
}

enum class ModelFamily(val label: String) {
    GEMMA("Gemma"),
    QWEN("Qwen"),
    PHI("Phi"),
}

enum class QuantizationLevel(val label: String, val bitsPerWeight: Float) {
    INT4_AWQ("INT4", 0.55f),
    Q4_K_M("Q4_K_M", 0.58f),
    Q5_K_M("Q5_K_M", 0.68f),
    Q8_0("Q8_0", 1.05f),
}

enum class ModelDownloadState(val label: String) {
    NOT_DOWNLOADED("Not Installed"),
    QUEUED("Queued"),
    DOWNLOADING("Downloading"),
    VERIFYING_SHA256("Verifying SHA-256"),
    INSTALLED("Installed on Disk"),
    CANCELLED("Cancelled"),
    FAILED("Verification / Download Failed"),
}

enum class RamFitStatus(val label: String) {
    OPTIMAL("Fits Available RAM"),
    TIGHT("Tight — Watch Background Apps"),
    EXCEEDS_SAFE_BUDGET("Exceeds Physical RAM Limit"),
}

data class LocalModelSpec(
    val id: String,
    val displayName: String,
    val family: ModelFamily,
    val parameterCount: String,
    val quantization: QuantizationLevel,
    val format: ModelFormat,
    val compatibleBackend: RuntimeBackend,
    val fileSizeGb: Float,
    val estimatedRamGb: Float,
    val contextWindow: Int,
    val tpsEstimateNote: String,
    val downloadState: ModelDownloadState = ModelDownloadState.NOT_DOWNLOADED,
    val isLoaded: Boolean = false,
    val downloadUrl: String = "",
    val expectedSha256: String = "",
    val expectedBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val localFilePath: String? = null,
    val errorMessage: String? = null,
    val notes: String,
    val architecture: String = "",
    val license: String = "",
    val modelCardUrl: String = "",
    val compatibilitySummary: String = "",
) {
    val isInstalledOnDisk: Boolean
        get() = downloadState == ModelDownloadState.INSTALLED && !localFilePath.isNullOrBlank()

    val downloadProgress: Float
        get() = when {
            isInstalledOnDisk -> 1f
            expectedBytes > 0L -> (downloadedBytes.toFloat() / expectedBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    /**
     * Evaluates fit strictly against real OS-reported available physical RAM and configured limit.
     * Never includes virtual memory / zRAM swap as physical headroom.
     */
    fun evaluateRamFit(
        availablePhysicalRamGb: Float,
        maxModelRamMb: Int = 3800,
        safetyMarginGb: Float = 0.75f,
    ): RamFitStatus {
        val modelMb = (estimatedRamGb * 1024f).toInt()
        if (modelMb > maxModelRamMb) return RamFitStatus.EXCEEDS_SAFE_BUDGET
        val usableHeadroom = (availablePhysicalRamGb - safetyMarginGb).coerceAtLeast(0.5f)
        return when {
            estimatedRamGb <= usableHeadroom - 0.8f -> RamFitStatus.OPTIMAL
            estimatedRamGb <= usableHeadroom -> RamFitStatus.TIGHT
            else -> RamFitStatus.EXCEEDS_SAFE_BUDGET
        }
    }

    fun isCompatibleWith(backend: RuntimeBackend): Boolean {
        return backend.supportedFormats.contains(format)
    }
}

data class RamBudget(
    val totalPhysicalMb: Int,
    val availablePhysicalMb: Int,
    val lowMemoryThresholdMb: Int,
    val isLowMemory: Boolean,
    val modelLoadedMb: Int,
    val kvCacheMb: Int,
    val maxModelRamMb: Int,
) {
    val osAndBackgroundMb: Int
        get() = (totalPhysicalMb - availablePhysicalMb - modelLoadedMb - kvCacheMb).coerceAtLeast(0)

    val usedPhysicalMb: Int
        get() = (totalPhysicalMb - availablePhysicalMb).coerceIn(0, totalPhysicalMb)

    val utilizationRatio: Float
        get() = (usedPhysicalMb.toFloat() / totalPhysicalMb.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
}

data class HardwareProfile(
    val deviceName: String,
    val soc: String,
    val gpu: String,
    val dsp: String,
    val physicalRamGb: Float,
    val availableRamGb: Float,
    val lowMemoryThresholdMb: Int,
    val isLowMemory: Boolean,
    val totalStorageGb: Float,
    val freeStorageGb: Float,
    val androidVersion: String,
    val abi: String,
    val processCpuElapsedMs: Long,
    val batteryTempC: Float,
    val thermalStatusCode: Int,
    val thermalState: String,
    val telemetrySourceLabel: String,
    val isLiveAndroidProbe: Boolean,
)

data class InferenceMetricsSnapshot(
    val timestampLabel: String,
    val tokensPerSecond: Float,
    val ttftMs: Int,
    val memoryMb: Int,
    val isSimulated: Boolean,
)
