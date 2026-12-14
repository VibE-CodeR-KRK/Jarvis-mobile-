package com.example.runtime

/** One completed exchange: a user message and the reply it received. */
data class ChatTurn(val user: String, val assistant: String)

object ChatHistory {
    /**
     * Pairs stored (role, content) messages, oldest first, into completed exchanges.
     * Unanswered user messages are dropped because chat templates expect alternating roles.
     */
    fun pairTurns(messages: List<Pair<String, String>>): List<ChatTurn> {
        val turns = mutableListOf<ChatTurn>()
        var pendingUser: String? = null
        messages.forEach { (role, content) ->
            if (role == "USER") {
                pendingUser = content
            } else if (role == "ASSISTANT") {
                pendingUser?.let { turns.add(ChatTurn(it, content)) }
                pendingUser = null
            }
        }
        return turns
    }

    /**
     * Captures earlier USER messages that never received an ASSISTANT reply
     * (for example, when the user switched models mid-generation or a reply failed).
     */
    fun unansweredUserStatements(messages: List<Pair<String, String>>): List<String> {
        val unanswered = mutableListOf<String>()
        var pendingUser: String? = null
        messages.forEach { (role, content) ->
            if (role == "USER") {
                pendingUser?.let { unanswered.add(it) }
                pendingUser = content
            } else if (role == "ASSISTANT") {
                pendingUser = null
            }
        }
        pendingUser?.let { unanswered.add(it) }
        return unanswered.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * Shortens long assistant replies in older turns so user messages and facts
     * stay inside the active model's context window longer before turns must be dropped.
     */
    fun compactLongAssistantReplies(
        turns: List<ChatTurn>,
        keepFullRecentCount: Int = 2,
        maxAssistantChars: Int = 320,
    ): List<ChatTurn> {
        if (turns.size <= keepFullRecentCount) return turns
        val cutoff = turns.size - keepFullRecentCount
        return turns.mapIndexed { index, turn ->
            if (index < cutoff && turn.assistant.length > maxAssistantChars) {
                val head = turn.assistant.take(maxAssistantChars).trimEnd()
                turn.copy(assistant = "$head...")
            } else {
                turn
            }
        }
    }

    /**
     * Deterministically extracts concise key points from dropped older turns and any
     * unanswered earlier user messages. Works on any topic (preferences, facts, goals,
     * constraints, names, tools, languages) without an extra LLM pass.
     */
    fun buildKeyPointsDigest(
        droppedTurns: List<ChatTurn>,
        extraUserStatements: List<String> = emptyList(),
        maxChars: Int = 900,
    ): List<String> {
        if (maxChars <= 0) return emptyList()
        val candidates = mutableListOf<String>()

        fun addCandidate(rawText: String, isUser: Boolean) {
            val cleaned = rawText.replace(Regex("\\s+"), " ").trim()
            if (cleaned.length < 4) return
            val sentences = cleaned.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
            if (isUser) {
                val nonQuestionSentences = sentences.filterNot { it.endsWith("?") }
                if (nonQuestionSentences.isEmpty()) return
                val picked = nonQuestionSentences.filter { s ->
                    isLikelyFactOrPreference(s) || s.length <= 160
                }
                val toAdd = if (picked.isNotEmpty()) {
                    picked
                } else {
                    listOf(nonQuestionSentences.joinToString(" ").take(160))
                }
                toAdd.forEach { s ->
                    candidates.add("User: ${s.take(180).trim()}")
                }
            }
        }

        droppedTurns.forEach { turn ->
            addCandidate(turn.user, isUser = true)
        }
        extraUserStatements.forEach { msg ->
            addCandidate(msg, isUser = true)
        }

        val unique = candidates.distinct()
        // Keep the most recent points when enforcing the character budget, then return oldest-first.
        val keptReversed = mutableListOf<String>()
        var used = 0
        for (item in unique.asReversed()) {
            val cost = item.length + 3 // "- " + "\n"
            if (used + cost > maxChars) continue
            keptReversed.add(item)
            used += cost
        }
        return keptReversed.asReversed()
    }

    private val FACT_SIGNAL_REGEX = Regex(
        "\\b(my |i am |i'm |i like |i love |i prefer |i use |i work |i live |i study |i want |i need |" +
            "favorite|favourite|call me|remember|don't |always |never |project|building|language|goal|deadline)\\b",
        RegexOption.IGNORE_CASE,
    )

    private fun isLikelyFactOrPreference(sentence: String): Boolean =
        FACT_SIGNAL_REGEX.containsMatchIn(sentence)
}
