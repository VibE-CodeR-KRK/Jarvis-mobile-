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
}
