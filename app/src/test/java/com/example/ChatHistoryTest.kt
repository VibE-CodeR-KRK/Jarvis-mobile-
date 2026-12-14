package com.example

import com.example.runtime.ChatHistory
import com.example.runtime.ChatTurn
import com.example.runtime.LlamaCppInferenceRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryTest {

    @Test
    fun `pairTurns keeps only answered exchanges`() {
        val turns = ChatHistory.pairTurns(
            listOf("USER" to "lost", "USER" to "a", "ASSISTANT" to "b", "USER" to "unanswered"),
        )
        assertEquals(listOf(ChatTurn("a", "b")), turns)
    }

    @Test
    fun `unansweredUserStatements keeps earlier user facts even without assistant reply`() {
        val unanswered = ChatHistory.unansweredUserStatements(
            listOf(
                "USER" to "My favourite language in coding is Python",
                "USER" to "Hello",
                "ASSISTANT" to "Hi there!",
                "USER" to "I live in Mumbai",
            ),
        )
        assertEquals(
            listOf("My favourite language in coding is Python", "I live in Mumbai"),
            unanswered,
        )
    }

    @Test
    fun `compactLongAssistantReplies trims only older long assistant messages`() {
        val longReply = "a".repeat(500)
        val turns = listOf(
            ChatTurn("My favourite language is Python", longReply),
            ChatTurn("Recent question", longReply),
        )
        val compacted = ChatHistory.compactLongAssistantReplies(
            turns = turns,
            keepFullRecentCount = 1,
            maxAssistantChars = 120,
        )
        assertEquals("My favourite language is Python", compacted[0].user)
        assertTrue(compacted[0].assistant.length < 130)
        assertEquals(longReply, compacted[1].assistant)
    }

    @Test
    fun `buildKeyPointsDigest keeps user facts across any topic and skips questions`() {
        val dropped = listOf(
            ChatTurn(
                user = "My favourite language in coding is Python. What should I build?",
                assistant = "You could build many things! " + "word ".repeat(200),
            ),
            ChatTurn(
                user = "I am building an Android app called PALM.",
                assistant = "Sounds great!",
            ),
        )
        val digest = ChatHistory.buildKeyPointsDigest(
            droppedTurns = dropped,
            extraUserStatements = listOf("I prefer dark theme"),
            maxChars = 400,
        )
        assertTrue(digest.any { it.contains("Python") })
        assertTrue(digest.any { it.contains("PALM") })
        assertTrue(digest.any { it.contains("dark theme") })
        assertFalse(digest.any { it.contains("What should I build?") })
        assertFalse(digest.any { it.contains("word word") })
    }

    @Test
    fun `formatPrompt places history and earlier conversation digest before the new message`() {
        val history = listOf(ChatTurn("My name is Sam", "Hi Sam"))
        val digest = listOf("User: My favourite language in coding is Python.")
        listOf("<|im_start|>", "<|user|>", "<start_of_turn>", "<|start_header_id|>", null).forEach { hint ->
            val prompt = LlamaCppInferenceRuntime.formatPrompt(
                userPrompt = "What is my favourite language?",
                memories = emptyList(),
                screenContext = null,
                templateHint = hint,
                history = history,
                conversationDigest = digest,
            )
            val digestIdx = prompt.indexOf("Python")
            val first = prompt.indexOf("My name is Sam")
            val reply = prompt.indexOf("Hi Sam")
            val latest = prompt.indexOf("What is my favourite language?")
            assertTrue("$hint", digestIdx in 0 until first && first < reply && reply < latest)
            assertEquals("$hint", 1, prompt.split("You are PALM").size - 1)
        }
    }
}
