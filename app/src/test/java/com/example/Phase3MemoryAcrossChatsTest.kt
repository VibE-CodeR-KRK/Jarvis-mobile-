package com.example

import com.example.data.local.AgentAuditDao
import com.example.data.local.AgentAuditEntity
import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryFactDao
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.local.PreferenceDao
import com.example.data.local.PreferenceEntity
import com.example.data.repository.MemoryRepository
import com.example.memory.MemoryContextBuilder
import com.example.memory.SensitiveDataGuard
import com.example.memory.SimpleDate
import com.example.memory.UserMemoryExtractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3MemoryAcrossChatsTest {

    @Test
    fun `extractor captures name, birthday, preferences, project, and explicit remember while skipping questions`() {
        val outcome = UserMemoryExtractor.extract(
            "My name is Sam. I was born on May 14, 1998. My favourite language in coding is Python. " +
                "What should I build? I prefer concise replies. I live in Pune. " +
                "Remember that I always want examples in Kotlin.",
        )
        assertFalse(outcome.blockedExplicitSecret)
        val byKey = outcome.candidates.associateBy { it.keyLabel }

        assertEquals("Sam", byKey["User Name"]?.content)
        assertEquals(true, byKey["User Name"]?.isPinned)

        assertEquals("1998-05-14", byKey["Birth Date"]?.content)
        assertEquals(true, byKey["Birth Date"]?.replacesAgeWhenBirthDateHasYear)

        assertEquals("Python", byKey["Favorite Coding Language"]?.content)
        assertEquals("Pune", byKey["Location"]?.content)
        assertTrue(byKey.keys.any { it.startsWith("Preference") })
        assertTrue(byKey.keys.any { it.startsWith("Rule:") })
        assertFalse(outcome.candidates.any { it.content.contains("What should I build?") })
    }

    @Test
    fun `extractor supports multiple birth date formats and computes age accurately`() {
        val iso = UserMemoryExtractor.extract("My birth date is 2000-12-20").candidates.first()
        assertEquals("2000-12-20", iso.content)
        assertEquals(25, SimpleDate.parseIsoOrNull(iso.content)?.ageOn(SimpleDate(2026, 12, 14)))
        assertEquals(26, SimpleDate.parseIsoOrNull(iso.content)?.ageOn(SimpleDate(2026, 12, 20)))

        val dmy = UserMemoryExtractor.extract("I was born on 14/05/1998").candidates.first()
        assertEquals("1998-05-14", dmy.content)

        val monthDay = UserMemoryExtractor.extract("My birthday is March 9").candidates.first()
        assertEquals("March 9", monthDay.content)
        assertFalse(monthDay.replacesAgeWhenBirthDateHasYear)

        val ageOnly = UserMemoryExtractor.extract("I'm 24 years old").candidates.first()
        assertEquals("Age", ageOnly.keyLabel)
        assertEquals("24", ageOnly.content)
    }

    @Test
    fun `extractor never mistakes common adjectives or verbs after I am for a name`() {
        val nonNames = listOf(
            "I am tired today.",
            "I'm building an Android app.",
            "I am Happy to help.",
            "I am Python developer.",
            "I'm Ready now.",
        )
        nonNames.forEach { msg ->
            val extracted = UserMemoryExtractor.extract(msg).candidates
            assertFalse("Unexpected User Name from '$msg': $extracted", extracted.any { it.keyLabel == "User Name" })
        }
    }

    @Test
    fun `call me ignores non-name phrases while still capturing real names`() {
        val ignored = listOf(
            "call me tomorrow",
            "call me when you are free",
            "call me when the download finishes",
            "Call me Tomorrow",
            "Call me Monday",
            "call me right away",
            "call me immediately",
            "call me sometime",
            "Call me Noon",
            "Call me Check the build",
            "call me sam",
            "call me crazy",
            "call me back later",
        )
        ignored.forEach { msg ->
            val extracted = UserMemoryExtractor.extract(msg).candidates
            assertFalse(
                "Unexpected User Name from '$msg': $extracted",
                extracted.any { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME },
            )
        }

        val sam = UserMemoryExtractor.extract("Call me Sam").candidates
        assertEquals("Sam", sam.firstOrNull { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME }?.content)

        val lowerCall = UserMemoryExtractor.extract("call me Sam").candidates
        assertEquals("Sam", lowerCall.firstOrNull { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME }?.content)

        val fullName = UserMemoryExtractor.extract("Call me Sam Patel").candidates
        assertEquals("Sam Patel", fullName.firstOrNull { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME }?.content)

        val samTomorrow = UserMemoryExtractor.extract("Call me Sam tomorrow").candidates
        assertEquals("Sam", samTomorrow.firstOrNull { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME }?.content)

        val samWhen = UserMemoryExtractor.extract("Call me Sam When you can").candidates
        assertEquals("Sam", samWhen.firstOrNull { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME }?.content)

        val myNameSam = UserMemoryExtractor.extract("My name is Sam").candidates
        assertEquals("Sam", myNameSam.firstOrNull { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME }?.content)

        val myNameLower = UserMemoryExtractor.extract("my name is sam").candidates
        assertEquals("Sam", myNameLower.firstOrNull { it.keyLabel == UserMemoryExtractor.KEY_USER_NAME }?.content)
    }

    @Test
    fun `sensitive data guard blocks passwords, api keys, cards, and government ids`() {
        val blockedInputs = listOf(
            "My password is superSecret123!",
            "Remember that my api key is sk-1234567890abcdef",
            "Remember that my card is 4532 0151 1283 0366",
            "Remember that my SSN is 123-45-6789",
            "My Aadhaar number is 1234 5678 9012",
            "Remember that my PAN is ABCDE1234F",
            "My passport number is K1234567",
            "Remember that my driver's license is DL-0420110012345",
        )
        blockedInputs.forEach { text ->
            assertTrue("Expected blocked: $text", SensitiveDataGuard.containsSensitiveData(text))
            val outcome = UserMemoryExtractor.extract(text)
            assertTrue("Expected no candidates from: $text", outcome.candidates.isEmpty())
            if (text.startsWith("Remember that", ignoreCase = true)) {
                assertTrue("Expected blockedExplicitSecret for: $text", outcome.blockedExplicitSecret)
            }
        }

        // Mixed sentence: safe fact kept, sensitive sentence skipped.
        val mixed = UserMemoryExtractor.extract("My name is Sam. Remember that my password is hunter2.")
        assertEquals(listOf("User Name"), mixed.candidates.map { it.keyLabel })
        assertTrue(mixed.blockedExplicitSecret)
        assertFalse(mixed.isPureSecretStatement)

        // Declarative secret statements (without "remember that") must trigger privacy guard reply.
        val phonePwd = UserMemoryExtractor.extract("my phone password is test134")
        assertTrue(phonePwd.candidates.isEmpty())
        assertTrue(phonePwd.blockedExplicitSecret)
        assertTrue(phonePwd.isPureSecretStatement)

        val apiKey = UserMemoryExtractor.extract("the api key for my model is such k ig ititigig oy")
        assertTrue(apiKey.candidates.isEmpty())
        assertTrue(apiKey.blockedExplicitSecret)
        assertTrue(apiKey.isPureSecretStatement)

        // Harmless questions mentioning "password" must NOT trigger privacy guard.
        val question = UserMemoryExtractor.extract("How do I reset my password?")
        assertFalse(question.blockedExplicitSecret)
        assertFalse(question.isPureSecretStatement)
    }

    @Test
    fun `prompt formats user memories as clear third-person sentences and fts expands uk us spelling`() {
        val prompt = com.example.runtime.LlamaCppInferenceRuntime.formatPrompt(
            userPrompt = "tell me about my favourite coding language",
            memories = listOf(
                MemoryFactEntity("m1", "FACT", "User Name", "Rishi", null, 1L, isPinned = true),
                MemoryFactEntity("m2", "PREFERENCE", "Favorite Coding Language", "Python", null, 2L, isPinned = false),
            ),
            screenContext = null,
            templateHint = "<|im_start|>",
        )
        assertTrue(prompt.contains("The user's name is Rishi."))
        assertTrue(prompt.contains("The user's favorite coding language is Python."))
        assertTrue(prompt.contains("never echo"))

        val fts = MemoryRepository.sanitizeFtsQueryForRetrieval("tell me about my favourite coding language")
        assertTrue(fts.contains("favourite*"))
        assertTrue(fts.contains("favorite*"))
    }

    @Test
    fun `repository replaces older fact for same key, deduplicates unchanged facts, and undo restores previous`() = runTest {
        val repo = MemoryRepository(
            conversationDao = Phase3FakeConversationDao(),
            memoryFactDao = Phase3FakeMemoryFactDao(),
            preferenceDao = Phase3FakePreferenceDao(),
            agentAuditDao = Phase3FakeAgentAuditDao(),
        )
        repo.ensureSeeded()
        assertEquals("true", repo.preferencesMap.first()[MemoryRepository.PREF_MEMORY_ENABLED])

        val save1 = repo.upsertFactReplacingSameKey("PREFERENCE", "Favorite Coding Language", "Python")
        assertNotNull(save1)

        // Exact same fact returns null (no duplicate Undo spam).
        val duplicate = repo.upsertFactReplacingSameKey("PREFERENCE", "favorite coding language", "python")
        assertNull(duplicate)

        // Newer value replaces older value cleanly.
        val save2 = repo.upsertFactReplacingSameKey("PREFERENCE", "Favorite Coding Language", "Kotlin")
        assertNotNull(save2)
        val afterUpdate = repo.memoryFacts.first().filter { it.keyLabel.equals("Favorite Coding Language", true) }
        assertEquals(listOf("Kotlin"), afterUpdate.map { it.content })

        // Undo deletes Kotlin and restores Python.
        repo.undoMemorySave(save2!!)
        val afterUndo = repo.memoryFacts.first().filter { it.keyLabel.equals("Favorite Coding Language", true) }
        assertEquals(listOf("Python"), afterUndo.map { it.content })

        // Saving full Birth Date replaces static Age; Undo restores Age.
        repo.upsertFactReplacingSameKey("FACT", "Age", "27", isPinned = true)
        val dobSave = repo.upsertFactReplacingSameKey(
            category = "FACT",
            keyLabel = "Birth Date",
            content = "1998-05-14",
            isPinned = true,
            replaceAgeEntry = true,
        )!!
        assertFalse(repo.memoryFacts.first().any { it.keyLabel == "Age" })
        assertTrue(repo.memoryFacts.first().any { it.keyLabel == "Birth Date" && it.content == "1998-05-14" })

        repo.undoMemorySave(dobSave)
        assertTrue(repo.memoryFacts.first().any { it.keyLabel == "Age" && it.content == "27" })
        assertFalse(repo.memoryFacts.first().any { it.keyLabel == "Birth Date" })
    }

    @Test
    fun `context builder prioritizes profile with computed age, enforces size limit, and omits stale static age`() {
        val all = listOf(
            MemoryFactEntity("mem-device-policy", "CONTEXT", "Hardware", "Mi 10T", null, 1L, isPinned = true),
            MemoryFactEntity("mem-name", "FACT", "User Name", "Sam", null, 2L, isPinned = true),
            MemoryFactEntity("mem-dob", "FACT", "Birth Date", "1998-05-14", null, 3L, isPinned = true),
            MemoryFactEntity("mem-age", "FACT", "Age", "20", null, 4L, isPinned = true),
            MemoryFactEntity("mem-pin", "PREFERENCE", "Reply Style", "Short bullet points", null, 5L, isPinned = true),
            MemoryFactEntity("mem-rel", "PREFERENCE", "Favorite Coding Language", "Python", null, 6L, isPinned = false),
            MemoryFactEntity("mem-big", "CONTEXT", "Long Note", "x".repeat(400), null, 7L, isPinned = false),
        )
        val selected = MemoryContextBuilder.selectForPrompt(
            allMemories = all,
            relevantMemories = listOf(all.first { it.id == "mem-rel" }),
            today = SimpleDate(2026, 12, 14),
            maxChars = 220,
        )

        assertEquals("User Name", selected[0].keyLabel)
        assertEquals("Birth Date", selected[1].keyLabel)
        assertTrue(selected[1].content.contains("28 years old"))
        assertFalse(selected.any { it.keyLabel == "Age" })
        assertTrue(selected.any { it.keyLabel == "Reply Style" })
        assertTrue(selected.any { it.keyLabel == "Favorite Coding Language" })
        assertFalse(selected.any { it.keyLabel == "Long Note" })

        val totalCost = selected.sumOf { it.keyLabel.length + it.content.length + 5 }
        assertTrue("Expected totalCost <= 220, got $totalCost", totalCost <= 220)
    }

    @Test
    fun `exportMemoriesAsJson escapes text and excludes starter system notes by default`() {
        val sample = listOf(
            MemoryFactEntity("mem-device-policy", "CONTEXT", "Hardware", "System note", null, 1L, isPinned = true),
            MemoryFactEntity("mem-u1", "FACT", "User Name", "Sam \"Coder\"", null, 100L, isPinned = true),
        )
        val json = MemoryRepository.exportMemoriesAsJson(sample)
        assertTrue(json.contains("\"palm-memory-v1\""))
        assertTrue(json.contains("\"count\": 1"))
        assertTrue(json.contains("Sam \\\"Coder\\\""))
        assertFalse(json.contains("System note"))
    }
}

