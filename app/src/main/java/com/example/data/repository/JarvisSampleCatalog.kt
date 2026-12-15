package com.example.data.repository

import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.domain.model.ModelFamily
import com.example.domain.model.ModelFormat
import com.example.domain.model.PermissionModule
import com.example.domain.model.PermissionStatus
import com.example.domain.model.QuantizationLevel
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext

/**
 * Curated model catalog with pinned Hugging Face commit revisions, exact file sizes,
 * and LFS SHA-256 digests verified against https://huggingface.co/api/models/.
 * Legacy entries without verified downloads retain blank URL/SHA-256 values.
 */
object JarvisSampleCatalog {

    const val MODEL_ID_FAST = "qwen25-0.5b-q4km"
    const val MODEL_ID_BALANCED = "qwen25-1.5b-q4km"
    const val MODEL_ID_GEMMA_3_1B = "gemma3-1b-it-q4km"
    const val MODEL_ID_SMART = "qwen25-3b-q4km"

    const val MIN_FREE_STORAGE_MARGIN_BYTES = 1_073_741_824L // 1 GiB

    data class CatalogMetadata(
        val architecture: String,
        val license: String,
        val modelCardUrl: String,
        val compatibilitySummary: String,
        val friendlyName: String? = null,
        val plainDescription: String? = null,
        val licenseRestrictionNote: String? = null,
        val isCuratedOneTap: Boolean = false,
    )

    data class ModelFitEvaluation(
        val fits: Boolean,
        val reason: String? = null,
    )

    private val metadataOverlay: Map<String, CatalogMetadata> = mapOf(
        MODEL_ID_FAST to CatalogMetadata(
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            compatibilitySummary = "Lightest option. Best for quick answers or lower free memory.",
            friendlyName = "Fast",
            plainDescription = "Quick replies with the smallest download and lowest memory use.",
            licenseRestrictionNote = null,
            isCuratedOneTap = true,
        ),
        MODEL_ID_BALANCED to CatalogMetadata(
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            compatibilitySummary = "Recommended everyday assistant for 8 GB phones.",
            friendlyName = "Balanced",
            plainDescription = "Good everyday writing and answers while staying light on memory.",
            licenseRestrictionNote = null,
            isCuratedOneTap = true,
        ),
        MODEL_ID_GEMMA_3_1B to CatalogMetadata(
            architecture = "gemma3",
            license = "Gemma Terms of Use",
            modelCardUrl = "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF",
            compatibilitySummary = "Compact Gemma 3 1B model. Light on memory and fast on 8 GB phones.",
            friendlyName = "Gemma 3 1B",
            plainDescription = "Google Gemma 3 1B chat model — compact download with strong everyday answers.",
            licenseRestrictionNote = "Subject to the Gemma Terms of Use (https://ai.google.dev/gemma/terms).",
            isCuratedOneTap = true,
        ),
        MODEL_ID_SMART to CatalogMetadata(
            architecture = "qwen2",
            license = "Qwen Research License",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF",
            compatibilitySummary = "Stronger reasoning on 8 GB phones. Close heavy background apps first.",
            friendlyName = "Smart",
            plainDescription = "Best reasoning and longer explanations; needs more memory and storage.",
            licenseRestrictionNote = "Restricted license: non-commercial research use only.",
            isCuratedOneTap = true,
        ),
        "phi35-mini-q4km" to CatalogMetadata(
            architecture = "phi3",
            license = "MIT",
            modelCardUrl = "https://huggingface.co/microsoft/Phi-3.5-mini-instruct",
            compatibilitySummary = "Tight fit on 8 GB physical RAM; keep context <= 4096.",
        ),
        "gemma2-2b-it-int4" to CatalogMetadata(
            architecture = "gemma2",
            license = "Gemma Terms of Use",
            modelCardUrl = "https://huggingface.co/google/gemma-2-2b-it",
            compatibilitySummary = "Deferred backend — requires LiteRT-LM (.task) in future release.",
        ),
        "qwen25-7b-q4km" to CatalogMetadata(
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-7B-Instruct",
            compatibilitySummary = "Exceeds default 3.8 GB physical RAM cap on 8 GB devices.",
        ),
    )

