package com.example

import android.content.ComponentCallbacks2
import com.example.data.local.AgentAuditDao
import com.example.data.local.AgentAuditEntity
import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryFactDao
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.local.PreferenceDao
import com.example.data.local.PreferenceEntity
import com.example.data.repository.JarvisSampleCatalog
import com.example.data.repository.MemoryRepository
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStep
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.RamBudget
import com.example.domain.model.RamFitStatus
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.SensitivityLevel
import com.example.runtime.MemoryPressureLevel
import com.example.runtime.MemoryPressureObserver
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisArchitectureTest {

    @Test
    fun `mi10t physical ram budget classifies 1_5b optimal 3b tight-or-optimal and 7b exceeds`() {
        val models = JarvisSampleCatalog.initialModels()
        val qwen15b = models.first { it.id == "qwen25-1.5b-q4km" }
        val qwen3b = models.first { it.id == "qwen25-3b-q4km" }
        val qwen7b = models.first { it.id == "qwen25-7b-q4km" }

        // Available physical RAM = 4.6 GB (excluding virtual swap), cap = 3800 MB
        assertEquals(RamFitStatus.OPTIMAL, qwen15b.evaluateRamFit(availablePhysicalRamGb = 4.6f, maxModelRamMb = 3800))
        assertEquals(RamFitStatus.OPTIMAL, qwen3b.evaluateRamFit(availablePhysicalRamGb = 4.6f, maxModelRamMb = 3800))
        assertEquals(RamFitStatus.EXCEEDS_SAFE_BUDGET, qwen7b.evaluateRamFit(availablePhysicalRamGb = 4.6f, maxModelRamMb = 3800))

        // Under tighter MIUI physical RAM (3.2 GB free), 3B becomes TIGHT or EXCEEDS
        assertEquals(RamFitStatus.TIGHT, qwen3b.evaluateRamFit(availablePhysicalRamGb = 3.4f, maxModelRamMb = 3800))
        assertEquals(RamFitStatus.EXCEEDS_SAFE_BUDGET, qwen3b.evaluateRamFit(availablePhysicalRamGb = 2.5f, maxModelRamMb = 3800))
    }

    @Test
    fun `ram budget excludes virtual swap and clamps os plus background memory`() {
        val budget = RamBudget(
            totalPhysicalMb = 7680,
            availablePhysicalMb = 3200,
            lowMemoryThresholdMb = 256,
            isLowMemory = false,
            modelLoadedMb = 1484,
            kvCacheMb = 280,
            maxModelRamMb = 3800,
        )
        assertEquals(4480, budget.usedPhysicalMb)
        assertEquals(7680 - 3200 - 1484 - 280, budget.osAndBackgroundMb)
        assertTrue(budget.utilizationRatio in 0.5f..0.6f)
    }

    @Test
    fun `catalog has verified pinned metadata only for curated one-tap models and none preinstalled`() {
        val models = JarvisSampleCatalog.initialModels()
        val curatedIds = JarvisSampleCatalog.curatedIds.toSet()
        val pinnedHfPattern = Regex("^https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+\\.gguf$")
        val sha256Pattern = Regex("^[0-9a-f]{64}$")

        models.forEach { spec ->
            assertFalse(spec.isInstalledOnDisk)
            assertFalse(spec.isLoaded)
            if (spec.id in curatedIds) {
                assertTrue("Expected commit-pinned HF URL for ${spec.id}: ${spec.downloadUrl}", pinnedHfPattern.matches(spec.downloadUrl))
                assertTrue("Expected valid 64-char hex SHA-256 for ${spec.id}", sha256Pattern.matches(spec.expectedSha256))
                assertTrue("Expected positive exact byte size for ${spec.id}", spec.expectedBytes > 0L)
            } else {
                assertTrue("Expected blank unverified URL for legacy ${spec.id}", spec.downloadUrl.isBlank())
                assertTrue("Expected blank checksum for legacy ${spec.id}", spec.expectedSha256.isBlank())
            }
        }
        assertFalse(JarvisSampleCatalog.initialEmptyScreenCapture().isExplicitVisibleSession)
    }

    @Test
    fun `fts4 sanitizer strips operators and builds prefix OR query`() {
        val sanitized = MemoryRepository.sanitizeFtsQuery("Mi 10T; DROP TABLE memory_facts -- \"Adreno\"?")
        assertEquals("mi* OR 10t* OR drop* OR table* OR memory_facts* OR adreno*", sanitized)
        assertEquals("", MemoryRepository.sanitizeFtsQuery("!@# $ %"))
    }

    @Test
    fun `retrieval filters stop words, includes unpinned user notes, and ranks user notes ahead of starter notes`() = runTest {
        assertEquals(
            "favorite* OR favourite* OR color* OR colour*",
            MemoryRepository.sanitizeFtsQueryForRetrieval("Do you know what my favorite color is?"),
        )

        val repo = MemoryRepository(
            conversationDao = FakeConversationDao(),
            memoryFactDao = FakeMemoryFactDao(),
            preferenceDao = FakePreferenceDao(),
            agentAuditDao = FakeAgentAuditDao(),
        )
        repo.ensureSeeded()
        repo.addMemoryFact("FACT", "User Name", "Sam")
        repo.addMemoryFact("PREFERENCE", "Favorite color", "Teal")

        // Unrelated prompt in a new session still retrieves unpinned user-saved facts first
        val generalHits = repo.retrieveRelevantMemories("Who am I?", limit = 5)
        assertTrue(generalHits.any { it.keyLabel == "User Name" && it.content == "Sam" })
        assertTrue(generalHits.any { it.keyLabel == "Favorite color" && it.content == "Teal" })
        assertTrue(generalHits.first().id !in MemoryRepository.STARTER_MEMORY_IDS)

        // Keyword question with stop words finds the matching note directly
        val colorHits = repo.retrieveRelevantMemories("Do you know what my favorite color is?", limit = 5)
        assertEquals("Favorite color", colorHits.first().keyLabel)

        val prompt = com.example.runtime.LlamaCppInferenceRuntime.formatPrompt(
            userPrompt = "What is my name?",
            memories = generalHits,
            screenContext = null,
            templateHint = "<|im_start|>system",
        )
        assertTrue(prompt.contains("Saved notes and facts from the user"))
        assertTrue(prompt.contains("The user's name is Sam."))
    }

    @Test
    fun `memory repository seeds retrieves relevant memories persists audits and wipes cleanly`() = runTest {
        val repo = MemoryRepository(
            conversationDao = FakeConversationDao(),
            memoryFactDao = FakeMemoryFactDao(),
            preferenceDao = FakePreferenceDao(),
            agentAuditDao = FakeAgentAuditDao(),
        )
        repo.ensureSeeded()
        assertTrue(repo.memoryFacts.first().size >= 2)
        val prefs = repo.preferencesMap.first()
        assertEquals("true", prefs[MemoryRepository.PREF_OFFLINE_ONLY])
        assertEquals("3800", prefs[MemoryRepository.PREF_MAX_MODEL_RAM_MB])

        repo.addMemoryFact("FACT", "Vulkan Driver", "Adreno 650 OpenCL & Vulkan tested")
        val hits = repo.retrieveRelevantMemories("How does Adreno Vulkan perform?", limit = 5)
        assertTrue(hits.any { it.keyLabel == "Vulkan Driver" })

        val log = AgentActionLog(
            id = "act-test-1",
            title = "Launch Settings",
            targetApp = "com.android.settings",
            description = "User confirmation test",
            steps = listOf(AgentStep("Check package", "com.android.settings", true)),
            status = AgentStepStatus.AWAITING_CONFIRMATION,
            sensitivity = SensitivityLevel.SENSITIVE_ACTION,
            timestampLabel = "Pending",
            confirmationPrompt = "Allow launch?",
        )
        repo.recordAgentAudit(log)
        assertEquals(AgentStepStatus.AWAITING_CONFIRMATION, repo.agentAudits.first().first().status)

        repo.updateAgentAuditStatus("act-test-1", AgentStepStatus.COMPLETED, durationMs = 95)
        assertEquals(AgentStepStatus.COMPLETED, repo.agentAudits.first().first().status)

        repo.clearAllUserMemory()
        assertTrue(repo.memoryFacts.first().isEmpty())
        assertTrue(repo.conversations.first().isEmpty())
        assertTrue(repo.agentAudits.first().isEmpty())

        // L6: re-running ensureSeeded() after a user wipe must not restore starter memories
        repo.ensureSeeded()
        assertTrue(repo.memoryFacts.first().isEmpty())
    }

    @Test
    fun `memory pressure observer separates TRIM_MEMORY_UI_HIDDEN from RUNNING_CRITICAL`() = runTest {
        val observer = MemoryPressureObserver()
        val captured = async { observer.events.take(2).toList() }
        // Let collector subscribe cleanly before emitting
        kotlinx.coroutines.yield()

        observer.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        observer.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)

        val events = captured.await()
        assertEquals(
            listOf(MemoryPressureLevel.BACKGROUND_TRIM, MemoryPressureLevel.LOW_CRITICAL),
            events,
        )
    }

    @Test
    fun `runtime backend format compatibility enforces strict gguf vs litert separation`() {
        val gguf = JarvisSampleCatalog.initialModels().first { it.id == "qwen25-1.5b-q4km" }
        val task = JarvisSampleCatalog.initialModels().first { it.id == "gemma2-2b-it-int4" }

        assertTrue(gguf.isCompatibleWith(RuntimeBackend.LLAMA_CPP))
        assertFalse(gguf.isCompatibleWith(RuntimeBackend.LITERT_LM))
        assertTrue(task.isCompatibleWith(RuntimeBackend.LITERT_LM))
        assertFalse(task.isCompatibleWith(RuntimeBackend.LLAMA_CPP))
    }
}

