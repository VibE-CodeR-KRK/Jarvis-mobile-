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
import com.example.memory.MemoryContextBuilder
import com.example.memory.SimpleDate
import com.example.memory.UserMemoryExtractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

data class MemorySaveUndoToken(
    val savedFact: MemoryFactEntity,
    val replacedFacts: List<MemoryFactEntity>,
)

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

    /**
     * Phase 3 prompt builder: always includes the user profile (name, birth date with computed
     * age, pinned facts) plus relevant unpinned facts, strictly bounded by [maxChars].
     */
    suspend fun buildPromptMemoryContext(
        prompt: String,
        today: SimpleDate = SimpleDate.today(),
        maxChars: Int = MemoryContextBuilder.MAX_MEMORY_CONTEXT_CHARS,
    ): List<MemoryFactEntity> {
        val allMemories = runCatching { memoryFactDao.observeAllMemories().first() }.getOrDefault(emptyList())
        val ftsQuery = sanitizeFtsQueryForRetrieval(prompt)
        val matched = if (ftsQuery.isNotBlank()) {
            runCatching { memoryFactDao.queryRelevantMemoriesFts(ftsQuery, 12) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return MemoryContextBuilder.selectForPrompt(
            allMemories = allMemories,
            relevantMemories = matched,
            today = today,
            maxChars = maxChars,
        )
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
                    PreferenceEntity(PREF_MEMORY_ENABLED, "true"),
                    PreferenceEntity(PREF_WEB_SEARCH_ENABLED, "false"),
                    PreferenceEntity(PREF_ONLINE_AI_ENABLED, "false"),
                    PreferenceEntity(PREF_SEEDED_STARTER_MEMORIES, "true"),
                )
            )
        } else {
            if (existingPrefs[PREF_SEEDED_STARTER_MEMORIES] != "true") {
                preferenceDao.upsertPreference(PreferenceEntity(PREF_SEEDED_STARTER_MEMORIES, "true"))
            }
            if (!existingPrefs.containsKey(PREF_MEMORY_ENABLED)) {
                preferenceDao.upsertPreference(PreferenceEntity(PREF_MEMORY_ENABLED, "true"))
            }
            if (!existingPrefs.containsKey(PREF_WEB_SEARCH_ENABLED)) {
                preferenceDao.upsertPreference(PreferenceEntity(PREF_WEB_SEARCH_ENABLED, "false"))
            }
            if (!existingPrefs.containsKey(PREF_ONLINE_AI_ENABLED)) {
                preferenceDao.upsertPreference(PreferenceEntity(PREF_ONLINE_AI_ENABLED, "false"))
            }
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
        sourceNote: String = "",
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
                sourceNote = sourceNote,
            )
        )
        conversationDao.touchConversation(conversationId, now)
    }

    suspend fun addMemoryFact(
        category: String,
        keyLabel: String,
        content: String,
        isPinned: Boolean = false,
        sourceConversationId: String? = null,
    ): MemoryFactEntity {
        val entity = MemoryFactEntity(
            id = "mem-${UUID.randomUUID().toString().take(8)}",
            category = category,
            keyLabel = keyLabel.trim(),
            content = content.trim(),
            sourceConversationId = sourceConversationId,
            createdAt = System.currentTimeMillis(),
            isPinned = isPinned,
        )
        memoryFactDao.insertMemory(entity)
        return entity
    }

    /**
     * Inserts a new memory fact and removes older user facts sharing the same normalized keyLabel.
     * When [replaceAgeEntry] is true (a full birth date with year was saved), any older static
     * Age entry is also replaced so computed age stays authoritative.
     * Returns null when the exact same keyLabel and content are already saved.
     */
    suspend fun upsertFactReplacingSameKey(
        category: String,
        keyLabel: String,
        content: String,
        sourceConversationId: String? = null,
        isPinned: Boolean = false,
        replaceAgeEntry: Boolean = false,
    ): MemorySaveUndoToken? {
        val cleanKey = keyLabel.trim()
        val cleanContent = content.trim()
        if (cleanKey.isBlank() || cleanContent.isBlank()) return null

        val existingAll = memoryFactDao.observeAllMemories().first()
        val sameSlot = existingAll.filter { fact ->
            fact.id !in STARTER_MEMORY_IDS &&
                fact.keyLabel.trim().equals(cleanKey, ignoreCase = true)
        }
        val redundantAge = if (replaceAgeEntry) {
            existingAll.filter { fact ->
                fact.id !in STARTER_MEMORY_IDS &&
                    fact.keyLabel.trim().equals(UserMemoryExtractor.KEY_AGE, ignoreCase = true)
            }
        } else {
            emptyList()
        }

        // Skip duplicate save if the exact fact is already present and no stale Age row remains.
        if (sameSlot.size == 1 &&
            redundantAge.isEmpty() &&
            sameSlot.first().content.trim().equals(cleanContent, ignoreCase = true)
        ) {
            return null
        }

        val replaced = (sameSlot + redundantAge).distinctBy { it.id }
        val saved = MemoryFactEntity(
            id = "mem-${UUID.randomUUID().toString().take(8)}",
            category = category,
            keyLabel = cleanKey,
            content = cleanContent,
            sourceConversationId = sourceConversationId,
            createdAt = System.currentTimeMillis(),
            isPinned = isPinned || sameSlot.any { it.isPinned },
        )
        replaced.forEach { old -> memoryFactDao.deleteMemoryById(old.id) }
        memoryFactDao.insertMemory(saved)
        return MemorySaveUndoToken(savedFact = saved, replacedFacts = replaced)
    }

    suspend fun undoMemorySave(token: MemorySaveUndoToken) {
        memoryFactDao.deleteMemoryById(token.savedFact.id)
        if (token.replacedFacts.isNotEmpty()) {
            memoryFactDao.insertAll(token.replacedFacts)
        }
    }

    suspend fun updateMemoryFact(
        id: String,
        category: String,
        keyLabel: String,
        content: String,
        isPinned: Boolean,
    ) {
        val existing = memoryFactDao.observeAllMemories().first().firstOrNull { it.id == id } ?: return
        memoryFactDao.insertMemory(
            existing.copy(
                category = category,
                keyLabel = keyLabel.trim(),
                content = content.trim(),
                isPinned = isPinned,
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
        const val PREF_MEMORY_ENABLED = "memory_enabled"
        const val PREF_WEB_SEARCH_ENABLED = "web_search_enabled"
        const val PREF_ONLINE_AI_ENABLED = "online_ai_enabled"
        const val PREF_ONLINE_BASE_URL = "online_base_url"
        const val PREF_ONLINE_CHAT_MODEL = "online_chat_model"
        const val PREF_ONLINE_IMAGE_MODEL = "online_image_model"
        const val PREF_ONLINE_CONSENT_ACK = "online_consent_acknowledged"
        const val PREF_ONLINE_INCLUDE_MEMORIES = "online_include_memories_approved"
        const val PREF_SELECTED_TTS_VOICE = "selected_tts_voice_id"
        const val PREF_SEEDED_STARTER_MEMORIES = "seeded_starter_memories"
        const val PREF_LAST_LOADED_MODEL_ID = "last_loaded_model_id"
        const val PREF_VISION_MMPROJ_PATH = "vision_mmproj_path"
        const val PREF_VISION_MMPROJ_NAME = "vision_mmproj_name"
        const val PREF_PERSONA_PRESET = "persona_preset"
        const val PREF_CUSTOM_SYSTEM_INSTRUCTIONS = "custom_system_instructions"
        const val PREF_ONLINE_PROVIDERS_JSON = "online_providers_json"
        const val PREF_ONLINE_ACTIVE_PROVIDER_ID = "online_active_provider_id"
        const val PREF_IMAGE_GEN_BASE_URL = "image_gen_base_url"
        const val PREF_IMAGE_GEN_MODEL = "image_gen_model"
        const val PREF_SPEECH_SPEED_PERCENT = "speech_speed_percent"
        const val PREF_ONLINE_TTS_ENABLED = "online_tts_enabled"
        const val PREF_ONLINE_TTS_BASE_URL = "online_tts_base_url"
        const val PREF_ONLINE_TTS_MODEL = "online_tts_model"
        const val PREF_ONLINE_TTS_VOICE = "online_tts_voice"
        const val PREF_WAKE_WORD_CONSENT_ACK = "wake_word_consent_acknowledged"

        val STARTER_MEMORY_IDS = setOf("mem-device-policy", "mem-offline-policy")

        fun exportMemoriesAsJson(
            memories: List<MemoryFactEntity>,
            includeStarterPolicyNotes: Boolean = false,
        ): String {
            val filtered = if (includeStarterPolicyNotes) {
                memories
            } else {
                memories.filterNot { it.id in STARTER_MEMORY_IDS }
            }
            val sb = StringBuilder()
            sb.append("{\n")
            sb.append("  \"format\": \"palm-memory-v1\",\n")
            sb.append("  \"count\": ${filtered.size},\n")
            sb.append("  \"memories\": [")
            if (filtered.isNotEmpty()) sb.append("\n")
            filtered.forEachIndexed { idx, fact ->
                sb.append("    {\n")
                sb.append("      \"category\": \"${escapeJson(fact.category)}\",\n")
                sb.append("      \"label\": \"${escapeJson(fact.keyLabel)}\",\n")
                sb.append("      \"content\": \"${escapeJson(fact.content)}\",\n")
                sb.append("      \"pinned\": ${fact.isPinned},\n")
                sb.append("      \"createdAt\": ${fact.createdAt}\n")
                sb.append("    }")
                if (idx < filtered.lastIndex) sb.append(",")
                sb.append("\n")
            }
            if (filtered.isNotEmpty()) sb.append("  ")
            sb.append("]\n}\n")
            return sb.toString()
        }

        private fun escapeJson(value: String): String = buildString {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append(String.format("\\u%04x", ch.code)) else append(ch)
                }
            }
        }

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

        private val SPELLING_EQUIVALENTS = mapOf(
            "favourite" to "favorite",
            "favorite" to "favourite",
            "colour" to "color",
            "color" to "colour",
            "organisation" to "organization",
            "organization" to "organisation",
        )

        fun sanitizeFtsQueryForRetrieval(raw: String): String {
            val baseTokens = raw
                .lowercase()
                .replace(Regex("[^a-z0-9_\\s]"), " ")
                .trim()
                .split(Regex("\\s+"))
                .filter { it.length >= 3 && it !in RETRIEVAL_STOP_WORDS }
                .distinct()
            val expanded = baseTokens
                .flatMap { token ->
                    val alt = SPELLING_EQUIVALENTS[token]
                    if (alt != null) listOf(token, alt) else listOf(token)
                }
                .distinct()
                .take(8)
            return if (expanded.isEmpty()) "" else expanded.joinToString(" OR ") { "${it}*" }
        }
    }
}
