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
 * Curated architectural reference catalog.
 * Does NOT fabricate download URLs, SHA-256 digests, or pre-installed status:
 * users supply a verified HTTPS URL + SHA-256 or import a local .gguf via Android SAF.
 */
object JarvisSampleCatalog {

    data class CatalogMetadata(
        val architecture: String,
        val license: String,
        val modelCardUrl: String,
        val compatibilitySummary: String,
    )

    private val metadataOverlay: Map<String, CatalogMetadata> = mapOf(
        "qwen25-1.5b-q4km" to CatalogMetadata(
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct",
            compatibilitySummary = "Recommended V1 baseline for Mi 10T (8 GB physical RAM).",
        ),
        "qwen25-3b-q4km" to CatalogMetadata(
            architecture = "qwen2",
            license = "Qwen Research License",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct",
            compatibilitySummary = "Compatible on 8 GB devices; close heavy background apps.",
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

    fun metadataFor(modelId: String): CatalogMetadata? = metadataOverlay[modelId]

    fun initialModels(): List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "qwen25-1.5b-q4km",
            displayName = "Qwen 2.5 1.5B Instruct",
            family = ModelFamily.QWEN,
            parameterCount = "1.5B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 1.05f,
            estimatedRamGb = 1.45f,
            contextWindow = 4096,
            tpsEstimateNote = "Primary Mi 10T baseline benchmark target",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Smallest recommended Mi 10T bring-up target for llama.cpp CPU baseline validation.",
            architecture = "qwen2",
            license = "Apache-2.0",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct",
            compatibilitySummary = "Recommended V1 baseline for Mi 10T (8 GB physical RAM).",
        ),
        LocalModelSpec(
            id = "qwen25-3b-q4km",
            displayName = "Qwen 2.5 3B Instruct",
            family = ModelFamily.QWEN,
            parameterCount = "3.1B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 1.98f,
            estimatedRamGb = 2.55f,
            contextWindow = 4096,
            tpsEstimateNote = "Measure on Mi 10T after 1.5B baseline",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Target daily assistant model; monitor MIUI physical RAM headroom during multitasking.",
            architecture = "qwen2",
            license = "Qwen Research License",
            modelCardUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct",
            compatibilitySummary = "Compatible on 8 GB devices; close heavy background apps.",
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
