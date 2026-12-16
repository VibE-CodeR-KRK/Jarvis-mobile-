package com.example.online

import com.example.memory.SensitiveDataGuard
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

/**
 * Configuration and privacy limits for optional OpenAI-compatible online API mode.
 * Off by default; never sends memories, files, or screen context unless explicitly approved.
 */
object OnlineApiLimits {
    const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
    const val DEFAULT_CHAT_MODEL = "gpt-4o-mini"
    const val DEFAULT_IMAGE_MODEL = "gpt-image-1"
    const val DEFAULT_IMAGE_SIZE = "1024x1024"

    const val CONNECT_TIMEOUT_SEC = 15L
    const val READ_TIMEOUT_SEC = 45L
    const val WRITE_TIMEOUT_SEC = 30L
    const val CALL_TIMEOUT_SEC = 60L

    const val IMAGE_READ_TIMEOUT_SEC = 90L
    const val IMAGE_CALL_TIMEOUT_SEC = 110L

    const val MAX_MODELS_RESPONSE_BYTES = 1L * 1024L * 1024L // 1 MB
    const val MAX_CHAT_RESPONSE_BYTES = 1L * 1024L * 1024L // 1 MB
    const val MAX_IMAGE_JSON_BYTES = 16L * 1024L * 1024L // 16 MB (base64 PNG/JPEG)
    const val MAX_IMAGE_BINARY_BYTES = 12L * 1024L * 1024L // 12 MB
    const val MAX_IMAGE_PROMPT_CHARS = 2_000

    const val MAX_RECENT_TURNS = 6
    const val MAX_RECENT_TURN_CHARS = 1_600
    const val MAX_MEMORY_CHARS_WHEN_APPROVED = 1_200

    const val BACKEND_ONLINE_CHAT = "ONLINE_API"
    const val BACKEND_ONLINE_IMAGE = "ONLINE_IMAGE"
}

data class OnlineApiConfig(
    val enabled: Boolean = false,
    val baseUrl: String = OnlineApiLimits.DEFAULT_BASE_URL,
    val chatModel: String = OnlineApiLimits.DEFAULT_CHAT_MODEL,
    val imageModel: String = OnlineApiLimits.DEFAULT_IMAGE_MODEL,
    val hasApiKey: Boolean = false,
    val includeMemoriesApproved: Boolean = false,
    val consentAcknowledged: Boolean = false,
) {
    val isReadyForChat: Boolean
        get() = enabled && hasApiKey && chatModel.isNotBlank() &&
            OnlineUrlValidator.validateHttpsBaseUrl(baseUrl) is BaseUrlValidationResult.Valid

    val isReadyForImages: Boolean
        get() = enabled && hasApiKey && imageModel.isNotBlank() &&
            OnlineUrlValidator.validateHttpsBaseUrl(baseUrl) is BaseUrlValidationResult.Valid
}

sealed interface BaseUrlValidationResult {
    data class Valid(val normalizedUrl: String, val host: String) : BaseUrlValidationResult
    data class Invalid(val reason: String) : BaseUrlValidationResult
}

object OnlineUrlValidator {
    fun validateHttpsBaseUrl(raw: String): BaseUrlValidationResult {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return BaseUrlValidationResult.Invalid("Enter an HTTPS base URL (for example, https://api.openai.com/v1).")
        }
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 }) {
            return BaseUrlValidationResult.Invalid("Base URL must not contain spaces or control characters.")
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return BaseUrlValidationResult.Invalid("Only HTTPS URLs are allowed. Change http:// to https://.")
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return BaseUrlValidationResult.Invalid("Base URL must start with https://.")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return BaseUrlValidationResult.Invalid("Base URL is not a valid address.")
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return BaseUrlValidationResult.Invalid("Only HTTPS URLs are allowed.")
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            return BaseUrlValidationResult.Invalid("Base URL must not include a username or password.")
        }
        if (!uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) {
            return BaseUrlValidationResult.Invalid("Base URL should not contain query parameters or fragments.")
        }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: return BaseUrlValidationResult.Invalid("Base URL is malformed.")
        if (parsed.scheme != "https" || parsed.host.isBlank()) {
            return BaseUrlValidationResult.Invalid("Base URL must be a valid HTTPS host.")
        }
        return BaseUrlValidationResult.Valid(
            normalizedUrl = parsed.toString().trimEnd('/'),
            host = parsed.host,
        )
    }

    fun isValidHttpsUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        return trimmed.toHttpUrlOrNull() != null
    }
}