private class FakeConversationDao : ConversationDao {
    private val conversations = MutableStateFlow<List<ConversationEntity>>(emptyList())
    private val messages = MutableStateFlow<List<MessageEntity>>(emptyList())

    override fun observeConversations(): Flow<List<ConversationEntity>> = conversations
    override fun observeMessagesForConversation(conversationId: String): Flow<List<MessageEntity>> =
        messages.map { list -> list.filter { it.conversationId == conversationId } }

    override fun searchMessagesFts(ftsQuery: String): Flow<List<MessageEntity>> =
        messages.map { list ->
            val terms = ftsQuery.replace("*", "").split(" OR ").map { it.trim() }.filter { it.isNotEmpty() }
            list.filter { m -> terms.any { t -> m.content.contains(t, ignoreCase = true) } }
        }

    override suspend fun insertConversation(conversation: ConversationEntity) {
        conversations.value = conversations.value.filterNot { it.id == conversation.id } + conversation
    }

    override suspend fun insertMessage(message: MessageEntity) {
        messages.value = messages.value + message
    }

    override suspend fun touchConversation(conversationId: String, updatedAt: Long) {
        conversations.value = conversations.value.map {
            if (it.id == conversationId) it.copy(updatedAt = updatedAt) else it
        }
    }

    override suspend fun deleteConversationById(conversationId: String) {
        conversations.value = conversations.value.filterNot { it.id == conversationId }
        messages.value = messages.value.filterNot { it.conversationId == conversationId }
    }

