package com.example.memory

import com.example.data.local.MemoryFactEntity
import com.example.data.repository.MemoryRepository
import java.util.Locale

data class MemoryProfileSummary(
    val userName: String? = null,
    val birthDate: String? = null,
    val computedAge: Int? = null,
    val staticAge: Int? = null,
    val pinnedCount: Int = 0,
    val totalUserFactCount: Int = 0,
) {
    val displayAge: Int? get() = computedAge ?: staticAge
}

/**
 * Builds a bounded, deduplicated memory list for prompt injection:
 * 1. Short user profile (name, birth date with computed age, and pinned user facts)
 * 2. Relevant unpinned user facts retrieved for the current message
 * 3. Starter policy notes only if budget remains
 */
object MemoryContextBuilder {

    const val MAX_MEMORY_CONTEXT_CHARS = 900

    fun buildProfileSummary(
        allMemories: List<MemoryFactEntity>,
        today: SimpleDate = SimpleDate.today(),
    ): MemoryProfileSummary {
        val userFacts = allMemories.filterNot { it.id in MemoryRepository.STARTER_MEMORY_IDS }
        val userName = userFacts.firstOrNull {
            it.keyLabel.equals(UserMemoryExtractor.KEY_USER_NAME, ignoreCase = true)
        }?.content
        val birthDateRaw = userFacts.firstOrNull {
            it.keyLabel.equals(UserMemoryExtractor.KEY_BIRTH_DATE, ignoreCase = true)
        }?.content
        val computedAge = birthDateRaw?.let { SimpleDate.parseIsoOrNull(it)?.ageOn(today) }
        val staticAge = if (computedAge == null) {
            userFacts.firstOrNull {
                it.keyLabel.equals(UserMemoryExtractor.KEY_AGE, ignoreCase = true)
            }?.content?.toIntOrNull()
        } else {
            null
        }
        return MemoryProfileSummary(
            userName = userName,
            birthDate = birthDateRaw,
            computedAge = computedAge,
            staticAge = staticAge,
            pinnedCount = userFacts.count { it.isPinned },
            totalUserFactCount = userFacts.size,
        )
    }

    fun selectForPrompt(
        allMemories: List<MemoryFactEntity>,
        relevantMemories: List<MemoryFactEntity>,
        today: SimpleDate = SimpleDate.today(),
        maxChars: Int = MAX_MEMORY_CONTEXT_CHARS,
    ): List<MemoryFactEntity> {
        if (maxChars <= 0 || (allMemories.isEmpty() && relevantMemories.isEmpty())) return emptyList()

        val isStarter: (MemoryFactEntity) -> Boolean = { it.id in MemoryRepository.STARTER_MEMORY_IDS }
        val allUser = allMemories.filterNot(isStarter)
        val hasFullBirthDate = allUser.any { fact ->
            fact.keyLabel.equals(UserMemoryExtractor.KEY_BIRTH_DATE, ignoreCase = true) &&
                SimpleDate.parseIsoOrNull(fact.content) != null
        }

        val nameFacts = allUser.filter {
            it.keyLabel.equals(UserMemoryExtractor.KEY_USER_NAME, ignoreCase = true)
        }
        val birthDateFacts = allUser.filter {
            it.keyLabel.equals(UserMemoryExtractor.KEY_BIRTH_DATE, ignoreCase = true)
        }
        val ageFacts = if (hasFullBirthDate) {
            emptyList()
        } else {
            allUser.filter { it.keyLabel.equals(UserMemoryExtractor.KEY_AGE, ignoreCase = true) }
        }
        val pinnedUser = allUser.filter { it.isPinned }.sortedByDescending { it.createdAt }
        val relevantUser = relevantMemories.filterNot(isStarter).filterNot { fact ->
            hasFullBirthDate && fact.keyLabel.equals(UserMemoryExtractor.KEY_AGE, ignoreCase = true)
        }
        val recentUser = allUser.sortedByDescending { it.createdAt }
        val starter = (relevantMemories.filter(isStarter) + allMemories.filter(isStarter)).distinctBy { it.id }

        val ordered = nameFacts + birthDateFacts + ageFacts + pinnedUser + relevantUser + recentUser + starter
        val selected = mutableListOf<MemoryFactEntity>()
        val seenIds = mutableSetOf<String>()
        val seenKeys = mutableSetOf<String>()
        var usedChars = 0

        for (raw in ordered) {
            val normKey = raw.keyLabel.trim().lowercase(Locale.US)
            if (hasFullBirthDate && normKey == UserMemoryExtractor.KEY_AGE.lowercase(Locale.US)) continue
            if (raw.id in seenIds || normKey in seenKeys) continue
            val rendered = enrichForPrompt(raw, today)
            val cost = rendered.keyLabel.length + rendered.content.length + 5 // "- : \n"
            if (usedChars + cost > maxChars) continue
            selected.add(rendered)
            seenIds.add(raw.id)
            seenKeys.add(normKey)
            usedChars += cost
        }
        return selected
    }

    private fun enrichForPrompt(fact: MemoryFactEntity, today: SimpleDate): MemoryFactEntity {
        if (fact.keyLabel.equals(UserMemoryExtractor.KEY_BIRTH_DATE, ignoreCase = true)) {
            val age = SimpleDate.parseIsoOrNull(fact.content)?.ageOn(today)
            if (age != null) {
                return fact.copy(content = "${fact.content} ($age years old)")
            }
        }
        return fact
    }

    /**
     * Renders a memory fact as a clear third-person sentence about the USER so compact models
     * (like 0.5B/1.5B) do not echo "Key: Value" or confuse the user's preferences with their own.
     */
    fun formatForPrompt(fact: MemoryFactEntity): String {
        val key = fact.keyLabel.trim()
        val value = fact.content.trim().trimEnd('.')
        return when {
            key.equals(UserMemoryExtractor.KEY_USER_NAME, ignoreCase = true) ->
                "The user's name is $value."
            key.equals(UserMemoryExtractor.KEY_BIRTH_DATE, ignoreCase = true) ->
                "The user's birth date is $value."
            key.equals(UserMemoryExtractor.KEY_AGE, ignoreCase = true) ->
                "The user is $value years old."
            key.equals(UserMemoryExtractor.KEY_LOCATION, ignoreCase = true) ->
                "The user lives in $value."
            key.equals(UserMemoryExtractor.KEY_LANGUAGES, ignoreCase = true) ->
                "The user speaks $value."
            key.equals(UserMemoryExtractor.KEY_ROLE, ignoreCase = true) ->
                "The user works as: $value."
            key.equals(UserMemoryExtractor.KEY_PROJECT, ignoreCase = true) ->
                "The user is working on: $value."
            key.startsWith("Favorite ", ignoreCase = true) -> {
                val topic = key.removePrefix("Favorite ").removePrefix("favorite ").lowercase(Locale.US)
                "The user's favorite $topic is $value."
            }
            else -> "$key: $value"
        }
    }
}
