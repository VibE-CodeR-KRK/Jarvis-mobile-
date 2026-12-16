package com.example

import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.HardwareProfile
import com.example.online.AiProviderConfig
import com.example.online.ApiKeyVault
import com.example.online.ImageGenerationPolicy
import com.example.online.ModelPickerBuilder
import com.example.online.OnlineApiClient
import com.example.online.OnlineChatOutcome
import com.example.online.OnlineProviderCatalog
import com.example.online.Base64Codec
import com.example.online.VaultBackingStore
import com.example.online.VaultCipher
import com.example.ui.FallbackTarget
import com.example.ui.JarvisUiState
import com.example.ui.OnlineChatCoordinator
import com.example.ui.screens.ChatSpacing
import com.example.voice.PiperVoiceStatusLabels
import com.example.voice.ReflectiveSherpaOnnxTtsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class Round5FixesTest {

    private class FakeStore : VaultBackingStore {
        private val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }

    private class FakeCipher : VaultCipher {
        override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> =
            ByteArray(12) { 1 } to plaintext.map { (it.toInt() xor 0x3A).toByte() }.toByteArray()
        override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray =
            ciphertext.map { (it.toInt() xor 0x3A).toByte() }.toByteArray()
        override fun deleteKey() {}
    }

    private class FakeBase64 : Base64Codec {
        override fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        override fun decode(encoded: String): ByteArray = Base64.getDecoder().decode(encoded)
    }

    // ---- FIX 1: Image generation key isolation, Pictures/PALM plan, and Share plan ----

    @Test
    fun imageGeneration_neverUsesChatKeyAndBlocksWithoutDedicatedImageKey() {
        val vault = ApiKeyVault(FakeStore(), FakeCipher(), FakeBase64())
        vault.saveApiKey("sk-chat-only-secret-1234", keySlot = "provider_openai")
        vault.saveApiKey("sk-default-chat-secret-5678", keySlot = ApiKeyVault.DEFAULT_SLOT)

        assertFalse(vault.hasApiKey(ApiKeyVault.IMAGE_SLOT))
        val missingKey = ImageGenerationPolicy.resolveImageApiKey(vault.loadApiKey(ApiKeyVault.IMAGE_SLOT))
        assertNull(missingKey)
        assertFalse(ImageGenerationPolicy.canSendImageRequest(vault.loadApiKey(ApiKeyVault.IMAGE_SLOT)))
        assertFalse(ImageGenerationPolicy.canSendImageRequest("   "))

        vault.saveApiKey("sk-image-only-9999", keySlot = ApiKeyVault.IMAGE_SLOT)
        assertTrue(vault.hasApiKey(ApiKeyVault.IMAGE_SLOT))
        assertEquals(
            "sk-image-only-9999",
            ImageGenerationPolicy.resolveImageApiKey(vault.loadApiKey(ApiKeyVault.IMAGE_SLOT)),
        )
        assertTrue(ImageGenerationPolicy.canSendImageRequest(vault.loadApiKey(ApiKeyVault.IMAGE_SLOT)))
    }

    @Test
    fun imageGeneration_gallerySavePlanTargetsPicturesPalm() {
        val plan = ImageGenerationPolicy.buildGallerySavePlan(
            displayName = "../unsafe/my image?.png",
            mimeType = "IMAGE/PNG",
        )
        assertEquals("Pictures/PALM", plan.relativePath)
        assertEquals("image/png", plan.mimeType)
        assertEquals(1, plan.isPending)
        assertFalse(plan.displayName.contains('/'))
        assertFalse(plan.displayName.contains(".."))
        assertTrue(plan.displayName.endsWith(".png"))
    }

    @Test
    fun imageGeneration_shareIntentPlanUsesFileProviderAndSanitizesName() {
        val plan = ImageGenerationPolicy.buildShareIntentPlan(
            packageName = "com.aistudio.jarvismobile.qrxkvn",
            displayName = "gen/../../pic.webp",
            mimeType = "",
            chooserTitle = "Share generated image",
        )
        assertEquals("com.aistudio.jarvismobile.qrxkvn.fileprovider", plan.authority)
        assertEquals("image/png", plan.mimeType)
        assertTrue(plan.grantReadPermission)
        assertFalse(plan.safeFileName.contains('/'))
        assertFalse(plan.safeFileName.contains(".."))
        assertEquals("Share generated image", plan.chooserTitle)
    }

    // ---- FIX 2: HTTP 402 out-of-credits message and fallback offer ----

    @Test
    fun http402_returnsOutOfCreditsMessageAndOffersFallback() {
        val msg = OnlineApiClient.formatHttpError(
            code = 402,
            rawBytes = """{"error":{"message":"billing required"}}""".toByteArray(Charsets.UTF_8),
            prefix = "Online chat failed",
        )
        assertTrue(msg.contains("402"))
        assertTrue(msg.contains("credits", ignoreCase = true) || msg.contains("billing", ignoreCase = true))

        val p1 = OnlineProviderCatalog.DEFAULT_PROVIDERS[0].copy(hasApiKey = true)
        val p2 = OnlineProviderCatalog.DEFAULT_PROVIDERS[1].copy(hasApiKey = true)
        val outcome402 = OnlineChatOutcome.Error(
            reason = msg,
            statusCode = 402,
            isRecoverableWithFallback = true,
        )
        val offer = OnlineChatCoordinator.buildFallbackOffer(
            failedProviderId = p1.id,
            failedProviderName = p1.name,
            outcome = outcome402,
            allProviders = listOf(p1, p2),
            alreadyTriedProviderIds = emptySet(),
            loadedLocalModelId = null,
            loadedLocalModelName = null,
            originalPrompt = "hello",
            conversationId = "c1",
            attachedFileText = "",
            sourceSummary = "",
            hadAttachedFile = false,
            usedWebSearch = false,
        )
        assertNotNull(offer)
        assertEquals(p1.name, offer!!.failedProviderName)
        assertEquals(msg, offer.errorReason)
        assertTrue(offer.target is FallbackTarget.NextProvider)
        assertEquals(p2.id, (offer.target as FallbackTarget.NextProvider).provider.id)
    }

    // ---- FIX 3: Grouped model picker & Piper not-bundled status label ----

    @Test
    fun modelPickerBuilder_groupsLocalAndProvidersWithMetadataAndKeyStatus() {
        val localSpecs = JarvisSampleCatalog.curatedModels().take(2)
        val groqNoKey = AiProviderConfig(
            id = "provider_groq",
            name = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            chatModels = listOf("llama-3.1-8b-instant", "llama-3.3-70b-versatile"),
            defaultChatModel = "llama-3.1-8b-instant",
            isEnabled = true,
            hasApiKey = false,
            supportsWebSearch = true,
        )
        val openAiWithKey = AiProviderConfig(
            id = "provider_openai",
            name = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            chatModels = listOf("gpt-4o-mini"),
            defaultChatModel = "gpt-4o-mini",
            isEnabled = true,
            hasApiKey = true,
            supportsWebSearch = false,
        )

        val groups = ModelPickerBuilder.buildGroups(
            installedLocalModels = localSpecs,
            activeLocalModelId = localSpecs.first().id,
            providers = listOf(groqNoKey, openAiWithKey),
            activeProviderId = openAiWithKey.id,
            activeOnlineModel = "gpt-4o-mini",
            routeChatOnline = false,
        )

        assertEquals(3, groups.size)
        assertTrue(groups[0].isOffline)
        assertTrue(groups[0].title.contains("Offline"))
        assertTrue(groups[0].entries.all { it.isOffline && !it.needsKey && it.goodForTag.isNotBlank() && it.speedTag.isNotBlank() })
        assertTrue(groups[0].entries.first().isLoadedOrActive)

        val groqGroup = groups[1]
        assertFalse(groqGroup.isOffline)
        assertFalse(groqGroup.hasSavedKey)
        assertEquals("Fast", groqGroup.entries[0].speedTag)
        assertEquals("Thoughtful", groqGroup.entries[1].speedTag)
        assertTrue(groqGroup.entries.all { it.needsKey && it.goodForTag.isNotBlank() && it.supportsWebSearch })
        assertTrue(ModelPickerBuilder.formatEntryStatusLine(groqGroup.entries[0], hasSavedKey = false).contains("Add key"))
        assertTrue(ModelPickerBuilder.formatEntryStatusLine(groqGroup.entries[0], hasSavedKey = false).contains("Search"))

        val openAiGroup = groups[2]
        assertTrue(openAiGroup.hasSavedKey)
        assertFalse(openAiGroup.entries[0].supportsWebSearch)
        val statusLine = ModelPickerBuilder.formatEntryStatusLine(openAiGroup.entries[0], hasSavedKey = true)
        assertTrue(statusLine.contains("Key ready"))
        assertFalse(statusLine.contains("Search"))
    }

    @Test
    fun piperRuntime_notBundledAndLabelMatchesConstants() {
        val engine = ReflectiveSherpaOnnxTtsEngine()
        assertFalse(engine.isRuntimeBundled())
        assertTrue(PiperVoiceStatusLabels.RUNTIME_NOT_BUNDLED_LABEL.contains("not bundled", ignoreCase = true))
        assertTrue(PiperVoiceStatusLabels.RUNTIME_NOT_BUNDLED_LABEL.contains("Android TTS", ignoreCase = true))
        assertTrue(PiperVoiceStatusLabels.RUNTIME_NOT_BUNDLED_FALLBACK_REASON.contains("not bundled", ignoreCase = true))
    }

    // ---- Item 11 & 16: Shared spacing tokens & extracted JarvisUiState defaults ----

    @Test
    fun chatSpacing_enforcesMinTouchTargetAndConsistentScale() {
        assertTrue(ChatSpacing.MinTouchTarget.value >= 48f)
        assertTrue(ChatSpacing.BubblePaddingHorizontal.value > 0f)
        assertTrue(ChatSpacing.BubblePaddingVertical.value > 0f)
        assertTrue(ChatSpacing.InputCornerRadius.value >= ChatSpacing.ControlCornerRadius.value)
    }

    @Test
    fun jarvisUiState_defaultsStayOfflineFirstAndWakeWordOff() {
        val state = JarvisUiState(
            hardwareProfile = HardwareProfile(
                deviceName = "Test",
                soc = "SD865",
                gpu = "Adreno",
                dsp = "Hexagon",
                physicalRamGb = 8f,
                availableRamGb = 4f,
                lowMemoryThresholdMb = 512,
                isLowMemory = false,
                totalStorageGb = 128f,
                freeStorageGb = 60f,
                androidVersion = "12",
                abi = "arm64-v8a",
                processCpuElapsedMs = 0L,
                batteryTempC = 32f,
                thermalStatusCode = 0,
                thermalState = "Nominal",
                telemetrySourceLabel = "test",
                isLiveAndroidProbe = false,
            ),
        )
        assertTrue(state.offlineOnly)
        assertFalse(state.webSearchEnabled)
        assertFalse(state.routeChatOnline)
        assertFalse(state.wakeWordEnabled)
        assertFalse(state.wakeWordConsentAcknowledged)
        assertEquals(100, state.speechSpeedPercent)
    }
}
