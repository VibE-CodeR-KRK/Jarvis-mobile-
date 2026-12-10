package com.example

import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryFactDao
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.local.PreferenceDao
import com.example.data.local.PreferenceEntity
import com.example.data.repository.JarvisSampleCatalog
import com.example.data.repository.MemoryRepository
import com.example.domain.model.RamFitStatus
import com.example.domain.model.RuntimeBackend
import com.example.runtime.ModelLoadResult
import com.example.runtime.SimulatedLocalInferenceAdapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisArchitectureTest {

    @Test
    fun `mi10t 8gb ram fit classifies 3b optimal and 7b exceeds`() {
        val models = JarvisSampleCatalog.initialModels()
        val qwen3b = models.first { it.id == "qwen25-3b-q4km" }
        val qwen7b = models.first { it.id == "qwen25-7b-q4km" }

        assertEquals(RamFitStatus.OPTIMAL, qwen3b.evaluateRamFit(physicalRamGb = 8.0f, osReservedGb = 2.6f))
        assertEquals(RamFitStatus.EXCEEDS_SAFE_BUDGET, qwen7b.evaluateRamFit(physicalRamGb = 8.0f, osReservedGb = 2.6f))
    }

    @Test
    fun `runtime adapter rejects incompatible model formats`() = runTest {
        val models = JarvisSampleCatalog.initialModels()
        val ggufModel = models.first { it.id == "qwen25-3b-q4km" }
        val liteRtTaskModel = models.first { it.id == "gemma2-2b-it-int4" }

        val liteRtRuntime = SimulatedLocalInferenceAdapter(RuntimeBackend.LITERT_LM)
        val llamaRuntime = SimulatedLocalInferenceAdapter(RuntimeBackend.LLAMA_CPP)

        val mismatch1 = liteRtRuntime.loadModel(ggufModel, availablePhysicalRamGb = 5.4f)
        val mismatch2 = llamaRuntime.loadModel(liteRtTaskModel, availablePhysicalRamGb = 5.4f)
        val valid = llamaRuntime.loadModel(ggufModel, availablePhysicalRamGb = 5.4f)

        assertTrue(mismatch1 is ModelLoadResult.IncompatibleRuntime)
        assertTrue(mismatch2 is ModelLoadResult.IncompatibleRuntime)
        assertTrue(valid is ModelLoadResult.Loaded)
    }

    @Test
    fun `runtime adapter blocks 7b model exceeding physical ram headroom`() = runTest {
        val qwen7b = JarvisSampleCatalog.initialModels().first { it.id == "qwen25-7b-q4km" }
        val llamaRuntime = SimulatedLocalInferenceAdapter(RuntimeBackend.LLAMA_CPP)

        val result = llamaRuntime.loadModel(qwen7b, availablePhysicalRamGb = 5.4f)
        assertTrue(result is ModelLoadResult.InsufficientRam)
    }

    @Test
    fun `simulated inference streams deterministic non empty completion`() = runTest {
        val qwen3b = JarvisSampleCatalog.initialModels().first { it.id == "qwen25-3b-q4km" }
        val llamaRuntime = SimulatedLocalInferenceAdapter(RuntimeBackend.LLAMA_CPP)

        val chunks = mutableListOf<String>()
        llamaRuntime.streamCompletion(
            prompt = "Check Mi 10T RAM budget",
            model = qwen3b,
            injectedMemories = emptyList(),
            screenContext = null,
        ).collect { chunk ->
            chunks += chunk.textDelta
        }

        val combined = chunks.joinToString(" ")
        assertTrue(combined.contains("Mi 10T"))
        assertTrue(llamaRuntime.isSimulated)
    }

    @Test
    fun `memory repository seeds searches and deletes facts`() = runTest {
        val repo = MemoryRepository(
            conversationDao = FakeConversationDao(),
            memoryFactDao = FakeMemoryFactDao(),
            preferenceDao = FakePreferenceDao(),
        )
        repo.ensureSeeded()
        val seededFacts = repo.memoryFacts.first()
        assertTrue(seededFacts.size >= 4)

        repo.addMemoryFact(
            category = "FACT",
            keyLabel = "Adreno Driver",
            content = "OpenCL 2.0 FP16 tested on Mi 10T",
        )
        val searchHits = repo.searchMemories("Adreno").first()
        assertEquals(1, searchHits.size)

        repo.deleteMemory(searchHits.first().id)
        val afterDelete = repo.searchMemories("Adreno").first()
        assertTrue(afterDelete.isEmpty())
    }
}

private class FakeConversationDao : ConversationDao {
    private val conversations = MutableStateFlow<List<ConversationEntity>>(emptyList())
    private val messages = MutableStateFlow<List<MessageEntity>>(emptyList())

    override fun observeConversations(): Flow<List<ConversationEntity>> = conversations

    override fun observeMessagesForConversation(conversationId: String): Flow<List<MessageEntity>> =
        messages.map { list -> list.filter { it.conversationId == conversationId } }

    override fun searchMessages(query: String): Flow<List<MessageEntity>> =
        messages.map { list -> list.filter { it.content.contains(query, ignoreCase = true) } }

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

    override fun searchMemories(query: String): Flow<List<MemoryFactEntity>> =
        facts.map { list ->
            list.filter {
                it.keyLabel.contains(query, ignoreCase = true) ||
                    it.content.contains(query, ignoreCase = true)
            }
        }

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
