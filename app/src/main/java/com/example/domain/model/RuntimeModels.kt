package com.example.domain.model

enum class RuntimeBackend(
    val displayName: String,
    val supportedFormats: List<ModelFormat>,
    val accelerationTarget: String,
) {
    LITERT_LM(
        displayName = "LiteRT-LM",
        supportedFormats = listOf(ModelFormat.TASK_LITERT, ModelFormat.TFLITE),
        accelerationTarget = "GPU Delegate (Adreno 650) / CPU",
    ),
    LLAMA_CPP(
        displayName = "llama.cpp",
        supportedFormats = listOf(ModelFormat.GGUF),
        accelerationTarget = "ARMv8.2-A NEON + OpenCL",
    ),
}

enum class ModelFormat(val extension: String, val label: String) {
    TASK_LITERT(".task", "LiteRT Task Bundle"),
    TFLITE(".tflite", "TFLite FlatBuffer"),
    GGUF(".gguf", "GGUF Quantized Binary"),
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

enum class RamFitStatus(val label: String) {
    OPTIMAL("Fits Physical RAM"),
    TIGHT("Tight — Watch Background Apps"),
    EXCEEDS_SAFE_BUDGET("Exceeds Safe 8 GB Budget"),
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
    val tpsEstimateMi10T: Float,
    val isDownloaded: Boolean,
    val isLoaded: Boolean,
    val downloadProgress: Float = if (isDownloaded) 1f else 0f,
    val sha256Short: String,
    val notes: String,
) {
    fun evaluateRamFit(physicalRamGb: Float = 8.0f, osReservedGb: Float = 2.6f): RamFitStatus {
        val availablePhysical = (physicalRamGb - osReservedGb).coerceAtLeast(1.0f)
        return when {
            estimatedRamGb <= availablePhysical - 1.0f -> RamFitStatus.OPTIMAL
            estimatedRamGb <= availablePhysical -> RamFitStatus.TIGHT
            else -> RamFitStatus.EXCEEDS_SAFE_BUDGET
        }
    }

    fun isCompatibleWith(backend: RuntimeBackend): Boolean {
        return backend.supportedFormats.contains(format)
    }
}

data class RamBudget(
    val totalPhysicalMb: Int,
    val virtualSwapMb: Int,
    val osReservedMb: Int,
    val modelLoadedMb: Int,
    val kvCacheMb: Int,
) {
    val usedPhysicalMb: Int get() = osReservedMb + modelLoadedMb + kvCacheMb
    val freePhysicalMb: Int get() = (totalPhysicalMb - usedPhysicalMb).coerceAtLeast(0)
    val utilizationRatio: Float get() = (usedPhysicalMb.toFloat() / totalPhysicalMb.toFloat()).coerceIn(0f, 1f)
}

data class HardwareProfile(
    val deviceName: String,
    val soc: String,
    val gpu: String,
    val dsp: String,
    val physicalRamGb: Float,
    val virtualRamGb: Float,
    val totalStorageGb: Float,
    val freeStorageGb: Float,
    val androidVersion: String,
    val osSkin: String,
    val abi: String,
    val cpuLoadPct: Int,
    val batteryTempC: Float,
    val thermalState: String,
    val telemetrySourceLabel: String,
    val isLiveAndroidProbe: Boolean,
)

data class InferenceMetricsSnapshot(
    val timestampLabel: String,
    val tokensPerSecond: Float,
    val ttftMs: Int,
    val memoryMb: Int,
)