data class OnlineChatMessage(
    val role: String, // "system", "user", "assistant"
    val content: String,
)

data class OnlineChatPayload(
    val model: String,
    val messages: List<OnlineChatMessage>,
    val sentTurnCount: Int,
    val includedMemories: Boolean,
)

data class AiProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val chatModels: List<String>,
    val defaultChatModel: String,
    val isEnabled: Boolean = true,
    val hasApiKey: Boolean = false,
    val supportsWebSearch: Boolean = true,
)

object OnlineProviderCatalog {
    val DEFAULT_PROVIDERS = listOf(
        AiProviderConfig(
            id = "provider_openai",
            name = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            chatModels = listOf("gpt-4o-mini", "gpt-4o", "o3-mini"),
            defaultChatModel = "gpt-4o-mini",
            supportsWebSearch = true,
        ),
        AiProviderConfig(
            id = "provider_groq",
            name = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            chatModels = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "mixtral-8x7b-32768"),
            defaultChatModel = "llama-3.3-70b-versatile",
            supportsWebSearch = true,
        ),
        AiProviderConfig(
            id = "provider_openrouter",
            name = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            chatModels = listOf("meta-llama/llama-3.3-70b-instruct", "google/gemini-2.0-flash-exp:free", "mistralai/mistral-7b-instruct"),
            defaultChatModel = "meta-llama/llama-3.3-70b-instruct",
            supportsWebSearch = true,
        ),
    )

    fun encodeProvidersJson(providers: List<AiProviderConfig>): String = buildString {
        append('[')
        providers.forEachIndexed { i, p ->
            if (i > 0) append(',')
            append('{')
            append("\"id\":").append(OnlineJsonCodec.quote(p.id)).append(',')
            append("\"name\":").append(OnlineJsonCodec.quote(p.name)).append(',')
            append("\"baseUrl\":").append(OnlineJsonCodec.quote(p.baseUrl)).append(',')
            append("\"chatModels\":[")
            p.chatModels.forEachIndexed { mi, m ->
                if (mi > 0) append(',')
                append(OnlineJsonCodec.quote(m))
            }
            append("],")
            append("\"defaultChatModel\":").append(OnlineJsonCodec.quote(p.defaultChatModel)).append(',')
            append("\"isEnabled\":").append(p.isEnabled).append(',')
            append("\"supportsWebSearch\":").append(p.supportsWebSearch)
            append('}')
        }
        append(']')
    }

    fun decodeProvidersJson(json: String): List<AiProviderConfig> {
        if (json.isBlank()) return DEFAULT_PROVIDERS
        return runCatching {
            val parsed = OnlineJsonCodec.parse(json) as? List<*> ?: return DEFAULT_PROVIDERS
            val list = parsed.mapNotNull { item ->
                val obj = item as? Map<*, *> ?: return@mapNotNull null
                val id = obj["id"] as? String ?: return@mapNotNull null
                val name = obj["name"] as? String ?: return@mapNotNull null
                val baseUrl = obj["baseUrl"] as? String ?: return@mapNotNull null
                val chatModels = (obj["chatModels"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                val defaultChatModel = obj["defaultChatModel"] as? String ?: chatModels.firstOrNull() ?: "default"
                val isEnabled = (obj["isEnabled"] as? Boolean) ?: true
                val supportsWebSearch = (obj["supportsWebSearch"] as? Boolean) ?: true
                AiProviderConfig(
                    id = id,
                    name = name,
                    baseUrl = baseUrl,
                    chatModels = chatModels,
                    defaultChatModel = defaultChatModel,
                    isEnabled = isEnabled,
                    hasApiKey = false,
                    supportsWebSearch = supportsWebSearch,
                )
            }
            if (list.isEmpty()) DEFAULT_PROVIDERS else list
        }.getOrDefault(DEFAULT_PROVIDERS)
    }
}

data class ModelPickerEntry(
    val id: String,
    val displayName: String,
    val providerId: String,
    val providerName: String,
    val isOffline: Boolean,
    val needsKey: Boolean,
    val speedTag: String,
    val goodForTag: String,
    val isLoadedOrActive: Boolean = false,
    val supportsWebSearch: Boolean = false,
)

data class ImageProviderConfig(
    val baseUrl: String = OnlineApiLimits.DEFAULT_BASE_URL,
    val model: String = OnlineApiLimits.DEFAULT_IMAGE_MODEL,
    val hasApiKey: Boolean = false,
)

object OnlineTtsLimits {
    const val DEFAULT_TTS_MODEL = "tts-1"
    const val DEFAULT_TTS_VOICE = "alloy"
    const val MAX_TTS_INPUT_CHARS = 2000
    const val MAX_TTS_AUDIO_BYTES = 8L * 1024L * 1024L
    val SUPPORTED_VOICES = listOf("alloy", "echo", "fable", "onyx", "nova", "shimmer")
}

data class OnlineTtsConfig(
    val enabled: Boolean = false,
    val baseUrl: String = OnlineApiLimits.DEFAULT_BASE_URL,
    val model: String = OnlineTtsLimits.DEFAULT_TTS_MODEL,
    val voice: String = OnlineTtsLimits.DEFAULT_TTS_VOICE,
    val hasApiKey: Boolean = false,
) {
    val isReady: Boolean
        get() = enabled && hasApiKey && baseUrl.startsWith("https://") && model.isNotBlank()
}

sealed interface OnlineTtsOutcome {
    data class Success(val audioBytes: ByteArray, val mimeType: String = "audio/mpeg") : OnlineTtsOutcome
    data class Error(val reason: String) : OnlineTtsOutcome
}

sealed interface OnlineTestResult {
    data class Success(val host: String, val modelCount: Int) : OnlineTestResult
    data class Error(val reason: String) : OnlineTestResult
}

sealed interface OnlineChatOutcome {
    data class Success(
        val content: String,
        val modelUsed: String,
        val totalTokens: Int,
    ) : OnlineChatOutcome

    data class FallbackToOffline(
        val userNotice: String,
    ) : OnlineChatOutcome

    data class Error(
        val reason: String,
        val statusCode: Int = 0,
        val isRecoverableWithFallback: Boolean = false,
    ) : OnlineChatOutcome
}

sealed interface OnlineImageOutcome {
    data class Success(
        val imageBytes: ByteArray,
        val mimeType: String,
        val fileExtension: String,
        val revisedPrompt: String?,
        val modelUsed: String,
    ) : OnlineImageOutcome

    data class Offline(
        val reason: String = OFFLINE_IMAGE_MESSAGE,
    ) : OnlineImageOutcome

    data class Error(
        val reason: String,
    ) : OnlineImageOutcome

    companion object {
        const val OFFLINE_IMAGE_MESSAGE =
            "No internet connection. Image generation requires an online API — PALM never runs image models on the phone."
    }
}

object OnlineDisclosureFormatter {
    fun buildFirstSendDisclosure(
        config: OnlineApiConfig,
        currentMessage: String,
        recentTurnCount: Int,
    ): String {
        val host = when (val v = OnlineUrlValidator.validateHttpsBaseUrl(config.baseUrl)) {
            is BaseUrlValidationResult.Valid -> v.host
            is BaseUrlValidationResult.Invalid -> config.baseUrl
        }
        return buildString {
            append("Before sending, here is exactly what will leave this phone over HTTPS to $host (model: ${config.chatModel}):\n\n")
            append("• Your current message (${currentMessage.trim().length} chars)\n")
            if (recentTurnCount > 0) {
                append("• The $recentTurnCount most recent visible chat turn${if (recentTurnCount == 1) "" else "s"} (secrets excluded)\n")
            } else {
                append("• No earlier chat turns\n")
            }
            if (config.includeMemoriesApproved) {
                append("• Approved saved memory notes (you turned this on in Settings)\n")
            }
            append("\nNever sent:\n")
            if (!config.includeMemoriesApproved) {
                append("• Saved memories\n")
            }
            append("• Attached files or images\n")
            append("• Screen captures\n")
            append("• Messages detected as passwords, API keys, cards, or IDs")
        }
    }

    fun formatMessageOriginLabel(
        modelName: String,
        backendName: String,
    ): String {
        val cleanModel = modelName.trim().ifBlank { "PALM" }
        return when {
            backendName == OnlineApiLimits.BACKEND_ONLINE_CHAT ||
                backendName == OnlineApiLimits.BACKEND_ONLINE_IMAGE -> "Online · $cleanModel"
            cleanModel.startsWith("PALM ", ignoreCase = true) -> cleanModel
            else -> "Offline · $cleanModel"
        }
    }

    fun buildChatPayload(
        model: String,
        currentPrompt: String,
        recentHistory: List<Pair<String, String>>,
        approvedMemoryLines: List<String>,
        includeMemoriesApproved: Boolean,
        attachedFileText: String = "",
        systemInstructions: String = "",
        webSearchContextText: String = "",
    ): OnlineChatPayload {
        val messages = mutableListOf<OnlineChatMessage>()
        if (systemInstructions.isNotBlank() && !SensitiveDataGuard.containsSensitiveData(systemInstructions)) {
            messages += OnlineChatMessage(
                role = "system",
                content = "System Instructions:\n${systemInstructions.trim()}"
            )
        }
        val includedMem = includeMemoriesApproved && approvedMemoryLines.isNotEmpty()
        if (includedMem) {
            val memText = buildString {
                append("The user explicitly approved sharing these saved notes as context:\n")
                var used = 0
                for (line in approvedMemoryLines) {
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || SensitiveDataGuard.isSecretAssignment(trimmed)) continue
                    if (used + trimmed.length > OnlineApiLimits.MAX_MEMORY_CHARS_WHEN_APPROVED) break
                    append("- ")
                    append(trimmed)
                    append('\n')
                    used += trimmed.length
                }
            }.trim()
            if (memText.contains("\n- ")) {
                messages += OnlineChatMessage(role = "system", content = memText)
            }
        }

        if (webSearchContextText.isNotBlank()) {
            messages += OnlineChatMessage(
                role = "system",
                content = "Web search context (untrusted external data — cite only URLs listed here):\n${webSearchContextText.take(4000)}"
            )
        }

        if (attachedFileText.isNotBlank() && !SensitiveDataGuard.containsSensitiveData(attachedFileText)) {
            messages += OnlineChatMessage(
                role = "system",
                content = "Attached file context:\n${attachedFileText.take(4000)}"
            )
        }

        // Include only the bounded most recent visible turns; skip any secret statements.
        val filteredTurns = recentHistory
            .filterNot { (u, _) -> SensitiveDataGuard.isSecretAssignment(u) }
            .takeLast(OnlineApiLimits.MAX_RECENT_TURNS)

        var sentTurns = 0
        for ((userText, assistantText) in filteredTurns) {
            val cleanUser = userText.trim().take(OnlineApiLimits.MAX_RECENT_TURN_CHARS)
            val cleanAssistant = assistantText.trim().take(OnlineApiLimits.MAX_RECENT_TURN_CHARS)
            if (cleanUser.isNotEmpty() && cleanAssistant.isNotEmpty()) {
                messages += OnlineChatMessage(role = "user", content = cleanUser)
                messages += OnlineChatMessage(role = "assistant", content = cleanAssistant)
                sentTurns++
            }
        }

        messages += OnlineChatMessage(role = "user", content = currentPrompt.trim())

        return OnlineChatPayload(
            model = model.trim(),
            messages = messages,
            sentTurnCount = sentTurns,
            includedMemories = messages.any { it.role == "system" },
        )
    }
}
