package com.example

import com.example.online.AiProviderConfig
import com.example.online.OnlineApiClient
import com.example.online.OnlineChatOutcome
import com.example.online.OnlineDisclosureFormatter
import com.example.online.OnlineJsonCodec
import com.example.online.OnlineProviderCatalog
import com.example.online.OnlineTtsConfig
import com.example.search.WebSearchPromptContext
import com.example.search.WebSearchResult
import com.example.search.WebSearchTriggers
import com.example.ui.FallbackTarget
import com.example.ui.OnlineChatCoordinator
import com.example.online.OnlineTtsLimits
import com.example.online.OnlineTtsOutcome
import com.example.ui.OnlineSendGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineFlowIntegrationTest {

    @Test
    fun sseRequestEncoding_setsStreamFlag() {
        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Hi",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
        )
        val nonStream = OnlineJsonCodec.encodeChatRequest(payload, stream = false)
        assertTrue(nonStream.contains("\"stream\":false"))

        val stream = OnlineJsonCodec.encodeChatRequest(payload, stream = true)
        assertTrue(stream.contains("\"stream\":true"))
    }

    @Test
    fun sseLineParser_handlesDeltasUsageDoneErrorsAndNoise() {
        assertTrue(OnlineApiClient.parseSseLine("") is OnlineApiClient.Companion.SseParseResult.Ignore)
        assertTrue(OnlineApiClient.parseSseLine(": keep-alive") is OnlineApiClient.Companion.SseParseResult.Ignore)
        assertTrue(OnlineApiClient.parseSseLine("data: [DONE]") is OnlineApiClient.Companion.SseParseResult.Done)

        val delta = OnlineApiClient.parseSseLine(
            """data: {"model":"gpt-4o-mini","choices":[{"delta":{"content":"Hello "}}]}"""
        )
        assertTrue(delta is OnlineApiClient.Companion.SseParseResult.Delta)
        delta as OnlineApiClient.Companion.SseParseResult.Delta
        assertEquals("Hello ", delta.text)
        assertEquals("gpt-4o-mini", delta.model)

        val usage = OnlineApiClient.parseSseLine(
            """data: {"choices":[],"usage":{"total_tokens":37}}"""
        ) as OnlineApiClient.Companion.SseParseResult.Delta
        assertEquals(37, usage.totalTokens)

        val err = OnlineApiClient.parseSseLine("""data: {"error":{"message":"Quota exceeded"}}""")
        assertTrue(err is OnlineApiClient.Companion.SseParseResult.Error)
        assertEquals("Quota exceeded", (err as OnlineApiClient.Companion.SseParseResult.Error).reason)

        assertTrue(OnlineApiClient.parseSseLine("data: {broken") is OnlineApiClient.Companion.SseParseResult.Ignore)
    }

    @Test
    fun sendGate_blocksBusyStateAndSecretsInPromptOrFile() {
        val busy = OnlineChatCoordinator.checkSendGate(isBusy = true, prompt = "Hello", attachedFileText = "")
        assertTrue(busy is OnlineSendGate.Blocked)

        val secretPrompt = OnlineChatCoordinator.checkSendGate(
            isBusy = false,
            prompt = "api_key = sk-live-secret-987654321",
            attachedFileText = "",
        )
        assertTrue(secretPrompt is OnlineSendGate.Blocked)

        val secretFile = OnlineChatCoordinator.checkSendGate(
            isBusy = false,
            prompt = "Summarize this",
            attachedFileText = "password=SuperSecretPassword123!",
        )
        assertTrue(secretFile is OnlineSendGate.Blocked)

        val ok = OnlineChatCoordinator.checkSendGate(
            isBusy = false,
            prompt = "Summarize this doc",
            attachedFileText = "Quarterly sales increased by 12%.",
        )
        assertTrue(ok is OnlineSendGate.Allowed)
    }

    @Test
    fun autoSearchDetection_triggersForCurrentInfoAndSkipsSummariesOrOfflineOnly() {
        assertTrue(WebSearchTriggers.needsCurrentInfo("What is the latest news today?"))
        assertTrue(WebSearchTriggers.needsCurrentInfo("Bitcoin price right now"))
        assertTrue(WebSearchTriggers.needsCurrentInfo("Android 2026 release date"))
        assertFalse(WebSearchTriggers.needsCurrentInfo("Write a Kotlin function to reverse a list"))

        assertTrue(
            OnlineChatCoordinator.shouldSearchWebOnline(
                prompt = "Latest news today",
                webSearchEnabled = true,
                routeOnline = true,
                offlineOnly = false,
                isSummaryRequest = false,
            )
        )
        assertFalse(
            OnlineChatCoordinator.shouldSearchWebOnline(
                prompt = "Latest news today",
                webSearchEnabled = false,
                routeOnline = false,
                offlineOnly = true,
                isSummaryRequest = false,
            )
        )
        assertFalse(
            OnlineChatCoordinator.shouldSearchWebOnline(
                prompt = "what's my name",
                webSearchEnabled = true,
                routeOnline = true,
                offlineOnly = false,
                isSummaryRequest = false,
            )
        )
        assertFalse(
            OnlineChatCoordinator.shouldSearchWebOnline(
                prompt = "Summarize this latest report",
                webSearchEnabled = true,
                routeOnline = true,
                offlineOnly = false,
                isSummaryRequest = true,
            )
        )
    }

    @Test
    fun sourceUrls_extractedSafelyAndFormattedInSourceNote() {
        val ctx = WebSearchPromptContext(
            query = "kotlin",
            results = listOf(
                WebSearchResult("Kotlin Docs", "https://kotlinlang.org/docs/home.html", "kotlinlang.org", "Official docs"),
                WebSearchResult("Unsafe", "javascript:alert(1)", "bad", "Ignored"),
            ),
            sourcesSummary = "2 web results",
        )
        val note = OnlineChatCoordinator.formatSourceNote(
            fallbackUsedNotice = null,
            includedMemories = false,
            includedAttachedFile = false,
            webSearchContext = ctx,
        )
        val urls = WebSearchTriggers.extractSafeHttpUrls(note)
        assertEquals(listOf("https://kotlinlang.org/docs/home.html"), urls)
        assertFalse(note.contains("javascript:"))
    }

    @Test
    fun fallbackOffer_cascadesFromProviderToNextProviderToLocalToNull() {
        val openai = AiProviderConfig("provider_openai", "OpenAI", "https://api.openai.com/v1", listOf("gpt-4o-mini"), "gpt-4o-mini", true, hasApiKey = true)
        val groq = AiProviderConfig("provider_groq", "Groq", "https://api.groq.com/openai/v1", listOf("llama-3.3-70b-versatile"), "llama-3.3-70b-versatile", true, hasApiKey = true)
        val providers = listOf(openai, groq)

        val err429 = OnlineChatOutcome.Error("Rate limit", statusCode = 429, isRecoverableWithFallback = true)
        val offer1 = OnlineChatCoordinator.buildFallbackOffer(
            failedProviderId = openai.id,
            failedProviderName = openai.name,
            outcome = err429,
            allProviders = providers,
            alreadyTriedProviderIds = emptySet(),
            loadedLocalModelId = "local_qwen",
            loadedLocalModelName = "Qwen 3B",
            originalPrompt = "Hello",
            conversationId = "c1",
            attachedFileText = "",
            sourceSummary = "",
            hadAttachedFile = false,
            usedWebSearch = false,
        )
        assertNotNull(offer1)
        assertTrue(offer1!!.target is FallbackTarget.NextProvider)
        assertEquals("provider_groq", (offer1.target as FallbackTarget.NextProvider).provider.id)

        val err401 = OnlineChatOutcome.Error("Bad key", statusCode = 401, isRecoverableWithFallback = true)
        val offer2 = OnlineChatCoordinator.buildFallbackOffer(
            failedProviderId = groq.id,
            failedProviderName = groq.name,
            outcome = err401,
            allProviders = providers,
            alreadyTriedProviderIds = offer1.alreadyTriedProviderIds,
            loadedLocalModelId = "local_qwen",
            loadedLocalModelName = "Qwen 3B",
            originalPrompt = "Hello",
            conversationId = "c1",
            attachedFileText = "",
            sourceSummary = "",
            hadAttachedFile = false,
            usedWebSearch = false,
        )
        assertNotNull(offer2)
        assertTrue(offer2!!.target is FallbackTarget.LocalModel)
        assertEquals("local_qwen", (offer2.target as FallbackTarget.LocalModel).modelId)

        val offerNone = OnlineChatCoordinator.buildFallbackOffer(
            failedProviderId = groq.id,
            failedProviderName = groq.name,
            outcome = OnlineChatOutcome.Error("Bad request", statusCode = 400, isRecoverableWithFallback = false),
            allProviders = providers,
            alreadyTriedProviderIds = offer1.alreadyTriedProviderIds,
            loadedLocalModelId = "local_qwen",
            loadedLocalModelName = "Qwen 3B",
            originalPrompt = "Hello",
            conversationId = "c1",
            attachedFileText = "",
            sourceSummary = "",
            hadAttachedFile = false,
            usedWebSearch = false,
        )
        assertNull(offerNone)
    }

    @Test
    fun googleTtsRequestEncoding_clampsSpeedAndEncodesStandardVoice() {
        val slowJson = OnlineJsonCodec.encodeGoogleTtsRequest(
            text = "Hello PALM",
            languageCode = "en-US",
            voiceName = "en-US-Standard-C",
            ssmlGender = "NEUTRAL",
            speakingRate = 0.2f,
        )
        assertTrue(slowJson.contains("\"text\":\"Hello PALM\""))
        assertTrue(slowJson.contains("\"languageCode\":\"en-US\""))
        assertTrue(slowJson.contains("\"name\":\"en-US-Standard-C\""))
        assertTrue(slowJson.contains("\"audioEncoding\":\"MP3\""))
        assertTrue(slowJson.contains("\"speakingRate\":0.5"))

        val fastJson = OnlineJsonCodec.encodeGoogleTtsRequest(
            text = "Test",
            voiceName = "en-US-Standard-D",
            speakingRate = 3.0f,
        )
        assertTrue(fastJson.contains("\"name\":\"en-US-Standard-D\""))
        assertTrue(fastJson.contains("\"speakingRate\":2.0"))
    }

    @Test
    fun providerCatalog_roundTripsSupportsWebSearchFlag() {
        val input = listOf(
            AiProviderConfig(
                id = "p_search_on",
                name = "SearchOn",
                baseUrl = "https://api.example.com/v1",
                chatModels = listOf("m1"),
                defaultChatModel = "m1",
                isEnabled = true,
                supportsWebSearch = true,
            ),
            AiProviderConfig(
                id = "p_search_off",
                name = "SearchOff",
                baseUrl = "https://api2.example.com/v1",
                chatModels = listOf("m2"),
                defaultChatModel = "m2",
                isEnabled = true,
                supportsWebSearch = false,
            ),
        )
        val encoded = OnlineProviderCatalog.encodeProvidersJson(input)
        val decoded = OnlineProviderCatalog.decodeProvidersJson(encoded)
        assertEquals(2, decoded.size)
        assertTrue(decoded[0].supportsWebSearch)
        assertFalse(decoded[1].supportsWebSearch)

        assertFalse(
            OnlineChatCoordinator.shouldSearchWebOnline(
                prompt = "Latest news today",
                webSearchEnabled = true,
                routeOnline = true,
                offlineOnly = false,
                isSummaryRequest = false,
                providerSupportsWebSearch = false,
            )
        )
    }

    @Test
    fun onlineTtsConfig_requiresOptInKeyAndHttps() {
        val fresh = OnlineTtsConfig()
        assertFalse(fresh.enabled)
        assertFalse(fresh.hasApiKey)
        assertFalse(fresh.isReady)
        assertFalse(OnlineTtsConfig(enabled = true, hasApiKey = false).isReady)
        assertFalse(OnlineTtsConfig(enabled = true, hasApiKey = true, baseUrl = "http://insecure.example/v1").isReady)
        assertFalse(OnlineTtsConfig(enabled = true, hasApiKey = true, model = "  ").isReady)
        assertTrue(
            OnlineTtsConfig(
                enabled = true,
                hasApiKey = true,
                baseUrl = OnlineTtsLimits.GOOGLE_TTS_ENDPOINT,
                voice = OnlineTtsLimits.DEFAULT_GOOGLE_VOICE,
            ).isReady
        )
    }

    @Test
    fun onlineTtsDisabled_speaksLocallyWithoutNetworkCallOrGoogleNotice() = kotlinx.coroutines.test.runTest {
        var networkCalled = false
        val fakeClient = OnlineApiClient(
            connectivityChecker = { true },
            chatHttpClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    networkCalled = true
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(500)
                        .message("Unexpected")
                        .body(okhttp3.ResponseBody.create(null, "{}"))
                        .build()
                }
                .build(),
        )
        var spokenLocally: String? = null
        var onlinePlayed = false
        val notices = mutableListOf<String>()

        OnlineChatCoordinator.executeSpeak(
            config = OnlineTtsConfig(enabled = false, hasApiKey = true),
            offlineOnly = false,
            apiKey = "AIzaFakeTtsKey123",
            text = "Reply spoken with Android voice",
            speedPercent = 120,
            onlineApiClient = fakeClient,
            speakLocal = { spokenLocally = it },
            playOnlineAudio = { _, _ -> onlinePlayed = true },
            onNotice = { notices += it },
        )

        assertFalse("Disabled online TTS must not call Google client", networkCalled)
        assertFalse(onlinePlayed)
        assertEquals("Reply spoken with Android voice", spokenLocally)
        assertTrue("Disabled online TTS must emit no notice about Google", notices.isEmpty())
    }

    @Test
    fun onlineTtsEnabledWithNoKey_fallsBackToAndroidVoiceWithoutNetworkCall() = kotlinx.coroutines.test.runTest {
        var networkCalled = false
        val fakeClient = OnlineApiClient(
            connectivityChecker = { true },
            chatHttpClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    networkCalled = true
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(500)
                        .message("Unexpected")
                        .body(okhttp3.ResponseBody.create(null, "{}"))
                        .build()
                }
                .build(),
        )
        var spokenLocally: String? = null
        var onlinePlayed = false
        val notices = mutableListOf<String>()

        OnlineChatCoordinator.executeSpeak(
            config = OnlineTtsConfig(enabled = true, hasApiKey = false),
            offlineOnly = false,
            apiKey = null,
            text = "Fallback to phone voice",
            speedPercent = 100,
            onlineApiClient = fakeClient,
            speakLocal = { spokenLocally = it },
            playOnlineAudio = { _, _ -> onlinePlayed = true },
            onNotice = { notices += it },
        )

        assertFalse("Enabled online TTS with no key must not make a network call", networkCalled)
        assertFalse(onlinePlayed)
        assertEquals("Fallback to phone voice", spokenLocally)
        assertEquals(1, notices.size)
        assertTrue(notices.first().contains("Android TTS", ignoreCase = true))
    }

    @Test
    fun onlineBusyState_blocksSecondSendWhilePendingOrStreaming() {
        val pendingGate = OnlineChatCoordinator.checkSendGate(
            isBusy = true,
            prompt = "Second message while streaming",
            attachedFileText = "",
        )
        assertTrue(pendingGate is OnlineSendGate.Blocked)
        assertTrue((pendingGate as OnlineSendGate.Blocked).reason.contains("Wait", ignoreCase = true))

        val idleGate = OnlineChatCoordinator.checkSendGate(
            isBusy = false,
            prompt = "Next message after completion",
            attachedFileText = "",
        )
        assertTrue(idleGate is OnlineSendGate.Allowed)
    }

    @Test
    fun onlineWebSearch_screensSecretQueryAndSeparatesContextFromAttachments() {
        // Secret screening blocks search queries containing credentials.
        val blockedQuery = com.example.search.WebSearchClient.buildSafeQuery("api_key = sk-live-secret-999999999")
        assertTrue(blockedQuery is com.example.search.WebSearchClient.SafeQueryResult.Blocked)

        val validQuery = com.example.search.WebSearchClient.buildSafeQuery("latest Kotlin 2.1 release notes")
        assertTrue(validQuery is com.example.search.WebSearchClient.SafeQueryResult.Valid)

        // Web search context and source URLs are placed in their own system message,
        // separate from attached file text so long files or searches cannot overwrite each other.
        val ctx = WebSearchPromptContext(
            query = "latest Kotlin 2.1 release notes",
            results = listOf(
                WebSearchResult(
                    title = "Kotlin 2.1 Release",
                    url = "https://kotlinlang.org/docs/whatsnew21.html",
                    domain = "kotlinlang.org",
                    snippet = "Highlights of Kotlin 2.1.",
                ),
            ),
            sourcesSummary = "1 web result",
        )
        val searchText = OnlineChatCoordinator.formatWebSearchContext(ctx)
        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "What changed in Kotlin 2.1?",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            attachedFileText = "A".repeat(4500) + "_FILE_MARKER",
            webSearchContextText = searchText,
        )
        val systemMessages = payload.messages.filter { it.role == "system" }.map { it.content }
        assertTrue(systemMessages.any { it.contains("Web search context") && it.contains("https://kotlinlang.org/docs/whatsnew21.html") })
        assertTrue(systemMessages.any { it.startsWith("Attached file context:") })
    }

    @Test
    fun attachmentIsolation_oldFileTextNotRepeatedInLaterRequests() {
        // Turn 1 sends File A.
        val turn1 = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Summarize File A",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            attachedFileText = "UNIQUE_PALM_DOC_ALPHA_TEXT",
        )
        assertTrue(turn1.messages.any { it.role == "system" && it.content.contains("UNIQUE_PALM_DOC_ALPHA_TEXT") })

        // Turn 2 attaches ONLY File B (not File A).
        val turn2 = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Summarize File B",
            recentHistory = listOf("Summarize File A" to "Here is a brief summary."),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            attachedFileText = "UNIQUE_NEW_FILE_BETA_TEXT",
        )
        val turn2System = turn2.messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        assertTrue(turn2System.contains("UNIQUE_NEW_FILE_BETA_TEXT"))
        assertFalse(turn2System.contains("UNIQUE_PALM_DOC_ALPHA_TEXT"))

        // Turn 3 sends no attachment at all.
        val turn3 = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Thanks!",
            recentHistory = listOf("Summarize File B" to "Summary of B."),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            attachedFileText = "",
        )
        assertFalse(turn3.messages.any { it.role == "system" && it.content.contains("Attached file context:") })
        assertFalse(turn3.messages.any { it.content.contains("UNIQUE_PALM_DOC_ALPHA_TEXT") })
        assertFalse(turn3.messages.any { it.content.contains("UNIQUE_NEW_FILE_BETA_TEXT") })
    }

    @Test
    fun googleTtsClient_screensSecretsEnforcesHttpsHandlesOfflineAndDecodesAudio() = kotlinx.coroutines.test.runTest {
        var networkCalled = false
        val fakeAudio = byteArrayOf(1, 2, 3, 4, 5)
        val b64Audio = java.util.Base64.getEncoder().encodeToString(fakeAudio)
        val mockClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalled = true
                val req = chain.request()
                assertEquals("https://texttospeech.googleapis.com/v1/text:synthesize", req.url.toString())
                assertEquals("AIzaFakeTtsKey123", req.header("X-Goog-Api-Key"))
                val bodyJson = """{"audioContent":"$b64Audio"}"""
                okhttp3.Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(okhttp3.ResponseBody.create(null, bodyJson))
                    .build()
            }
            .build()

        val onlineClient = OnlineApiClient({ true }, mockClient)

        // Secret screening blocks without network call
        val secretOutcome = onlineClient.synthesizeGoogleTts("AIzaFakeTtsKey123", "my key is sk-test123")
        assertTrue(secretOutcome is OnlineTtsOutcome.Error)
        assertTrue((secretOutcome as OnlineTtsOutcome.Error).reason.contains("Android TTS", ignoreCase = true))
        assertFalse(networkCalled)

        // Non-HTTPS URL blocked without network call
        val httpOutcome = onlineClient.synthesizeGoogleTts(
            apiKey = "AIzaFakeTtsKey123",
            text = "Hello world",
            endpointUrl = "http://texttospeech.googleapis.com/v1/text:synthesize",
        )
        assertTrue(httpOutcome is OnlineTtsOutcome.Error)
        assertFalse(networkCalled)

        // Offline blocked without network call
        val offlineClient = OnlineApiClient({ false }, mockClient)
        val offlineOutcome = offlineClient.synthesizeGoogleTts("AIzaFakeTtsKey123", "Hello world")
        assertTrue(offlineOutcome is OnlineTtsOutcome.Error)
        assertFalse(networkCalled)

        // Valid request calls HTTPS endpoint and decodes Base64 MP3 bytes
        val successOutcome = onlineClient.synthesizeGoogleTts(
            apiKey = "AIzaFakeTtsKey123",
            text = "Hello PALM",
            speedPercent = 125,
            voiceName = "en-US-Standard-C",
        )
        assertTrue(networkCalled)
        assertTrue(successOutcome is OnlineTtsOutcome.Success)
        successOutcome as OnlineTtsOutcome.Success
        assertEquals("audio/mp3", successOutcome.mimeType)
        assertTrue(fakeAudio.contentEquals(successOutcome.audioBytes))

        // HTTP 401 returns error for Android TTS fallback
        val errClient = OnlineApiClient(
            { true },
            okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body(okhttp3.ResponseBody.create(null, """{"error":{"message":"Invalid key"}}"""))
                        .build()
                }
                .build(),
        )
        val errOutcome = errClient.synthesizeGoogleTts("AIzaBadKey", "Hello")
        assertTrue(errOutcome is OnlineTtsOutcome.Error)
    }
}

