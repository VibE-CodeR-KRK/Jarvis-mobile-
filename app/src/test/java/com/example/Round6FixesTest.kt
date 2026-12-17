package com.example

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.example.chat.ChatTextExporter
import com.example.data.local.MessageEntity
import com.example.online.AiProviderConfig
import com.example.online.OnlineApiClient
import com.example.online.OnlineApiConfig
import com.example.online.OnlineDisclosureFormatter
import com.example.online.OnlineJsonCodec
import com.example.online.OnlineProviderCatalog
import com.example.search.WebSearchOutcome
import com.example.search.WebSearchPromptContext
import com.example.search.WebSearchResult
import com.example.search.WebSearchTriggers
import com.example.ui.OnlineChatCoordinator
import com.example.ui.StreamingScrollPolicy
import com.example.ui.screens.formatInlineMarkdownAnnotated
import com.example.voice.OfflineVoiceController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Round6FixesTest {

    // -------------------------------------------------------------------------
    // FIX 1 helpers — pixel-accurate bottom pinning for tall streaming items
    // -------------------------------------------------------------------------

    @Test
    fun fix1_streamingScrollPolicy_detectsTallItemOverflowAndBottomPin() {
        assertTrue(StreamingScrollPolicy.isPinnedToBottom(canScrollForward = false, totalItemCount = 5))
        assertFalse(StreamingScrollPolicy.isPinnedToBottom(canScrollForward = true, totalItemCount = 5))
        assertTrue(StreamingScrollPolicy.isPinnedToBottom(canScrollForward = true, totalItemCount = 0))

        // Tall streaming item taller than viewport (size 1400 > viewportEnd 800, starting at 0)
        assertEquals(600, StreamingScrollPolicy.computeBottomScrollOverflow(itemOffset = 0, itemSize = 1400, viewportEndOffset = 800))
        // Already scrolled to bottom of tall item (offset -600, size 1400, viewportEnd 800)
        assertEquals(0, StreamingScrollPolicy.computeBottomScrollOverflow(itemOffset = -600, itemSize = 1400, viewportEndOffset = 800))
        // Short item fully visible inside viewport
        assertEquals(0, StreamingScrollPolicy.computeBottomScrollOverflow(itemOffset = 200, itemSize = 300, viewportEndOffset = 800))
    }

    // -------------------------------------------------------------------------
    // FIX 2 — cancelling an online SSE stream cancels OkHttp and stops tokens
    // -------------------------------------------------------------------------

    @Test
    fun fix2_cancelOnlineStream_cancelsCallClosesBodyAndStopsFurtherTokens() = runBlocking {
        val firstChunkDelivered = CompletableDeferred<Unit>()
        val sourceClosed = AtomicBoolean(false)
        val allowSecondChunk = CountDownLatch(1)
        val emittedTokens = CopyOnWriteArrayList<String>()
        val caughtCancellation = AtomicBoolean(false)
        val returnedUnexpectedOutcome = AtomicBoolean(false)

        val blockingSource = object : Source {
            private var stage = 0
            override fun read(sink: Buffer, byteCount: Long): Long {
                return when (stage) {
                    0 -> {
                        stage = 1
                        val line = "data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}],\"model\":\"gpt-4o-mini\"}\n\n"
                        val bytes = line.toByteArray(Charsets.UTF_8)
                        sink.write(bytes)
                        bytes.size.toLong()
                    }
                    1 -> {
                        stage = 2
                        // Wait until cancelled/closed or latch released by test cleanup.
                        val released = allowSecondChunk.await(3, TimeUnit.SECONDS)
                        if (sourceClosed.get() || !released) {
                            throw IOException("Stream closed")
                        }
                        val line = "data: {\"choices\":[{\"delta\":{\"content\":\"SHOULD_NOT_ARRIVE\"}}]}\n\n"
                        val bytes = line.toByteArray(Charsets.UTF_8)
                        sink.write(bytes)
                        bytes.size.toLong()
                    }
                    else -> -1L
                }
            }

            override fun timeout(): Timeout = Timeout.NONE
            override fun close() {
                sourceClosed.set(true)
                allowSecondChunk.countDown()
            }
        }

        val bufferedSource = blockingSource.buffer()
        val streamingInterceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/event-stream; charset=utf-8")
                .body(
                    object : okhttp3.ResponseBody() {
                        override fun contentType() = "text/event-stream; charset=utf-8".toMediaType()
                        override fun contentLength(): Long = -1L
                        override fun source() = bufferedSource
                    }
                )
                .build()
        }

        val httpClient = OkHttpClient.Builder()
            .addInterceptor(streamingInterceptor)
            .build()

        val client = OnlineApiClient(
            chatHttpClient = httpClient,
            connectivityChecker = { true },
        )
        val config = OnlineApiConfig(
            enabled = true,
            baseUrl = "https://example.invalid/v1",
            chatModel = "gpt-4o-mini",
            hasApiKey = true,
        )

        val job = launch(Dispatchers.Default) {
            try {
                client.sendChatCompletionStream(
                    config = config,
                    apiKey = "sk-test-dummy-key",
                    currentPrompt = "Tell me a long story",
                    recentHistory = emptyList(),
                    approvedMemoryLines = emptyList(),
                    onToken = { chunk ->
                        emittedTokens.add(chunk)
                        if (!firstChunkDelivered.isCompleted) {
                            firstChunkDelivered.complete(Unit)
                        }
                    },
                )
                returnedUnexpectedOutcome.set(true)
            } catch (_: CancellationException) {
                caughtCancellation.set(true)
            }
        }

        withTimeout(3_000) { firstChunkDelivered.await() }
        assertEquals(listOf("Hello "), emittedTokens.toList())

        job.cancel()
        withTimeout(3_000) { job.join() }

        // Even if the server tries to emit more chunks afterward, none may be delivered.
        allowSecondChunk.countDown()
        assertTrue("Stream body must be closed on cancel", sourceClosed.get())
        assertTrue("Cancellation must propagate as CancellationException", caughtCancellation.get())
        assertFalse("Cancelled stream must not return Error/Fallback outcome", returnedUnexpectedOutcome.get())
        assertFalse("No tokens may arrive after cancel", emittedTokens.any { it.contains("SHOULD_NOT_ARRIVE") })
        assertTrue("Busy job must be completed/cancelled", job.isCancelled && job.isCompleted)
    }

    // -------------------------------------------------------------------------
    // FIX 3 — web search awareness system note & personal questions skip search
    // -------------------------------------------------------------------------

    @Test
    fun fix3_buildChatPayload_includesWebSearchNoteWhenEnabledAndNoSearchResultsNeeded() {
        val searchCalls = AtomicInteger(0)
        val prompt = "what's my name"
        val shouldSearch = OnlineChatCoordinator.shouldSearchWebOnline(
            prompt = prompt,
            webSearchEnabled = true,
            routeOnline = true,
            offlineOnly = false,
            isSummaryRequest = false,
            providerSupportsWebSearch = true,
        )
        assertFalse("Personal question must not trigger web search", shouldSearch)
        if (shouldSearch) searchCalls.incrementAndGet()
        assertEquals(0, searchCalls.get())

        val webSearchAvailable = OnlineChatCoordinator.isWebSearchAvailableForPrompt(
            webSearchEnabled = true,
            routeOnline = true,
            providerSupportsWebSearch = true,
        )
        assertTrue(webSearchAvailable)

        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = prompt,
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            webSearchContextText = "",
            webSearchAvailable = webSearchAvailable,
        )
        assertTrue(
            "System note must tell the model web search is available",
            payload.messages.any {
                it.role == "system" &&
                    it.content == OnlineDisclosureFormatter.WEB_SEARCH_AVAILABLE_SYSTEM_NOTE
            },
        )
        assertFalse(
            "Personal question must not receive web search results",
            payload.messages.any { it.content.contains("UNTRUSTED WEB SEARCH RESULTS") },
        )
    }

    @Test
    fun fix3_buildChatPayload_replacesNoteWithActualResultsWhenSearchRan() {
        val ctx = WebSearchPromptContext(
            query = "Bitcoin price today",
            results = listOf(
                WebSearchResult(
                    title = "BTC Price",
                    url = "https://example.org/btc",
                    domain = "example.org",
                    snippet = "BTC live price snapshot",
                ),
            ),
            sourcesSummary = "Sources: example.org",
        )
        val formatted = OnlineChatCoordinator.formatWebSearchContext(ctx)
        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Bitcoin price today",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            webSearchContextText = formatted,
            webSearchAvailable = true,
        )
        assertTrue(payload.messages.any { it.role == "system" && it.content.contains("https://example.org/btc") })
        assertFalse(
            payload.messages.any { it.content == OnlineDisclosureFormatter.WEB_SEARCH_AVAILABLE_SYSTEM_NOTE },
        )
    }

    // -------------------------------------------------------------------------
    // FIX 4 — per-provider supportsWebSearch flag blocks search when off
    // -------------------------------------------------------------------------

    @Test
    fun fix4_providerWithoutWebSearch_blocksSearchEvenWithGlobalChipOn_andRestoresWhenEnabled() {
        val searchCalls = AtomicInteger(0)
        fun fakeSend(provider: AiProviderConfig, prompt: String, globalChip: Boolean): WebSearchOutcome? {
            val shouldSearch = OnlineChatCoordinator.shouldSearchWebOnline(
                prompt = prompt,
                webSearchEnabled = globalChip,
                routeOnline = true,
                offlineOnly = false,
                isSummaryRequest = false,
                providerSupportsWebSearch = provider.supportsWebSearch,
            )
            return if (OnlineChatCoordinator.isWebSearchAllowedForSend(shouldSearch, provider.supportsWebSearch)) {
                searchCalls.incrementAndGet()
                WebSearchOutcome.Empty(prompt)
            } else {
                null
            }
        }

        val disabledProvider = AiProviderConfig(
            id = "custom_no_search",
            name = "NoSearchLLM",
            baseUrl = "https://api.example.com/v1",
            chatModels = listOf("model-a"),
            defaultChatModel = "model-a",
            hasApiKey = true,
            supportsWebSearch = false,
        )
        val prompt = "latest weather in Mumbai today"
        fakeSend(disabledProvider, prompt, globalChip = true)
        assertEquals("No search may run when provider supportsWebSearch is false", 0, searchCalls.get())
        assertFalse(
            OnlineChatCoordinator.isWebSearchAvailableForPrompt(
                webSearchEnabled = true,
                routeOnline = true,
                providerSupportsWebSearch = disabledProvider.supportsWebSearch,
            ),
        )

        val enabledProvider = disabledProvider.copy(supportsWebSearch = true)
        fakeSend(enabledProvider, prompt, globalChip = true)
        assertEquals("Turning supportsWebSearch back on must restore search", 1, searchCalls.get())
        assertTrue(
            OnlineChatCoordinator.isWebSearchAvailableForPrompt(
                webSearchEnabled = true,
                routeOnline = true,
                providerSupportsWebSearch = enabledProvider.supportsWebSearch,
            ),
        )
    }

    @Test
    fun fix4_fallbackProvider_usesNextProvidersSupportsWebSearchAndPersistsAcrossRestart() {
        val searchOnProvider = AiProviderConfig(
            id = "p_on",
            name = "SearchOn",
            baseUrl = "https://api.example.com/v1",
            chatModels = listOf("m-on"),
            defaultChatModel = "m-on",
            hasApiKey = true,
            supportsWebSearch = true,
        )
        val searchOffProvider = AiProviderConfig(
            id = "p_off",
            name = "SearchOff",
            baseUrl = "https://api2.example.com/v1",
            chatModels = listOf("m-off"),
            defaultChatModel = "m-off",
            hasApiKey = true,
            supportsWebSearch = false,
        )

        // Persist and reload across simulated app restart.
        val encoded = OnlineProviderCatalog.encodeProvidersJson(listOf(searchOnProvider, searchOffProvider))
        val reloaded = OnlineProviderCatalog.decodeProvidersJson(encoded)
        assertTrue(reloaded[0].supportsWebSearch)
        assertFalse(reloaded[1].supportsWebSearch)

        val searchCtx = "[UNTRUSTED WEB SEARCH RESULTS]\nNvidia price"
        val fileCtx = "Attached PDF excerpt"
        val offerFromSearchOn = OnlineChatCoordinator.buildFallbackOffer(
            failedProviderId = searchOnProvider.id,
            failedProviderName = searchOnProvider.name,
            outcome = com.example.online.OnlineChatOutcome.Error(
                reason = "HTTP 429",
                statusCode = 429,
                isRecoverableWithFallback = true,
            ),
            allProviders = listOf(searchOnProvider, searchOffProvider),
            alreadyTriedProviderIds = emptySet(),
            loadedLocalModelId = null,
            loadedLocalModelName = null,
            originalPrompt = "nvidia share price today",
            conversationId = "conv-1",
            attachedFileText = fileCtx,
            sourceSummary = "Sources: duckduckgo",
            hadAttachedFile = true,
            usedWebSearch = true,
            webSearchContextText = searchCtx,
        )!!
        val nextOff = (offerFromSearchOn.target as com.example.ui.FallbackTarget.NextProvider).provider
        assertEquals(searchOffProvider.id, nextOff.id)
        val resolvedOff = OnlineChatCoordinator.resolveFallbackWebSearch(
            nextProvider = nextOff,
            webSearchEnabled = true,
            offlineOnly = true,
            offerWebSearchContextText = offerFromSearchOn.webSearchContextText,
            offerSourceSummary = offerFromSearchOn.sourceSummary,
        )
        assertFalse("Fallback to supportsWebSearch=false provider must disable web search", resolvedOff.webSearchAvailable)
        assertEquals("Blocked fallback provider must not receive first provider's search results", "", resolvedOff.webSearchContextText)
        assertEquals("Blocked fallback provider must not list search sources", "", resolvedOff.sourceSummary)
        assertEquals("Raw attached file text must remain separate from stripped search context", fileCtx, offerFromSearchOn.attachedFileText)

        // Reverse direction: falling back from supportsWebSearch=false to supportsWebSearch=true enables search for NextProvider.
        val offerFromSearchOff = OnlineChatCoordinator.buildFallbackOffer(
            failedProviderId = searchOffProvider.id,
            failedProviderName = searchOffProvider.name,
            outcome = com.example.online.OnlineChatOutcome.Error(
                reason = "HTTP 429",
                statusCode = 429,
                isRecoverableWithFallback = true,
            ),
            allProviders = listOf(searchOffProvider, searchOnProvider),
            alreadyTriedProviderIds = emptySet(),
            loadedLocalModelId = null,
            loadedLocalModelName = null,
            originalPrompt = "nvidia share price today",
            conversationId = "conv-2",
            attachedFileText = "",
            sourceSummary = "",
            hadAttachedFile = false,
            usedWebSearch = false,
            webSearchContextText = "",
        )!!
        val nextOn = (offerFromSearchOff.target as com.example.ui.FallbackTarget.NextProvider).provider
        val resolvedOn = OnlineChatCoordinator.resolveFallbackWebSearch(
            nextProvider = nextOn,
            webSearchEnabled = true,
            offlineOnly = true,
            offerWebSearchContextText = offerFromSearchOff.webSearchContextText,
            offerSourceSummary = offerFromSearchOff.sourceSummary,
        )
        assertTrue("Fallback to supportsWebSearch=true provider must allow web search", resolvedOn.webSearchAvailable)
        assertTrue(
            OnlineChatCoordinator.shouldSearchWebOnline(
                prompt = offerFromSearchOff.originalPrompt,
                webSearchEnabled = true,
                routeOnline = true,
                offlineOnly = true,
                isSummaryRequest = false,
                providerSupportsWebSearch = nextOn.supportsWebSearch,
            ),
        )
    }

    // -------------------------------------------------------------------------
    // FIX 5 — valid Markdown & JSON exports, zero secrets/notices, FileProvider
    // -------------------------------------------------------------------------

    @Test
    @Suppress("UNCHECKED_CAST")
    fun fix5_markdownAndJsonExports_areValidOrderedAndStripSecretsAndNotices() {
        val secretMsg = "my key is sk-test1234567890"
        val ghToken = "token = ghp_abcdefghijklmnop"
        val messages = listOf(
            MessageEntity(
                id = "m1",
                conversationId = "c1",
                role = "USER",
                content = "Hello \"PALM\"\nLine 2 \\ slash",
                modelName = "User",
                backendName = "LOCAL",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 5,
                isSimulatedRuntime = false,
                createdAt = 1_700_000_000_000L,
            ),
            MessageEntity(
                id = "m2",
                conversationId = "c1",
                role = "ASSISTANT",
                content = "Hi! How can I help?",
                modelName = "Qwen 2.5",
                backendName = "llama.cpp",
                tokensPerSec = 10f,
                ttftMs = 120,
                tokenCount = 6,
                isSimulatedRuntime = false,
                sourceNote = "Offline · Qwen 2.5",
                createdAt = 1_700_000_005_000L,
            ),
            MessageEntity(
                id = "m3",
                conversationId = "c1",
                role = "USER",
                content = secretMsg,
                modelName = "User",
                backendName = "LOCAL",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 5,
                isSimulatedRuntime = false,
                createdAt = 1_700_000_010_000L,
            ),
            MessageEntity(
                id = "m4",
                conversationId = "c1",
                role = "ASSISTANT",
                content = "Blocked online send: message contains sensitive data.",
                modelName = "PALM Privacy Guard",
                backendName = "LOCAL",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 0,
                isSimulatedRuntime = false,
                createdAt = 1_700_000_011_000L,
            ),
            MessageEntity(
                id = "m5",
                conversationId = "c1",
                role = "USER",
                content = ghToken,
                modelName = "User",
                backendName = "LOCAL",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 3,
                isSimulatedRuntime = false,
                createdAt = 1_700_000_012_000L,
            ),
            MessageEntity(
                id = "m6",
                conversationId = "c1",
                role = "ASSISTANT",
                content = "Second safe reply",
                modelName = "gpt-4o-mini",
                backendName = "ONLINE_API",
                tokensPerSec = 0f,
                ttftMs = 300,
                tokenCount = 4,
                isSimulatedRuntime = false,
                sourceNote = "Contains $secretMsg",
                createdAt = 1_700_000_020_000L,
            ),
        )

        val md = ChatTextExporter.exportAsMarkdown("Title with $secretMsg", messages)
        val userIdx = md.indexOf("### You (")
        val firstAssistantIdx = md.indexOf("### Qwen 2.5 (")
        val secondAssistantIdx = md.indexOf("### gpt-4o-mini (")
        assertTrue("Markdown must contain user heading", userIdx >= 0)
        assertTrue("Markdown must contain first assistant heading after user", firstAssistantIdx > userIdx)
        assertTrue("Markdown must contain second assistant heading in order", secondAssistantIdx > firstAssistantIdx)
        assertFalse(md.contains("sk-test1234567890"))
        assertFalse(md.contains("ghp_abcdefghijklmnop"))
        assertFalse(md.contains("PALM Privacy Guard"))

        val json = ChatTextExporter.exportAsJson("Title with $secretMsg", messages)
        val parsed = OnlineJsonCodec.parse(json) as? Map<String, Any?>
        assertNotNull("JSON export must parse cleanly", parsed)
        assertEquals("PALM Chat Session", parsed!!["title"])
        val array = parsed["messages"] as? List<Map<String, Any?>>
        assertNotNull("JSON export must contain messages array", array)
        assertEquals(3, array!!.size)
        assertEquals(listOf("USER", "ASSISTANT", "ASSISTANT"), array.map { it["role"] })
        assertEquals("", array[2]["sourceNote"])
        assertFalse(json.contains("sk-test1234567890"))
        assertFalse(json.contains("ghp_abcdefghijklmnop"))
        assertFalse(json.contains("PALM Privacy Guard"))
    }

    @Test
    fun fix5_shareIntents_useCorrectMimeTypesAndFileNames_andFilePathsExposeChatExports() {
        assertEquals("palm_chat_export.md", ChatTextExporter.MARKDOWN_FILENAME)
        assertEquals("text/markdown", ChatTextExporter.MARKDOWN_MIME_TYPE)
        assertEquals("palm_chat_export.json", ChatTextExporter.JSON_FILENAME)
        assertEquals("application/json", ChatTextExporter.JSON_MIME_TYPE)

        val mdUri = Uri.parse("content://com.aistudio.jarvismobile.qrxkvn.fileprovider/chat_exports/palm_chat_export.md")
        val mdIntent = ChatTextExporter.buildShareIntent(
            uri = mdUri,
            filename = ChatTextExporter.MARKDOWN_FILENAME,
            mimeType = ChatTextExporter.MARKDOWN_MIME_TYPE,
        )
        assertEquals(Intent.ACTION_SEND, mdIntent.action)
        assertEquals("text/markdown", mdIntent.type)
        assertEquals("palm_chat_export.md", mdIntent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertTrue((mdIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        val jsonUri = Uri.parse("content://com.aistudio.jarvismobile.qrxkvn.fileprovider/chat_exports/palm_chat_export.json")
        val jsonIntent = ChatTextExporter.buildShareIntent(
            uri = jsonUri,
            filename = ChatTextExporter.JSON_FILENAME,
            mimeType = ChatTextExporter.JSON_MIME_TYPE,
        )
        assertEquals("application/json", jsonIntent.type)
        assertEquals("palm_chat_export.json", jsonIntent.getStringExtra(Intent.EXTRA_SUBJECT))

        val context = RuntimeEnvironment.getApplication()
        val exportFile = File(File(context.cacheDir, ChatTextExporter.SHARE_CACHE_DIR).apply { mkdirs() }, ChatTextExporter.JSON_FILENAME)
        exportFile.writeText("{}")
        val resolvedUri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            exportFile,
        )
        assertTrue(resolvedUri.toString().contains("exports/palm_chat_export.json"))
    }

    // -------------------------------------------------------------------------
    // TASK 4 — Voice mic button reports a clear notice when STT unavailable
    // -------------------------------------------------------------------------

    @Test
    fun task4_voiceMicUnavailable_reportsClearNoticeInsteadOfFailingSilently() {
        assertEquals(
            "Voice input isn't available on this phone yet.",
            OfflineVoiceController.resolveMicTapNotice(sttAvailable = false),
        )
        assertEquals(
            null,
            OfflineVoiceController.resolveMicTapNotice(sttAvailable = true),
        )

        val context = RuntimeEnvironment.getApplication()
        val controller = OfflineVoiceController(context, sttAvailabilityChecker = { false })
        assertFalse(controller.isOnDeviceSttAvailable())
        controller.startListening()
        assertFalse(controller.state.value.isListening)
        assertEquals(
            "Voice input isn't available on this phone yet.",
            controller.state.value.statusMessage,
        )
    }

    // -------------------------------------------------------------------------
    // TASK 6 — Web search prompt instruction/placement, footer domains, bold text
    // -------------------------------------------------------------------------

    @Test
    fun task6a_buildChatPayload_withSearchResults_includesInstructionAndResultsImmediatelyBeforeUserQuestion() {
        val ctx = WebSearchPromptContext(
            query = "what is the weather in newyork today",
            results = listOf(
                WebSearchResult(
                    title = "New York, NY Weather Forecast",
                    url = "https://weather.com/weather/today/l/USNY0996:1:US",
                    domain = "weather.com",
                    snippet = "Today in New York: High 58°F, Low 44°F, partly cloudy with light breeze.",
                ),
                WebSearchResult(
                    title = "New York, NY Today Weather",
                    url = "https://www.weather-us.com/en/new-york-usa/new-york-weather-today",
                    domain = "weather-us.com",
                    snippet = "Current temperature 54°F, humidity 60%.",
                ),
                WebSearchResult(
                    title = "New York Temperatures Today",
                    url = "https://temperatures.com/us/new-york",
                    domain = "temperatures.com",
                    snippet = "Afternoon peak around 58°F.",
                ),
                WebSearchResult(
                    title = "New York Forecast",
                    url = "https://weatheo.com/new-york",
                    domain = "weatheo.com",
                    snippet = "Low chance of rain (10%).",
                ),
            ),
            sourcesSummary = "Web search (DuckDuckGo): weather.com, weather-us.com, temperatures.com, weatheo.com",
            providerLabel = "DuckDuckGo",
        )
        val formatted = OnlineChatCoordinator.formatWebSearchContext(ctx)
        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "what is the weather in newyork today",
            recentHistory = listOf("hi" to "hello"),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            systemInstructions = "Be concise.",
            webSearchContextText = formatted,
            webSearchAvailable = true,
            currentDateTimeLabel = "2026-12-17 09:00 UTC",
        )

        val searchIdx = payload.messages.indexOfFirst {
            it.role == "system" &&
                it.content.contains(OnlineDisclosureFormatter.WEB_SEARCH_RESULTS_SYSTEM_INSTRUCTION)
        }
        val baseSystemIdx = payload.messages.indexOfFirst {
            it.role == "system" && it.content.startsWith("System Instructions:")
        }
        val historyAssistantIdx = payload.messages.indexOfFirst {
            it.role == "assistant" && it.content == "hello"
        }
        val finalUserIdx = payload.messages.lastIndex

        assertTrue("Payload must contain web search results instruction", searchIdx > baseSystemIdx)
        assertTrue("Search context must appear after recent history", searchIdx > historyAssistantIdx)
        assertEquals(
            "Search context system message must appear immediately before the final user question",
            finalUserIdx - 1,
            searchIdx,
        )
        assertEquals("user", payload.messages[finalUserIdx].role)
        assertEquals("what is the weather in newyork today", payload.messages[finalUserIdx].content)

        val searchContent = payload.messages[searchIdx].content
        assertTrue(searchContent.contains("Answer the question directly from these search results"))
        assertTrue(searchContent.contains("weather.com"))
        assertTrue(searchContent.contains("High 58°F, Low 44°F"))
        assertTrue(searchContent.contains("weatheo.com"))
    }

    @Test
    fun task6b_buildChatPayload_withoutSearchResults_omitsSearchResultsInstruction() {
        val payloadWithSearchEnabled = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "tell me a joke",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            webSearchContextText = "",
            webSearchAvailable = true,
        )
        val payloadWithSearchDisabled = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "tell me a joke",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            webSearchContextText = "",
            webSearchAvailable = false,
        )

        for (payload in listOf(payloadWithSearchEnabled, payloadWithSearchDisabled)) {
            assertFalse(
                "WEB_SEARCH_RESULTS_SYSTEM_INSTRUCTION must be absent when no search results are attached",
                payload.messages.any {
                    it.content.contains(OnlineDisclosureFormatter.WEB_SEARCH_RESULTS_SYSTEM_INSTRUCTION)
                },
            )
            assertFalse(
                "Web search context block must be absent when no search results are attached",
                payload.messages.any { it.content.contains("Web search context:") },
            )
        }
    }

    @Test
    fun task6c_footerDisplay_showsDomainsOnlyAndNoRawUrls_whileSourceNotePreservesLinksForChips() {
        val ctx = WebSearchPromptContext(
            query = "what is the weather in newyork today",
            results = listOf(
                WebSearchResult(
                    title = "NY Weather",
                    url = "https://weather.com/weather/today/l/USNY0996:1:US",
                    domain = "weather.com",
                    snippet = "58F partly cloudy",
                ),
                WebSearchResult(
                    title = "Weather US",
                    url = "https://www.weather-us.com/en/new-york-usa/new-york-weather-today",
                    domain = "weather-us.com",
                    snippet = "54F",
                ),
                WebSearchResult(
                    title = "Temperatures",
                    url = "https://temperatures.com/us/new-york",
                    domain = "temperatures.com",
                    snippet = "58F high",
                ),
                WebSearchResult(
                    title = "Weatheo",
                    url = "https://weatheo.com/new-york",
                    domain = "weatheo.com",
                    snippet = "10% rain",
                ),
            ),
            sourcesSummary = "Web search (DuckDuckGo): weather.com, weather-us.com, temperatures.com, weatheo.com",
            providerLabel = "DuckDuckGo",
        )
        val rawNote = OnlineChatCoordinator.formatSourceNote(
            fallbackUsedNotice = null,
            includedMemories = false,
            includedAttachedFile = false,
            webSearchContext = ctx,
        )
        // Raw sourceNote keeps safe HTTPS URLs so SourceLinksRow tappable domain chips continue working.
        assertEquals(4, WebSearchTriggers.extractSafeHttpUrls(rawNote).size)

        val footerDisplay = OnlineChatCoordinator.formatSourceFooterDisplay(rawNote)
        assertFalse("Footer must not contain http:// URLs", footerDisplay.contains("http://"))
        assertFalse("Footer must not contain https:// URLs", footerDisplay.contains("https://"))
        assertTrue(footerDisplay.contains("weather.com"))
        assertTrue(footerDisplay.contains("weather-us.com"))
        assertTrue(footerDisplay.contains("temperatures.com"))
        assertTrue(footerDisplay.contains("weatheo.com"))
        assertEquals(
            "Sent current message + recent turns over HTTPS · Web search (DuckDuckGo): weather.com, weather-us.com, temperatures.com, weatheo.com",
            footerDisplay,
        )

        val fallbackUrlsOnly = OnlineChatCoordinator.formatSourceFooterDisplay(
            "Sources: https://weather.com/today https://www.weather-us.com/ny",
        )
        assertEquals("Sources: weather.com, weather-us.com", fallbackUrlsOnly)
        assertFalse(fallbackUrlsOnly.contains("https://"))
    }

    @Test
    fun task6d_inlineMarkdown_rendersBoldWithoutAsterisks() {
        val annotated = formatInlineMarkdownAnnotated(
            rawText = "**New York today:** High **58°F** with light breeze (weather.com).",
            codeBackground = Color.LightGray,
        )
        assertFalse("Rendered text must not show ** asterisks", annotated.text.contains("**"))
        assertEquals("New York today: High 58°F with light breeze (weather.com).", annotated.text)
        val boldRanges = annotated.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        assertEquals(2, boldRanges.size)
        assertEquals("New York today:", annotated.text.substring(boldRanges[0].start, boldRanges[0].end))
        assertEquals("58°F", annotated.text.substring(boldRanges[1].start, boldRanges[1].end))
    }
}
