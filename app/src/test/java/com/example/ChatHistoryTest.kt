package com.example

import com.example.runtime.ChatHistory
import com.example.runtime.ChatTurn
import com.example.runtime.LlamaCppInferenceRuntime
import org.junit.Assert.assertEquals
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
    fun `formatPrompt places history before the new message`() {
        val history = listOf(ChatTurn("My name is Sam", "Hi Sam"))
        listOf("<|im_start|>", "<|user|>", "<start_of_turn>", "<|start_header_id|>", null).forEach { hint ->
            val prompt = LlamaCppInferenceRuntime.formatPrompt("What is my name?", emptyList(), null, hint, history)
            val first = prompt.indexOf("My name is Sam")
            val reply = prompt.indexOf("Hi Sam")
            val latest = prompt.indexOf("What is my name?")
            assertTrue("$hint", first in 0 until reply && reply < latest)
            assertEquals("$hint", 1, prompt.split("You are PALM").size - 1)
        }
    }
}
