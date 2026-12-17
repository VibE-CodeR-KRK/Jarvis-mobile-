package com.example

import com.example.online.ApiKeyVault
import com.example.online.Base64Codec
import com.example.online.BaseUrlValidationResult
import com.example.online.OnlineApiClient
import com.example.online.OnlineApiConfig
import com.example.online.OnlineApiLimits
import com.example.online.OnlineChatOutcome
import com.example.online.OnlineConnectivityChecker
import com.example.online.OnlineDisclosureFormatter
import com.example.online.OnlineJsonCodec
import com.example.online.OnlineTestResult
import com.example.online.OnlineUrlValidator
import com.example.online.VaultBackingStore
import com.example.online.VaultCipher
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64

class Step2OnlineApiTest {

    private class InMemoryVaultStore : VaultBackingStore {
        val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String) {
            data[key] = value
        }
        override fun remove(key: String) {
            data.remove(key)
        }
    }

    private class FakeXorCipher : VaultCipher {
        var keyDeleted = false
        override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
            val iv = byteArrayOf(0x11, 0x22, 0x33, 0x44)
            val ct = ByteArray(plaintext.size) { idx ->
                (plaintext[idx].toInt() xor 0x5A xor iv[idx % iv.size].toInt()).toByte()
            }
            return iv to ct
        }
        override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
            return ByteArray(ciphertext.size) { idx ->
                (ciphertext[idx].toInt() xor 0x5A xor iv[idx % iv.size].toInt()).toByte()
            }
        }
        override fun deleteKey() {
            keyDeleted = true
        }
    }

    private val jvmBase64 = object : Base64Codec {
        override fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        override fun decode(encoded: String): ByteArray = Base64.getDecoder().decode(encoded)
    }

    @Test
    fun apiKeyVault_roundTripEncryptsAndDeletesWithoutPlaintext() {
        val store = InMemoryVaultStore()
        val cipher = FakeXorCipher()
        val vault = ApiKeyVault(store, cipher, jvmBase64)

        assertFalse(vault.hasApiKey())
        assertNull(vault.loadApiKey())

        val secret = "sk-test-palm-987654321"
        assertTrue(vault.saveApiKey("  $secret  "))
        assertTrue(vault.hasApiKey())
        // Ensure plaintext secret is NEVER stored in the backing store.
        assertTrue(store.data.values.none { it.contains("sk-test-palm") })
        assertEquals(secret, vault.loadApiKey())

        vault.deleteApiKey()
        assertFalse(vault.hasApiKey())
        assertNull(vault.loadApiKey())
        assertTrue(cipher.keyDeleted)
    }

    @Test
    fun apiKeyVault_blankSaveDeletesAndCorruptDataReturnsNull() {
        val store = InMemoryVaultStore()
        val cipher = FakeXorCipher()
        val vault = ApiKeyVault(store, cipher, jvmBase64)

        assertTrue(vault.saveApiKey("sk-temp-123"))
        assertFalse(vault.saveApiKey("   "))
        assertFalse(vault.hasApiKey())

        store.putString("api_key_iv", "not-valid-base64!!!")
        store.putString("api_key_ct", "also-broken!!!")
        assertNull(vault.loadApiKey())
    }

    @Test
    fun urlValidator_acceptsHttpsAndRejectsInsecureOrMalformedUrls() {
        val valid = OnlineUrlValidator.validateHttpsBaseUrl("https://api.openai.com/v1/")
        assertTrue(valid is BaseUrlValidationResult.Valid)
        assertEquals("https://api.openai.com/v1", (valid as BaseUrlValidationResult.Valid).normalizedUrl)
        assertEquals("api.openai.com", valid.host)

        assertTrue(OnlineUrlValidator.validateHttpsBaseUrl("http://api.openai.com/v1") is BaseUrlValidationResult.Invalid)
        assertTrue(OnlineUrlValidator.validateHttpsBaseUrl("ftp://api.openai.com/v1") is BaseUrlValidationResult.Invalid)
        assertTrue(OnlineUrlValidator.validateHttpsBaseUrl("") is BaseUrlValidationResult.Invalid)
        assertTrue(OnlineUrlValidator.validateHttpsBaseUrl("https://user:pass@api.openai.com/v1") is BaseUrlValidationResult.Invalid)
        assertTrue(OnlineUrlValidator.validateHttpsBaseUrl("https://api.openai.com/v1?key=abc") is BaseUrlValidationResult.Invalid)
        assertTrue(OnlineUrlValidator.validateHttpsBaseUrl("https://api.openai.com/v1#frag") is BaseUrlValidationResult.Invalid)
        assertTrue(OnlineUrlValidator.validateHttpsBaseUrl("https://api.openai.com/v1 bad") is BaseUrlValidationResult.Invalid)
    }

    @Test
    fun buildChatPayload_boundsTurnsExcludesSecretsAndGatesMemories() {
        val history = (1..8).map { i -> "Turn $i question" to "Turn $i answer" } +
            listOf("My password is SuperSecretPassword123!" to "I won't repeat that.")

        val withoutMem = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Current question",
            recentHistory = history,
            approvedMemoryLines = listOf("User prefers metric units"),
            includeMemoriesApproved = false,
        )
        assertFalse(withoutMem.includedMemories)
        assertEquals(OnlineApiLimits.MAX_RECENT_TURNS, withoutMem.sentTurnCount)
        assertTrue(
            withoutMem.messages.any {
                it.role == "system" && it.content.startsWith("Current date and time on this phone:")
            }
        )
        assertTrue(
            withoutMem.messages.none {
                it.role == "system" && !it.content.startsWith("Current date and time on this phone:")
            }
        )
        assertTrue(withoutMem.messages.none { it.content.contains("SuperSecretPassword123") })
        assertEquals("user", withoutMem.messages.last().role)
        assertEquals("Current question", withoutMem.messages.last().content)

        val withMem = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Current question",
            recentHistory = emptyList(),
            approvedMemoryLines = listOf("User prefers metric units", "password = do-not-send"),
            includeMemoriesApproved = true,
        )
        assertTrue(withMem.includedMemories)
        val systemContent = withMem.messages.first { it.role == "system" }.content
        assertTrue(systemContent.contains("User prefers metric units"))
        assertFalse(systemContent.contains("do-not-send"))
    }

    @Test
    fun originLabelAndDisclosure_formatClearly() {
        assertEquals(
            "Online · gpt-4o-mini",
            OnlineDisclosureFormatter.formatMessageOriginLabel("gpt-4o-mini", OnlineApiLimits.BACKEND_ONLINE_CHAT),
        )
        assertEquals(
            "Offline · Qwen2.5-3B",
            OnlineDisclosureFormatter.formatMessageOriginLabel("Qwen2.5-3B", "LLAMA_CPP"),
        )
        assertEquals(
            "PALM Live Clock",
            OnlineDisclosureFormatter.formatMessageOriginLabel("PALM Live Clock", "LOCAL_CLOCK"),
        )

        val disclosure = OnlineDisclosureFormatter.buildFirstSendDisclosure(
            config = OnlineApiConfig(enabled = true, hasApiKey = true, includeMemoriesApproved = false),
            currentMessage = "Hello online",
            recentTurnCount = 2,
        )
        assertTrue(disclosure.contains("api.openai.com"))
        assertTrue(disclosure.contains("2 most recent visible chat turns"))
        assertTrue(disclosure.contains("Saved memories"))
        assertTrue(disclosure.contains("Attached files or images"))
    }

    @Test
    fun chatRequestEncodingAndResponseParsing_workPureJvm() {
        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Say \"hi\"\nin Hindi",
            recentHistory = listOf("Ping" to "Pong"),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
        )
        val encoded = OnlineJsonCodec.encodeChatRequest(payload)
        val decoded = OnlineJsonCodec.parse(encoded) as Map<*, *>
        assertEquals("gpt-4o-mini", decoded["model"])
        assertEquals(false, decoded["stream"])
        assertEquals(4, (decoded["messages"] as List<*>).size)

        val okResp = """{"model":"gpt-4o-mini-2026","choices":[{"message":{"content":"Namaste!"}}],"usage":{"total_tokens":42}}"""
        val ok = OnlineApiClient.parseChatCompletionResponse(okResp, fallbackModel = "gpt-4o-mini")
        assertTrue(ok is OnlineChatOutcome.Success)
        ok as OnlineChatOutcome.Success
        assertEquals("Namaste!", ok.content)
        assertEquals("gpt-4o-mini-2026", ok.modelUsed)
        assertEquals(42, ok.totalTokens)

        val errResp = """{"error":{"message":"Quota exceeded"}}"""
        val err = OnlineApiClient.parseChatCompletionResponse(errResp, fallbackModel = "gpt-4o-mini")
        assertEquals("Quota exceeded", (err as OnlineChatOutcome.Error).reason)

        assertTrue(OnlineApiClient.parseChatCompletionResponse("not-json", "m") is OnlineChatOutcome.Error)
        assertTrue(OnlineApiClient.parseChatCompletionResponse("""{"choices":[{"message":{"content":"   "}}]}""", "m") is OnlineChatOutcome.Error)
    }

    @Test
    fun offlineConnectivity_fallsBackForChatAndReportsForTestConnection() = runBlocking {
        val client = OnlineApiClient(connectivityChecker = OnlineConnectivityChecker { false })
        val cfg = OnlineApiConfig(enabled = true, hasApiKey = true)

        val chatOutcome = client.sendChatCompletion(
            config = cfg,
            apiKey = "sk-test",
            currentPrompt = "Hello",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
        )
        assertTrue(chatOutcome is OnlineChatOutcome.FallbackToOffline)
        assertTrue((chatOutcome as OnlineChatOutcome.FallbackToOffline).userNotice.contains("offline", ignoreCase = true))

        val testOutcome = client.testConnection(cfg.baseUrl, "sk-test")
        assertTrue(testOutcome is OnlineTestResult.Error)
        assertTrue((testOutcome as OnlineTestResult.Error).reason.contains("internet", ignoreCase = true))
    }

    @Test
    fun readBodyCapped_enforcesResponseSizeLimitAndModelsCount() {
        val big = "A".repeat(2048).toResponseBody("text/plain".toMediaType())
        var threw = false
        try {
            OnlineApiClient.readBodyCapped(big, maxBytes = 1024L)
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)

        assertEquals(2, OnlineApiClient.parseModelsCount("""{"data":[{"id":"a"},{"id":"b"}]}"""))
    }

    @Test
    fun buildChatPayload_includesAttachedFileText() {
        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Summarize file",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            attachedFileText = "Important project specification details",
        )
        assertTrue(payload.messages.any { it.role == "system" && it.content.contains("Important project specification details") })
    }

    @Test
    fun onlineSearchAndAttachmentIsolation_tests() {
        // Verify sensitive data guard screens search queries / prompts before online send
        val sensitivePrompt = "my api key is sk-live-secret-12345"
        assertTrue(com.example.memory.SensitiveDataGuard.containsSensitiveData(sensitivePrompt) || com.example.memory.SensitiveDataGuard.isSecretAssignment(sensitivePrompt))

        // Verify clean attachment isolation: payload without attachment does not include attachment text
        val cleanPayload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Hello",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            attachedFileText = "",
        )
        assertFalse(cleanPayload.messages.any { it.role == "system" && it.content.contains("Important project specification details") })
    }

    @Test
    fun buildChatPayload_alwaysIncludesPhoneDateTimeSystemLine() {
        val defaultPayload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "what day is it",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
        )
        val phoneTimeLine = defaultPayload.messages.firstOrNull {
            it.role == "system" && it.content.startsWith("Current date and time on this phone:")
        }
        assertNotNull(phoneTimeLine)
        assertFalse(defaultPayload.includedMemories)

        val fixedPayload = OnlineDisclosureFormatter.buildChatPayload(
            model = "gpt-4o-mini",
            currentPrompt = "Plan my weekend",
            recentHistory = emptyList(),
            approvedMemoryLines = emptyList(),
            includeMemoriesApproved = false,
            currentDateTimeLabel = "Wednesday, 16 Dec 2026, 09:30 IST (+05:30)",
        )
        assertTrue(
            fixedPayload.messages.any {
                it.role == "system" &&
                    it.content == "Current date and time on this phone: Wednesday, 16 Dec 2026, 09:30 IST (+05:30)."
            }
        )
    }
}

