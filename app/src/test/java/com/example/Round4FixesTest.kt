package com.example

import com.example.chat.ChatTextExporter
import com.example.data.local.MessageEntity
import com.example.online.OnlineJsonCodec
import com.example.search.WebSearchTriggers
import com.example.ui.OnlineChatCoordinator
import com.example.ui.StreamingScrollPolicy
import com.example.voice.PiperVoiceSpeedMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Round4FixesTest {

    // --- Fix 2: Streaming pin & input lock (local and online) ---

    @Test
    fun streamingScrollPolicy_allowsScrollingUpAndOffersJumpToBottom() {
        // Near bottom -> auto-scroll allowed, jump button hidden
        assertTrue(StreamingScrollPolicy.isNearBottom(lastVisibleItemIndex = 9, totalItemCount = 10))
        assertTrue(StreamingScrollPolicy.shouldAutoScroll(autoFollowBottom = true, isUserScrolling = false))
        assertFalse(StreamingScrollPolicy.shouldShowJumpToBottom(isNearBottom = true, totalItemCount = 10))

        // User scrolls up -> auto-scroll pauses, jump button shown
        assertFalse(StreamingScrollPolicy.isNearBottom(lastVisibleItemIndex = 4, totalItemCount = 10))
        assertFalse(StreamingScrollPolicy.shouldAutoScroll(autoFollowBottom = false, isUserScrolling = false))
        assertFalse(StreamingScrollPolicy.shouldAutoScroll(autoFollowBottom = true, isUserScrolling = true))
        assertTrue(StreamingScrollPolicy.shouldShowJumpToBottom(isNearBottom = false, totalItemCount = 10))

        // Empty chat never shows jump button
        assertTrue(StreamingScrollPolicy.isNearBottom(lastVisibleItemIndex = 0, totalItemCount = 0))
        assertFalse(StreamingScrollPolicy.shouldShowJumpToBottom(isNearBottom = false, totalItemCount = 0))
    }

    @Test
    fun composerLock_appliesEquallyToLocalAndOnlinePendingOrStreamingReplies() {
        assertFalse(StreamingScrollPolicy.isReplyActive(isGenerating = false, streamingResponse = null))
        assertFalse(StreamingScrollPolicy.isComposerLocked(isGenerating = false, streamingResponse = null, isSwitchingModel = false))

        // Pending before first token (streamingResponse = "")
        assertTrue(StreamingScrollPolicy.isReplyActive(isGenerating = false, streamingResponse = ""))
        assertTrue(StreamingScrollPolicy.isComposerLocked(isGenerating = false, streamingResponse = "", isSwitchingModel = false))

        // Actively generating/streaming
        assertTrue(StreamingScrollPolicy.isReplyActive(isGenerating = true, streamingResponse = "Hello..."))
        assertTrue(StreamingScrollPolicy.isComposerLocked(isGenerating = true, streamingResponse = "Hello...", isSwitchingModel = false))

        // Model switching locks composer even when not generating
        assertFalse(StreamingScrollPolicy.isReplyActive(isGenerating = false, streamingResponse = null))
        assertTrue(StreamingScrollPolicy.isComposerLocked(isGenerating = false, streamingResponse = null, isSwitchingModel = true))
    }

    // --- Fix 3: Web search triggers only when current/external info is needed ---

    @Test
    fun webSearchTriggers_skipsPersonalGreetingsAndEarlierChatEvenWhenEnabled() {
        val nonSearchPrompts = listOf(
            "what's my name",
            "who am i?",
            "where do i live",
            "what do you know about me",
            "hi",
            "hello!",
            "thanks",
            "how are you",
            "what did we talk about earlier",
            "summarize our chat",
            "what did you say in the previous message",
            "explain recursion in Kotlin",
        )
        for (prompt in nonSearchPrompts) {
            assertFalse("Should NOT trigger search: $prompt", WebSearchTriggers.needsCurrentInfo(prompt))
            assertFalse(
                "shouldSearchWebOnline must stay false even with webSearchEnabled=true for: $prompt",
                OnlineChatCoordinator.shouldSearchWebOnline(
                    prompt = prompt,
                    webSearchEnabled = true,
                    useWebSearchForNextMessage = false,
                    offlineOnly = false,
                    isSummaryRequest = false,
                ),
            )
        }
    }

    @Test
    fun webSearchTriggers_runsForCurrentExternalInfoAndNamedEventsOrProducts() {
        val searchPrompts = listOf(
            "latest news in India today",
            "what is the weather in Mumbai right now",
            "bitcoin price today",
            "who won the IPL match yesterday",
            "iPhone 17 release date",
            "Google I/O 2026 schedule",
        )
        for (prompt in searchPrompts) {
            assertTrue("Should trigger search: $prompt", WebSearchTriggers.needsCurrentInfo(prompt))
            assertTrue(
                "shouldSearchWebOnline should be true when webSearchEnabled=true for: $prompt",
                OnlineChatCoordinator.shouldSearchWebOnline(
                    prompt = prompt,
                    webSearchEnabled = true,
                    useWebSearchForNextMessage = false,
                    offlineOnly = false,
                    isSummaryRequest = false,
                ),
            )
        }
    }

    // --- Fix 4: Chat export formats (Markdown & JSON) omit API keys & secret-screen notices ---

    @Test
    fun chatExport_markdownAndJsonAreValidAndStripSecretsAndPrivacyGuardNotices() {
        val sampleMessages = listOf(
            MessageEntity(
                id = "m1",
                conversationId = "c1",
                role = "USER",
                content = "Hello PALM",
                modelName = "gpt-4o-mini",
                backendName = "ONLINE_API",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 2,
                createdAt = 1_700_000_000_000L,
            ),
            MessageEntity(
                id = "m2",
                conversationId = "c1",
                role = "ASSISTANT",
                content = "Hi! Here is a quote: \"test\".",
                modelName = "gpt-4o-mini",
                backendName = "ONLINE_API",
                tokensPerSec = 25f,
                ttftMs = 150,
                tokenCount = 8,
                createdAt = 1_700_000_005_000L,
                sourceNote = "Sources: https://example.com/news",
            ),
            MessageEntity(
                id = "m3",
                conversationId = "c1",
                role = "USER",
                content = "my key is sk-test123456",
                modelName = "gpt-4o-mini",
                backendName = "ONLINE_API",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 4,
                createdAt = 1_700_000_010_000L,
            ),
            MessageEntity(
                id = "m4",
                conversationId = "c1",
                role = "ASSISTANT",
                content = "I didn't save that to memory, and I won't repeat it back.",
                modelName = "PALM Privacy Guard",
                backendName = "Offline",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 0,
                createdAt = 1_700_000_010_100L,
            ),
        )

        val md = ChatTextExporter.exportAsMarkdown("Round 4 Chat", sampleMessages)
        assertTrue(md.startsWith("# Round 4 Chat"))
        assertTrue(md.contains("Hello PALM"))
        assertTrue(md.contains("https://example.com/news"))
        assertFalse(md.contains("sk-test123456"))
        assertFalse(md.contains("PALM Privacy Guard"))
        assertFalse(md.contains("I didn't save that to memory"))

        val json = ChatTextExporter.exportAsJson("Round 4 Chat", sampleMessages)
        assertFalse(json.contains("sk-test123456"))
        assertFalse(json.contains("PALM Privacy Guard"))
        assertFalse(json.contains("I didn't save that to memory"))

        @Suppress("UNCHECKED_CAST")
        val parsed = OnlineJsonCodec.parse(json) as? Map<String, Any?>
        assertNotNull(parsed)
        assertEquals("Round 4 Chat", parsed!!["title"])
        assertEquals(2L, parsed["messageCount"])
        val exportedMessages = parsed["messages"] as? List<*>
        assertEquals(2, exportedMessages?.size)
    }

    // --- Fix 6: Unified speech speed conversion ---

    @Test
    fun speechSpeed_unifiedPercentScaleConvertsConsistentlyAndClamps() {
        assertEquals(50, PiperVoiceSpeedMath.clampPercent(10))
        assertEquals(100, PiperVoiceSpeedMath.clampPercent(100))
        assertEquals(200, PiperVoiceSpeedMath.clampPercent(350))

        assertEquals(0.5f, PiperVoiceSpeedMath.percentToSpeedFactor(50), 0.001f)
        assertEquals(1.0f, PiperVoiceSpeedMath.percentToSpeedFactor(100), 0.001f)
        assertEquals(1.5f, PiperVoiceSpeedMath.percentToSpeedFactor(150), 0.001f)
        assertEquals(2.0f, PiperVoiceSpeedMath.percentToSpeedFactor(200), 0.001f)

        assertEquals(2.0f, PiperVoiceSpeedMath.percentToLengthScale(50), 0.001f)
        assertEquals(1.0f, PiperVoiceSpeedMath.percentToLengthScale(100), 0.001f)
        assertEquals(0.5f, PiperVoiceSpeedMath.percentToLengthScale(200), 0.001f)
    }
}