    val curatedIds: List<String> = listOf(MODEL_ID_FAST, MODEL_ID_GEMMA_3_1B, MODEL_ID_BALANCED, MODEL_ID_SMART)

    fun metadataFor(modelId: String): CatalogMetadata? = metadataOverlay[modelId]

    fun curatedModels(): List<LocalModelSpec> =
        initialModels()
            .filter { metadataOverlay[it.id]?.isCuratedOneTap == true }
            .sortedBy { curatedIds.indexOf(it.id) }

    fun friendlyNameFor(model: LocalModelSpec): String =
        metadataOverlay[model.id]?.friendlyName ?: model.displayName

    fun plainDescriptionFor(model: LocalModelSpec): String =
        metadataOverlay[model.id]?.plainDescription ?: model.notes

    fun licenseRestrictionFor(model: LocalModelSpec): String? =
        metadataOverlay[model.id]?.licenseRestrictionNote

    /**
     * Checks a model against real physical RAM (never swap) and real free storage
     * (keeping a 1 GiB safety margin). Returns a plain-language reason when disabled.
     */
    fun evaluateFit(
        model: LocalModelSpec,
        availablePhysicalRamGb: Float,
        maxModelRamMb: Int,
        freeStorageBytes: Long,
    ): ModelFitEvaluation {
        val modelRamMb = (model.estimatedRamGb * 1024f).toInt()
        if (modelRamMb > maxModelRamMb) {
            return ModelFitEvaluation(
                fits = false,
                reason = "Needs ${"%.1f".format(model.estimatedRamGb)} GB of memory, above your ${"%.1f".format(maxModelRamMb / 1024f)} GB safety limit. Choose a smaller model or adjust the limit in Settings.",
            )
        }
        val safetyMarginGb = 0.75f
        if (availablePhysicalRamGb > 0f && availablePhysicalRamGb - safetyMarginGb < model.estimatedRamGb) {
            return ModelFitEvaluation(
                fits = false,
                reason = "Needs about ${"%.1f".format(model.estimatedRamGb)} GB of free memory, but only ${"%.1f".format(availablePhysicalRamGb)} GB is free right now. Close other apps or pick a smaller model.",
            )
        }
        if (!model.isInstalledOnDisk) {
            val requiredBytes = (if (model.expectedBytes > 0L) model.expectedBytes else (model.fileSizeGb * 1024f * 1024f * 1024f).toLong()) +
                MIN_FREE_STORAGE_MARGIN_BYTES
            if (freeStorageBytes > 0L && freeStorageBytes < requiredBytes) {
                val needGb = requiredBytes / (1024f * 1024f * 1024f)
                val freeGb = freeStorageBytes / (1024f * 1024f * 1024f)
                return ModelFitEvaluation(
                    fits = false,
                    reason = "Needs ${"%.1f".format(needGb)} GB free storage (with safety space), but only ${"%.1f".format(freeGb)} GB is free. Free up space and try again.",
                )
            }
        }
        return ModelFitEvaluation(fits = true)
    }

    /**
     * Picks ONE curated model for first-launch setup:
     * prefers "Balanced" when it fits, then "Fast", then "Smart".
     */
    fun recommendOneModel(
        models: List<LocalModelSpec>,
        availablePhysicalRamGb: Float,
        maxModelRamMb: Int,
        freeStorageBytes: Long,
    ): LocalModelSpec? {
        val byId = models.associateBy { it.id }
        val preferenceOrder = listOf(MODEL_ID_BALANCED, MODEL_ID_FAST, MODEL_ID_SMART)
        return preferenceOrder.mapNotNull { byId[it] }.firstOrNull { candidate ->
            evaluateFit(
                model = candidate,
                availablePhysicalRamGb = availablePhysicalRamGb,
                maxModelRamMb = maxModelRamMb,
                freeStorageBytes = freeStorageBytes,
            ).fits
        }
    }

