package com.example

import com.example.chat.ChatTextExporter
import com.example.data.local.MessageEntity
import com.example.domain.model.PersonaCatalog
import com.example.online.AiProviderConfig
import com.example.online.ApiKeyVault
import com.example.online.Base64Codec
import com.example.online.OnlineChatOutcome
import com.example.online.OnlineDisclosureFormatter
import com.example.online.OnlineProviderCatalog
import com.example.online.VaultBackingStore
import com.example.online.VaultCipher
import com.example.voice.WakeWordPhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class Phase3To5FeaturesTest {

    private class InMemoryVaultStore : VaultBackingStore {
        val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }

    private class SimpleCipher : VaultCipher {
        override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
            val iv = byteArrayOf(1, 2, 3, 4)
            return iv to ByteArray(plaintext.size) { i -> (plaintext[i].toInt() xor 0x33).toByte() }
        }
        override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray =
            ByteArray(ciphertext.size) { i -> (ciphertext[i].toInt() xor 0x33).toByte() }
        override fun deleteKey() {}
    }

    private val b64 = object : Base64Codec {
        override fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        override fun decode(encoded: String): ByteArray = Base64.getDecoder().decode(encoded)
    }

    @Test
    fun providerCatalog_jsonRoundTripAndFallback() {
        val providers = listOf(
            AiProviderConfig(
                id = "provider_custom_1",
                name = "My Proxy",
                baseUrl = "https://proxy.example.com/v1",
                chatModels = listOf("model-a", "model-b"),
                defaultChatModel = "model-a",
                isEnabled = true,
                hasApiKey = false,
            ),
        )
        val json = OnlineProviderCatalog.encodeProvidersJson(providers)
        assertFalse(json.contains("hasApiKey"))
        val decoded = OnlineProviderCatalog.decodeProvidersJson(json)
        assertEquals(1, decoded.size)
        assertEquals("provider_custom_1", decoded.first().id)
        assertEquals("My Proxy", decoded.first().name)
        assertEquals(listOf("model-a", "model-b"), decoded.first().chatModels)

        val fallback = OnlineProviderCatalog.decodeProvidersJson("{not-valid-json")
        assertEquals(OnlineProviderCatalog.DEFAULT_PROVIDERS.size, fallback.size)
    }

    @Test
    fun apiKeyVault_multiSlotIsolationAndMasking() {
        val store = InMemoryVaultStore()
        val vault = ApiKeyVault(store, SimpleCipher(), b64)

        vault.saveApiKey("sk-openai-1234567890", keySlot = "provider_openai")
        vault.saveApiKey("gsk-groq-abcdefghijkl", keySlot = "provider_groq")
        vault.saveApiKey("img-short", keySlot = ApiKeyVault.IMAGE_SLOT)

        assertTrue(vault.hasApiKey("provider_openai"))
        assertTrue(vault.hasApiKey("provider_groq"))
        assertTrue(vault.hasApiKey(ApiKeyVault.IMAGE_SLOT))
        assertFalse(vault.hasApiKey("provider_openrouter"))

        assertEquals("sk-...7890", vault.getMaskedKey("provider_openai"))
        assertEquals("gsk...ijkl", vault.getMaskedKey("provider_groq"))
        assertEquals("img-short", vault.loadApiKey(ApiKeyVault.IMAGE_SLOT))
        assertNull(vault.getMaskedKey("provider_openrouter"))

        vault.deleteApiKey("provider_groq")
        assertFalse(vault.hasApiKey("provider_groq"))
        assertTrue(vault.hasApiKey("provider_openai"))
        assertTrue(vault.hasApiKey(ApiKeyVault.IMAGE_SLOT))
    }

    @Test
    fun onlineError_marksRecoverableFallbackFlag() {
        val rateLimited = OnlineChatOutcome.Error("Rate limit", statusCode = 429, isRecoverableWithFallback = true)
        assertTrue(rateLimited.isRecoverableWithFallback)
        assertEquals(429, rateLimited.statusCode)

        val badRequest = OnlineChatOutcome.Error("Bad prompt", statusCode = 400, isRecoverableWithFallback = false)
        assertFalse(badRequest.isRecoverableWithFallback)
    }

    @Test
    fun payload_includesSystemInstructionsWhenProvided() {
        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Explain coroutines",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            systemInstructions = "Be brief and use bullets.",
        )
        val sys = payload.messages.firstOrNull { it.role == "system" }
        assertNotNull(sys)
        assertTrue(sys!!.content.contains("Be brief and use bullets."))
    }

    @Test
    fun personaCatalog_resolvesPresetsAndCustom() {
        assertEquals("", PersonaCatalog.resolveInstructions(PersonaCatalog.PRESET_DEFAULT))
        assertTrue(PersonaCatalog.resolveInstructions(PersonaCatalog.PRESET_CONCISE).contains("concise", ignoreCase = true))
        assertEquals(
            "Speak like a pirate",
            PersonaCatalog.resolveInstructions(PersonaCatalog.PRESET_CUSTOM, "  Speak like a pirate  "),
        )
    }

    @Test
    fun wakeWordMatcher_handlesCasingAndPunctuation() {
        assertTrue(WakeWordPhraseMatcher.matchesWakeWord("Hey, PALM! What time is it?"))
        assertTrue(WakeWordPhraseMatcher.matchesWakeWord("ok palm"))
        assertFalse(WakeWordPhraseMatcher.matchesWakeWord("Good morning everyone"))
        assertFalse(WakeWordPhraseMatcher.matchesWakeWord("   "))
    }

    @Test
    fun chatTextExporter_exportsMarkdownAndJson() {
        val messages = listOf(
            MessageEntity(
                id = "m1",
                conversationId = "c1",
                role = "USER",
                content = "Hello \"PALM\"\nNext line",
                modelName = "User",
                backendName = "USER",
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = 0,
                createdAt = 1700000000000L,
            ),
            MessageEntity(
                id = "m2",
                conversationId = "c1",
                role = "ASSISTANT",
                content = "Hi there!",
                modelName = "gpt-4o-mini",
                backendName = "ONLINE_CHAT",
                tokensPerSec = 10f,
                ttftMs = 200,
                tokenCount = 5,
                createdAt = 1700000001000L,
                sourceNote = "Sent over HTTPS",
            ),
        )
        val md = ChatTextExporter.exportAsMarkdown("Test Chat", messages)
        assertTrue(md.contains("# Test Chat"))
        assertTrue(md.contains("### You"))
        assertTrue(md.contains("Hi there!"))
        assertTrue(md.contains("Sent over HTTPS"))

        val json = ChatTextExporter.exportAsJson("Test Chat", messages)
        assertTrue(json.contains("\"title\": \"Test Chat\""))
        assertTrue(json.contains("\"messageCount\": 2"))
        assertTrue(json.contains("Hello \\\"PALM\\\"\\nNext line"))
    }
}
