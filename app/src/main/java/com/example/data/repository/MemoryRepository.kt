package com.example.data.repository

import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryFactDao
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.local.PreferenceDao
import com.example.data.local.PreferenceEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class MemoryRepository(
    private val conversationDao: ConversationDao,
    private val memoryFactDao: MemoryFactDao,
    private val preferenceDao: PreferenceDao,
) {
    val conversations: Flow<List<ConversationEntity>> = conversationDao.observeConversations()
    val memoryFacts: Flow<List<MemoryFactEntity>> = memoryFactDao.observeAllMemories()
    val preferencesMap: Flow<Map<String, String>> = preferenceDao.observePreferences()
        .map { list -> list.associate { it.key to it.value } }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        conversationDao.observeMessagesForConversation(conversationId)

    fun searchMessages(query: String): Flow<List<MessageEntity>> =
        conversationDao.searchMessages(query)

    fun searchMemories(query: String): Flow<List<MemoryFactEntity>> =
        if (query.isBlank()) memoryFactDao.observeAllMemories()
        else memoryFactDao.searchMemories(query)

    suspend fun ensureSeeded() {
        val now = System.currentTimeMillis()
        if (conversationDao.countConversations() == 0) {
            val conv1Id = "conv-mi10t-quant"
            val conv2Id = "conv-agent-check"
            conversationDao.insertConversation(
                ConversationEntity(
                    id = conv1Id,
                    title = "Mi 10T Quantization & RAM Budget",
                    modelId = "qwen25-3b-q4km",
                    createdAt = now - 3_600_000L,
                    updatedAt = now - 1_800_000L,
                    isPinned = true,
                )
            )
            conversationDao.insertConversation(
                ConversationEntity(
                    id = conv2Id,
                    title = "Screen Context & Accessibility Plan",
                    modelId = "gemma2-2b-it-int4",
                    createdAt = now - 7_200_000L,
                    updatedAt = now - 5_400_000L,
                    isPinned = false,
                )
            )

            conversationDao.insertMessage(
                MessageEntity(
                    id = "msg-1",
                    conversationId = conv1Id,
                    role = "USER",
                    content = "Which quantized model fits safely in 8 GB physical RAM on my Mi 10T without hitting swap?",
                    modelName = "Qwen 2.5 3B Instruct",
                    backendName = "llama.cpp",
                    tokensPerSec = 0f,
                    ttftMs = 0,
                    tokenCount = 19,
                    createdAt = now - 3_500_000L,
                    isSimulatedRuntime = false,
                )
            )
            conversationDao.insertMessage(
                MessageEntity(
                    id = "msg-2",
                    conversationId = conv1Id,
                    role = "ASSISTANT",
                    content = "[Prototype Sample — Qwen 2.5 3B Q4_K_M via llama.cpp]\n\n" +
                        "With MIUI + Android 12 reserving ~2.6 GB, your Mi 10T has ~5.4 GB of clean physical RAM headroom. " +
                        "Qwen 2.5 3B Q4_K_M uses ~2.45 GB including a 4096-token KV cache, leaving ~2.9 GB free so MIUI won't thrash zRAM swap.\n\n" +
                        "For Adreno 650 GPU acceleration, Gemma 2 2B IT INT4 (.task) via LiteRT-LM is also optimal at ~1.95 GB.",
                    modelName = "Qwen 2.5 3B Instruct",
                    backendName = "llama.cpp",
                    tokensPerSec = 18.4f,
                    ttftMs = 270,
                    tokenCount = 74,
                    createdAt = now - 3_490_000L,
                    isSimulatedRuntime = true,
                )
            )
            conversationDao.insertMessage(
                MessageEntity(
                    id = "msg-3",
                    conversationId = conv2Id,
                    role = "USER",
                    content = "How will JARVIS inspect my screen without sending frames to a server?",
                    modelName = "Gemma 2 2B IT",
                    backendName = "LiteRT-LM",
                    tokensPerSec = 0f,
                    ttftMs = 0,
                    tokenCount = 14,
                    createdAt = now - 7_100_000L,
                    isSimulatedRuntime = false,
                )
            )
            conversationDao.insertMessage(
                MessageEntity(
                    id = "msg-4",
                    conversationId = conv2Id,
                    role = "ASSISTANT",
                    content = "[Prototype Sample — Gemma 2 2B IT via LiteRT-LM]\n\n" +
                        "Screen Intelligence uses Android's explicit MediaProjection permission with a visible Foreground Service indicator. " +
                        "Captured frames stay in volatile RAM, pass through local UI/OCR extraction, and feed directly into the loaded local model.",
                    modelName = "Gemma 2 2B IT",
                    backendName = "LiteRT-LM",
                    tokensPerSec = 23.1f,
                    ttftMs = 190,
                    tokenCount = 46,
                    createdAt = now - 7_090_000L,
                    isSimulatedRuntime = true,
                )
            )
        }

        if (memoryFactDao.countMemories() == 0) {
            memoryFactDao.insertAll(
                listOf(
                    MemoryFactEntity(
                        id = "mem-1",
                        category = "CONTEXT",
                        keyLabel = "Primary Test Device",
                        content = "Xiaomi Mi 10T · Snapdragon 865 · 8 GB physical RAM (+5 GB virtual) · Android 12 MIUI.",
                        sourceConversationId = "conv-mi10t-quant",
                        createdAt = now - 3_400_000L,
                        isPinned = true,
                    ),
                    MemoryFactEntity(
                        id = "mem-2",
                        category = "PREFERENCE",
                        keyLabel = "Inference Policy",
                        content = "Local-first execution only. Never fall back silently to remote cloud endpoints.",
                        sourceConversationId = null,
                        createdAt = now - 3_000_000L,
                        isPinned = true,
                    ),
                    MemoryFactEntity(
                        id = "mem-3",
                        category = "WORKFLOW",
                        keyLabel = "Agent Guardrail",
                        content = "Require explicit confirmation sheet before AccessibilityService sends messages or modifies system toggles.",
                        sourceConversationId = "conv-agent-check",
                        createdAt = now - 2_400_000L,
                        isPinned = false,
                    ),
                    MemoryFactEntity(
                        id = "mem-4",
                        category = "FACT",
                        keyLabel = "Runtime Formats",
                        content = "LiteRT-LM loads .task/.tflite bundles; llama.cpp loads .gguf weights. Keep separate catalogs.",
                        sourceConversationId = "conv-mi10t-quant",
                        createdAt = now - 1_200_000L,
                        isPinned = false,
                    ),
                )
            )
        }

        if (preferenceDao.countPreferences() == 0) {
            preferenceDao.upsertAll(
                listOf(
                    PreferenceEntity(PREF_OFFLINE_ONLY, "true"),
                    PreferenceEntity(PREF_AUTO_UNLOAD_MINUTES, "10"),
                    PreferenceEntity(PREF_CONTEXT_WINDOW, "4096"),
                    PreferenceEntity(PREF_REQUIRE_AGENT_CONFIRM, "true"),
                    PreferenceEntity(PREF_DARK_THEME, "true"),
                    PreferenceEntity(PREF_KV_QUANT, "Q8_0"),
                )
            )
        }
    }

    suspend fun createConversation(title: String, modelId: String): String {
        val id = "conv-${UUID.randomUUID().toString().take(8)}"
        val now = System.currentTimeMillis()
        conversationDao.insertConversation(
            ConversationEntity(
                id = id,
                title = title,
                modelId = modelId,
                createdAt = now,
                updatedAt = now,
                isPinned = false,
            )
        )
        return id
    }

    suspend fun appendMessage(
        conversationId: String,
        role: String,
        content: String,
        modelName: String,
        backendName: String,
        tokensPerSec: Float,
        ttftMs: Int,
        tokenCount: Int,
        isSimulatedRuntime: Boolean,
    ) {
        val now = System.currentTimeMillis()
        conversationDao.insertMessage(
            MessageEntity(
                id = "msg-${UUID.randomUUID().toString().take(8)}",
                conversationId = conversationId,
                role = role,
                content = content,
                modelName = modelName,
                backendName = backendName,
                tokensPerSec = tokensPerSec,
                ttftMs = ttftMs,
                tokenCount = tokenCount,
                createdAt = now,
                isSimulatedRuntime = isSimulatedRuntime,
            )
        )
        conversationDao.touchConversation(conversationId, now)
    }

    suspend fun addMemoryFact(category: String, keyLabel: String, content: String) {
        memoryFactDao.insertMemory(
            MemoryFactEntity(
                id = "mem-${UUID.randomUUID().toString().take(8)}",
                category = category,
                keyLabel = keyLabel.trim(),
                content = content.trim(),
                sourceConversationId = null,
                createdAt = System.currentTimeMillis(),
                isPinned = false,
            )
        )
    }

    suspend fun toggleMemoryPin(id: String, currentPinned: Boolean) {
        memoryFactDao.setPinned(id, !currentPinned)
    }

    suspend fun deleteMemory(id: String) {
        memoryFactDao.deleteMemoryById(id)
    }

    suspend fun deleteConversation(id: String) {
        conversationDao.deleteConversationById(id)
    }

    suspend fun clearAllUserMemory() {
        conversationDao.deleteAllConversations()
        memoryFactDao.deleteAllMemories()
    }

    suspend fun setPreference(key: String, value: String) {
        preferenceDao.upsertPreference(PreferenceEntity(key, value))
    }

    companion object {
        const val PREF_OFFLINE_ONLY = "offline_only"
        const val PREF_AUTO_UNLOAD_MINUTES = "auto_unload_minutes"
        const val PREF_CONTEXT_WINDOW = "context_window"
        const val PREF_REQUIRE_AGENT_CONFIRM = "require_agent_confirm"
        const val PREF_DARK_THEME = "dark_theme"
        const val PREF_KV_QUANT = "kv_quant"
    }
}
