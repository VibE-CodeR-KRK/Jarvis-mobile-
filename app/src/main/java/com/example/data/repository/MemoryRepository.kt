package com.example.data.repository

import com.example.data.local.AgentAuditDao
import com.example.data.local.AgentAuditEntity
import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryFactDao
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.local.PreferenceDao
import com.example.data.local.PreferenceEntity
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStep
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.SensitivityLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

class MemoryRepository(
    private val conversationDao: ConversationDao,
    private val memoryFactDao: MemoryFactDao,
    private val preferenceDao: PreferenceDao,
    private val agentAuditDao: AgentAuditDao,
) {
    val conversations: Flow<List<ConversationEntity>> = conversationDao.observeConversations()
    val memoryFacts: Flow<List<MemoryFactEntity>> = memoryFactDao.observeAllMemories()
    val preferencesMap: Flow<Map<String, String>> = preferenceDao.observePreferences()
        .map { list -> list.associate { it.key to it.value } }

    val agentAudits: Flow<List<AgentActionLog>> = agentAuditDao.observeAll().map { rows ->
        rows.map { entity ->
            val steps = entity.stepsSummary
                .split("\n")
                .filter { it.isNotBlank() }
                .map { line ->
                    val parts = line.split("|")
                    AgentStep(
                        label = parts.getOrElse(0) { line },
                        detail = parts.getOrElse(1) { "" },
                        isDone = parts.getOrElse(2) { "false" }.toBooleanStrictOrNull() ?: false,
                    )
                }
            AgentActionLog(
                id = entity.id,
                title = entity.title,
                targetApp = entity.targetApp,
                description = entity.description,
                steps = steps,
                status = runCatching { AgentStepStatus.valueOf(entity.status) }.getOrDefault(AgentStepStatus.COMPLETED),
                sensitivity = runCatching { SensitivityLevel.valueOf(entity.sensitivity) }.getOrDefault(SensitivityLevel.READ_ONLY),
                timestampLabel = formatRelativeTimestamp(entity.createdAt),
                durationMs = entity.durationMs,
                confirmationPrompt = entity.confirmationPrompt,
            )
        }
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        conversationDao.observeMessagesForConversation(conversationId)

    fun searchMessages(query: String): Flow<List<MessageEntity>> {
        val fts = sanitizeFtsQuery(query)
        return conversationDao.searchMessagesFts(fts)
    }

    fun searchMemories(query: String): Flow<List<MemoryFactEntity>> {
        val fts = sanitizeFtsQuery(query)
        return if (fts.isBlank()) memoryFactDao.observeAllMemories()
        else memoryFactDao.searchMemoriesFts(fts)
    }

    /**
     * Retrieves relevant memory facts using stop-word-filtered FTS4 match, followed by pinned
     * user notes, recent unpinned user notes, and finally starter policy notes.
     */
    suspend fun retrieveRelevantMemories(prompt: String, limit: Int = 8): List<MemoryFactEntity> {
        val ftsQuery = sanitizeFtsQueryForRetrieval(prompt)
        val matched = if (ftsQuery.isNotBlank()) {
            runCatching { memoryFactDao.queryRelevantMemoriesFts(ftsQuery, limit) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val pinned = runCatching { memoryFactDao.getPinnedMemories(limit * 2) }.getOrDefault(emptyList())
        val recent = runCatching { memoryFactDao.getRecentMemories(limit * 3) }.getOrDefault(emptyList())

        val isStarter: (MemoryFactEntity) -> Boolean = { it.id in STARTER_MEMORY_IDS }
        val userMatched = matched.filterNot(isStarter)
        val userPinned = pinned.filterNot(isStarter)
        val userRecent = recent.filterNot(isStarter)
        val starterMatched = matched.filter(isStarter)
        val starterPinned = pinned.filter(isStarter)

        return (userMatched + userPinned + userRecent + starterMatched + starterPinned)
            .distinctBy { it.id }
            .take(limit)
    }

    suspend fun ensureSeeded() {
        val now = System.currentTimeMillis()
        val existingPrefs = preferencesMap.first()
        val starterMemoriesSeeded = existingPrefs[PREF_SEEDED_STARTER_MEMORIES] == "true" || existingPrefs.isNotEmpty()
        if (!starterMemoriesSeeded && memoryFactDao.countMemories() == 0) {
            memoryFactDao.insertAll(
                listOf(
                    MemoryFactEntity(
                        id = "mem-device-policy",
                        category = "CONTEXT",
                        keyLabel = "Hardware Constraints",
                        content = "Primary target: Xiaomi Mi 10T (Snapdragon 865, 8 GB physical LPDDR5 RAM, Android 12). Exclude virtual swap from RAM budgets.",
                        sourceConversationId = null,
                        createdAt = now - 60_000L,
                        isPinned = true,
                    ),
                    MemoryFactEntity(
                        id = "mem-offline-policy",
                        category = "PREFERENCE",
                        keyLabel = "Local-First Rule",
                        content = "Do not use remote cloud inference or cloud speech APIs. Require explicit user confirmation for sensitive agent actions.",
                        sourceConversationId = null,
                        createdAt = now - 30_000L,
                        isPinned = true,
                    ),
                )
            )
        }

        if (existingPrefs.isEmpty()) {
            preferenceDao.upsertAll(
                listOf(
                    PreferenceEntity(PREF_OFFLINE_ONLY, "true"),
                    PreferenceEntity(PREF_AUTO_UNLOAD_MINUTES, "10"),
                    PreferenceEntity(PREF_CONTEXT_WINDOW, "4096"),
                    PreferenceEntity(PREF_REQUIRE_AGENT_CONFIRM, "true"),
                    PreferenceEntity(PREF_DARK_THEME, "true"),
                    PreferenceEntity(PREF_KV_QUANT, "Q8_0"),
                    PreferenceEntity(PREF_MAX_MODEL_RAM_MB, "3800"),
                    PreferenceEntity(PREF_SEEDED_STARTER_MEMORIES, "true"),
                )
            )
        } else if (existingPrefs[PREF_SEEDED_STARTER_MEMORIES] != "true") {
            preferenceDao.upsertPreference(PreferenceEntity(PREF_SEEDED_STARTER_MEMORIES, "true"))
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

    suspend fun recordAgentAudit(log: AgentActionLog) {
        val serializedSteps = log.steps.joinToString("\n") { "${it.label}|${it.detail}|${it.isDone}" }
        agentAuditDao.upsert(
            AgentAuditEntity(
                id = log.id,
                title = log.title,
                targetApp = log.targetApp,
                description = log.description,
                stepsSummary = serializedSteps,
                status = log.status.name,
                sensitivity = log.sensitivity.name,
                confirmationPrompt = log.confirmationPrompt,
                durationMs = log.durationMs,
                createdAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun updateAgentAuditStatus(id: String, status: AgentStepStatus, durationMs: Int? = null) {
        agentAuditDao.updateStatus(id, status.name, durationMs)
    }

    suspend fun clearAllUserMemory() {
        conversationDao.deleteAllConversations()
        memoryFactDao.deleteAllMemories()
        agentAuditDao.deleteAll()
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
        const val PREF_MAX_MODEL_RAM_MB = "max_model_ram_mb"
        const val PREF_SEEDED_STARTER_MEMORIES = "seeded_starter_memories"

        val STARTER_MEMORY_IDS = setOf("mem-device-policy", "mem-offline-policy")

        private val RETRIEVAL_STOP_WORDS = setOf(
            "the", "and", "for", "from", "with", "that", "this", "what", "who", "when",
            "where", "why", "how", "does", "did", "can", "could", "will", "would", "should",
            "have", "has", "had", "are", "was", "were", "you", "your", "about", "into",
            "not", "but", "all", "any", "just", "know", "tell", "remember", "saved", "note",
            "notes", "fact", "facts", "please", "give", "say", "use", "using", "there", "their",
        )

        fun formatRelativeTimestamp(createdAt: Long): String {
            return runCatching {
                android.text.format.DateUtils.getRelativeTimeSpanString(createdAt).toString()
            }.getOrElse {
                val deltaSec = ((System.currentTimeMillis() - createdAt) / 1000L).coerceAtLeast(0L)
                when {
                    deltaSec < 60L -> "Just now"
                    deltaSec < 3600L -> "${deltaSec / 60L}m ago"
                    else -> "${deltaSec / 3600L}h ago"
                }
            }
        }

        fun sanitizeFtsQuery(raw: String): String {
            val tokens = raw
                .lowercase()
                .replace(Regex("[^a-z0-9_\\s]"), " ")
                .trim()
                .split(Regex("\\s+"))
                .filter { it.length >= 2 }
                .distinct()
                .take(6)
            return if (tokens.isEmpty()) "" else tokens.joinToString(" OR ") { "${it}*" }
        }

        fun sanitizeFtsQueryForRetrieval(raw: String): String {
            val tokens = raw
                .lowercase()
                .replace(Regex("[^a-z0-9_\\s]"), " ")
                .trim()
                .split(Regex("\\s+"))
                .filter { it.length >= 3 && it !in RETRIEVAL_STOP_WORDS }
                .distinct()
                .take(6)
            return if (tokens.isEmpty()) "" else tokens.joinToString(" OR ") { "${it}*" }
        }
    }
}