private class Phase3FakeConversationDao : ConversationDao {
    private val conversations = MutableStateFlow<List<ConversationEntity>>(emptyList())
    private val messages = MutableStateFlow<List<MessageEntity>>(emptyList())
    override fun observeConversations(): Flow<List<ConversationEntity>> = conversations
    override fun observeMessagesForConversation(conversationId: String): Flow<List<MessageEntity>> =
        messages.map { list -> list.filter { it.conversationId == conversationId } }
    override fun searchMessagesFts(ftsQuery: String): Flow<List<MessageEntity>> = messages
    override suspend fun insertConversation(conversation: ConversationEntity) {
        conversations.value = conversations.value.filterNot { it.id == conversation.id } + conversation
    }
    override suspend fun insertMessage(message: MessageEntity) {
        messages.value = messages.value + message
    }
    override suspend fun touchConversation(conversationId: String, updatedAt: Long) {}
    override suspend fun deleteConversationById(conversationId: String) {
        conversations.value = conversations.value.filterNot { it.id == conversationId }
    }
    override suspend fun deleteAllConversations() {
        conversations.value = emptyList()
        messages.value = emptyList()
    }
    override suspend fun countConversations(): Int = conversations.value.size
}

private class Phase3FakeMemoryFactDao : MemoryFactDao {
    private val facts = MutableStateFlow<List<MemoryFactEntity>>(emptyList())
    override fun observeAllMemories(): Flow<List<MemoryFactEntity>> = facts
    override fun searchMemoriesFts(ftsQuery: String, limit: Int): Flow<List<MemoryFactEntity>> = facts
    override suspend fun queryRelevantMemoriesFts(ftsQuery: String, limit: Int): List<MemoryFactEntity> =
        facts.value.take(limit)
    override suspend fun getPinnedMemories(limit: Int): List<MemoryFactEntity> =
        facts.value.filter { it.isPinned }.take(limit)
    override suspend fun getRecentMemories(limit: Int): List<MemoryFactEntity> =
        facts.value.sortedByDescending { it.createdAt }.take(limit)
    override suspend fun insertMemory(memory: MemoryFactEntity) {
        facts.value = facts.value.filterNot { it.id == memory.id } + memory
    }
    override suspend fun insertAll(memories: List<MemoryFactEntity>) {
        val ids = memories.map { it.id }.toSet()
        facts.value = facts.value.filterNot { it.id in ids } + memories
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

private class Phase3FakePreferenceDao : PreferenceDao {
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

private class Phase3FakeAgentAuditDao : AgentAuditDao {
    private val audits = MutableStateFlow<List<AgentAuditEntity>>(emptyList())
    override fun observeAll(): Flow<List<AgentAuditEntity>> = audits
    override suspend fun upsert(audit: AgentAuditEntity) {
        audits.value = audits.value.filterNot { it.id == audit.id } + audit
    }
    override suspend fun upsertAll(audits: List<AgentAuditEntity>) {
        this.audits.value = audits
    }
    override suspend fun updateStatus(id: String, status: String, durationMs: Int?) {}
    override suspend fun deleteAll() {
        audits.value = emptyList()
    }
    override suspend fun count(): Int = audits.value.size
}