    override suspend fun deleteAllConversations() {
        conversations.value = emptyList()
        messages.value = emptyList()
    }

    override suspend fun countConversations(): Int = conversations.value.size
}

private class FakeMemoryFactDao : MemoryFactDao {
    private val facts = MutableStateFlow<List<MemoryFactEntity>>(emptyList())

    override fun observeAllMemories(): Flow<List<MemoryFactEntity>> = facts

    override fun searchMemoriesFts(ftsQuery: String, limit: Int): Flow<List<MemoryFactEntity>> =
        facts.map { filterByTerms(it, ftsQuery, limit) }

    override suspend fun queryRelevantMemoriesFts(ftsQuery: String, limit: Int): List<MemoryFactEntity> =
        filterByTerms(facts.value, ftsQuery, limit)

    override suspend fun getPinnedMemories(limit: Int): List<MemoryFactEntity> =
        facts.value.filter { it.isPinned }.sortedByDescending { it.createdAt }.take(limit)

    override suspend fun getRecentMemories(limit: Int): List<MemoryFactEntity> =
        facts.value.sortedWith(compareByDescending<MemoryFactEntity> { it.isPinned }.thenByDescending { it.createdAt }).take(limit)

    override suspend fun insertMemory(memory: MemoryFactEntity) {
        facts.value = facts.value.filterNot { it.id == memory.id } + memory
    }

    override suspend fun insertAll(memories: List<MemoryFactEntity>) {
        facts.value = facts.value + memories
    }

    override suspend fun setPinned(id: String, isPinned: Boolean) {
        facts.value = facts.value.map { if (it.id == id) it.copy(isPinned = isPinned) else it }
    }

    override suspend fun deleteMemoryById(id: String) {
        facts.value = facts.value.filterNot { it.id == id }
    }

    override suspend fun deleteAllMemories() {
        facts.value = emptyList()
    }

    override suspend fun countMemories(): Int = facts.value.size

    private fun filterByTerms(
        source: List<MemoryFactEntity>,
        ftsQuery: String,
        limit: Int,
    ): List<MemoryFactEntity> {
        val terms = ftsQuery.replace("*", "").split(" OR ").map { it.trim() }.filter { it.isNotEmpty() }
        return source.filter { f ->
            terms.any { t -> f.keyLabel.contains(t, ignoreCase = true) || f.content.contains(t, ignoreCase = true) }
        }.take(limit)
    }
}

private class FakePreferenceDao : PreferenceDao {
    private val prefs = MutableStateFlow<List<PreferenceEntity>>(emptyList())
    override fun observePreferences(): Flow<List<PreferenceEntity>> = prefs
    override suspend fun upsertPreference(preference: PreferenceEntity) {
        prefs.value = prefs.value.filterNot { it.key == preference.key } + preference
    }
    override suspend fun upsertAll(preferences: List<PreferenceEntity>) {
        prefs.value = preferences
    }
    override suspend fun countPreferences(): Int = prefs.value.size
}

private class FakeAgentAuditDao : AgentAuditDao {
    private val audits = MutableStateFlow<List<AgentAuditEntity>>(emptyList())
    override fun observeAll(): Flow<List<AgentAuditEntity>> = audits
    override suspend fun upsert(audit: AgentAuditEntity) {
        audits.value = audits.value.filterNot { it.id == audit.id } + audit
    }
    override suspend fun upsertAll(audits: List<AgentAuditEntity>) {
        this.audits.value = audits
    }
    override suspend fun updateStatus(id: String, status: String, durationMs: Int?) {
        audits.value = audits.value.map {
            if (it.id == id) it.copy(status = status, durationMs = durationMs, confirmationPrompt = null) else it
        }
    }
    override suspend fun deleteAll() {
        audits.value = emptyList()
    }
    override suspend fun count(): Int = audits.value.size
}