    fun initialModels(): List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = MODEL_ID_FAST,
            displayName = "Fast (Qwen 2.5 0.5B)",
            family = ModelFamily.QWEN,
            parameterCount = "0.5B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 491_400_032L / (1024f * 1024f * 1024f),
            estimatedRamGb = 0.90f,
            contextWindow = 4096,
            tpsEstimateNote = "Fastest local option on Android CPUs",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            expectedSha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            expectedBytes = 491_400_032L,
            notes = "Quick replies with the smallest download and lowest memory use.",
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            compatibilitySummary = "Lightest option. Best for quick answers or lower free memory.",
        ),
        LocalModelSpec(
            id = MODEL_ID_BALANCED,
            displayName = "Balanced (Qwen 2.5 1.5B)",
            family = ModelFamily.QWEN,
            parameterCount = "1.5B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 1_117_320_736L / (1024f * 1024f * 1024f),
            estimatedRamGb = 1.45f,
            contextWindow = 4096,
            tpsEstimateNote = "Recommended everyday balance on 8 GB phones",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            expectedSha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            expectedBytes = 1_117_320_736L,
            notes = "Good everyday writing and answers while staying light on memory.",
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            compatibilitySummary = "Recommended everyday assistant for 8 GB phones.",
        ),
        LocalModelSpec(
            id = MODEL_ID_GEMMA_3_1B,
            displayName = "Gemma 3 1B",
            family = ModelFamily.GEMMA,
            parameterCount = "1B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 806_058_240L / (1024f * 1024f * 1024f),
            estimatedRamGb = 1.15f,
            contextWindow = 4096,
            tpsEstimateNote = "Fast compact option on 8 GB phones",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            downloadUrl = "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/61333bac858461ec0c309b7baafdc408d7d2c381/gemma-3-1b-it-Q4_K_M.gguf",
            expectedSha256 = "8ccc5cd1f1b3602548715ae25a66ed73fd5dc68a210412eea643eb20eb75a135",
            expectedBytes = 806_058_240L,
            notes = "Google Gemma 3 1B chat model — compact download with strong everyday answers.",
            architecture = "gemma3",
            license = "Gemma Terms of Use",
            modelCardUrl = "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF",
            compatibilitySummary = "Compact Gemma 3 1B model. Light on memory and fast on 8 GB phones.",
        ),
        LocalModelSpec(
            id = MODEL_ID_SMART,
            displayName = "Smart (Qwen 2.5 3B)",
            family = ModelFamily.QWEN,
            parameterCount = "3.1B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 2_104_932_768L / (1024f * 1024f * 1024f),
            estimatedRamGb = 2.55f,
            contextWindow = 4096,
            tpsEstimateNote = "Close heavy background apps on 8 GB devices",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/7dabda4d13d513e3e842b20f0d435c732f172cbe/qwen2.5-3b-instruct-q4_k_m.gguf",
            expectedSha256 = "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
            expectedBytes = 2_104_932_768L,
            notes = "Best reasoning and longer explanations; needs more memory and storage.",
            architecture = "qwen2",
            license = "Qwen Research License",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF",
            compatibilitySummary = "Stronger reasoning on 8 GB phones. Close heavy background apps first.",
        ),
        LocalModelSpec(
            id = "phi35-mini-q4km",
            displayName = "Phi-3.5 Mini Instruct",
            family = ModelFamily.PHI,
            parameterCount = "3.8B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 2.39f,
            estimatedRamGb = 3.10f,
            contextWindow = 4096,
            tpsEstimateNote = "Close heavy background apps on 8 GB devices",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Code/logic focused 3.8B GGUF; keep context <= 4096 on 8 GB physical RAM.",
            architecture = "phi3",
            license = "MIT",
            modelCardUrl = "https://huggingface.co/microsoft/Phi-3.5-mini-instruct",
            compatibilitySummary = "Tight fit on 8 GB physical RAM; keep context <= 4096.",
        ),
        LocalModelSpec(
            id = "gemma2-2b-it-int4",
            displayName = "Gemma 2 2B IT (.task)",
            family = ModelFamily.GEMMA,
            parameterCount = "2.6B",
            quantization = QuantizationLevel.INT4_AWQ,
            format = ModelFormat.TASK_LITERT,
            compatibleBackend = RuntimeBackend.LITERT_LM,
            fileSizeGb = 1.45f,
            estimatedRamGb = 1.95f,
            contextWindow = 4096,
            tpsEstimateNote = "Deferred — LiteRT-LM backend",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Requires deferred LiteRT-LM backend (.task). Incompatible with llama.cpp.",
            architecture = "gemma2",
            license = "Gemma Terms of Use",
            modelCardUrl = "https://huggingface.co/google/gemma-2-2b-it",
            compatibilitySummary = "Deferred backend — requires LiteRT-LM (.task) in future release.",
        ),
        LocalModelSpec(
            id = "qwen25-7b-q4km",
            displayName = "Qwen 2.5 7B Instruct",
            family = ModelFamily.QWEN,
            parameterCount = "7.6B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 4.68f,
            estimatedRamGb = 5.85f,
            contextWindow = 4096,
            tpsEstimateNote = "Blocked by default 3.8 GB physical RAM safety cap",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Exceeds safe physical RAM on 8 GB Mi 10T; retained to verify OOM guardrails.",
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-7B-Instruct",
            compatibilitySummary = "Exceeds default 3.8 GB physical RAM cap on 8 GB devices.",
        ),
    )

    fun initialEmptyScreenCapture(): ScreenCaptureContext = ScreenCaptureContext(
        id = "cap-none",
        sourceApp = "No Active Capture",
        resolution = "—",
        capturedAtLabel = "No frame captured",
        summary = "Tap 'Capture Screen' to request explicit Android MediaProjection consent for a user-consented single-frame check. PALM V1 reports basic frame metadata only (resolution and FLAG_SECURE blank check); visual AI analysis is not implemented. No taps, swipes, or uploads happen.",
        extractedKeyValues = emptyList(),
        detectedUiElements = emptyList(),
        isExplicitVisibleSession = false,
    )

    fun initialPermissions(): List<PermissionModule> = listOf(
        PermissionModule(
            id = "perm_mediaprojection",
            title = "Screen View (MediaProjection)",
            androidApi = "MediaProjectionManager + ForegroundService",
            manifestOrSystemSetting = "FOREGROUND_SERVICE_MEDIA_PROJECTION + OS Consent Dialog",
            purpose = "Captures a single user-consented screen frame and reports basic metadata (resolution and FLAG_SECURE check), with a persistent notification and Stop button. Visual AI analysis, taps, swipes, and typing are not implemented in V1.",
            scopeLabel = "Single-session OS consent (metadata only)",
            status = PermissionStatus.DENIED,
            isSensitive = true,
            playPolicyNote = "Visible foreground notification with Stop action and per-session system consent.",
        ),
        PermissionModule(
            id = "perm_mic",
            title = "Offline Voice Input (Microphone)",
            androidApi = "SpeechRecognizer (On-Device Only)",
            manifestOrSystemSetting = "android.permission.RECORD_AUDIO",
            purpose = "Streams audio strictly to on-device SpeechRecognizer during Push-to-Talk. Cloud fallback is blocked.",
            scopeLabel = "Runtime permission",
            status = PermissionStatus.DENIED,
            isSensitive = false,
            playPolicyNote = "Requested only when user initiates Push-to-Talk.",
        ),
        PermissionModule(
            id = "perm_notifications",
            title = "Foreground Service Notifications",
            androidApi = "NotificationManager (API 33+ POST_NOTIFICATIONS)",
            manifestOrSystemSetting = "android.permission.POST_NOTIFICATIONS",
            purpose = "Shows live model download progress and active Screen View status with Stop controls.",
            scopeLabel = "Automatic on Android 12; runtime on Android 13+",
            status = PermissionStatus.DENIED,
            isSensitive = false,
            playPolicyNote = "Ensures background downloads and MediaProjection are always visible.",
        ),
    )
}
