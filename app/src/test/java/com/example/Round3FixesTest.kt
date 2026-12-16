package com.example

import com.example.memory.SensitiveDataGuard
import com.example.search.WebSearchClient
import com.example.ui.OnlineChatCoordinator
import com.example.ui.OnlineSendGate
import com.example.voice.WakeWordListenerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Round3FixesTest {

    @Test
    fun secretScreen_blocksExplicitExamplesAndAllKnownKeyPrefixes() {
        val mustBlock = listOf(
            "my key is sk-test123",
            "token = ghp_abcdefghijklmnop",
            "sk-1234567890abcdef",
            "ghp_1234567890abcdefghijklmnop",
            "github_pat_11ABCDEFG0123456789_xyz",
            "AKIAIOSFODNN7EXAMPLE",
            "AIzaSyD-1234567890abcdef",
            "xoxb-123456-789012-abcdef",
            "xoxp-999999-888888-ghijkl",
            "hf_abcdefghij1234567890",
            "nvapi-1234567890abcdef1234",
            "sk_live_1234567890abcdef",
            "rk_live_1234567890abcdef",
        )
        for (sample in mustBlock) {
            assertTrue("Expected SensitiveDataGuard to block: $sample", SensitiveDataGuard.containsSensitiveData(sample))

            val promptGate = OnlineChatCoordinator.checkSendGate(
                isBusy = false,
                prompt = sample,
                attachedFileText = "",
            )
            assertTrue("Expected prompt send gate blocked for: $sample", promptGate is OnlineSendGate.Blocked)
            assertTrue(
                "Expected offline mode suggestion in notice for: $sample",
                (promptGate as OnlineSendGate.Blocked).reason.contains("offline", ignoreCase = true),
            )

            val fileGate = OnlineChatCoordinator.checkSendGate(
                isBusy = false,
                prompt = "Summarize this document",
                attachedFileText = "Document excerpt: $sample",
            )
            assertTrue("Expected file send gate blocked for: $sample", fileGate is OnlineSendGate.Blocked)

            val searchQuery = WebSearchClient.buildSafeQuery(sample)
            assertTrue("Expected web search query blocked for: $sample", searchQuery is WebSearchClient.SafeQueryResult.Blocked)
        }
    }

    @Test
    fun secretScreen_blocksBareAssignmentsOfSixOrMoreCharsAndKeepsKeywordRules() {
        val mustBlock = listOf(
            "key is abcdef",
            "key = 123456",
            "key: myval99",
            "token is abcdefg",
            "token = xyz9876",
            "token: tok_12345",
            "secret is hidden9",
            "secret = hunter22",
            "secret: s3cr3t!",
            "apikey is 12345678",
            "apikey=abcdef12",
            "apikey: 999888777",
            // Existing keyword rules
            "My password is superSecret123!",
            "api_key = 12345",
        )
        for (sample in mustBlock) {
            assertTrue("Expected blocked: $sample", SensitiveDataGuard.containsSensitiveData(sample))
        }

        // Shorter than 6 chars without a known prefix or secret keyword should not trip bare assignment rule
        assertFalse(SensitiveDataGuard.containsSensitiveData("key = abc12"))
    }

    @Test
    fun secretScreen_allowsNormalPrompts() {
        val mustAllow = listOf(
            "what is the weather today",
            "explain API design",
            "how do I key a dictionary in Python",
            "summarize the quarterly release notes",
            "task-12345 ask-me anything about Kotlin",
        )
        for (prompt in mustAllow) {
            assertFalse("Expected allowed: $prompt", SensitiveDataGuard.containsSensitiveData(prompt))
            val gate = OnlineChatCoordinator.checkSendGate(
                isBusy = false,
                prompt = prompt,
                attachedFileText = "",
            )
            assertTrue("Expected send gate allowed for: $prompt", gate is OnlineSendGate.Allowed)
            val searchQuery = WebSearchClient.buildSafeQuery(prompt)
            assertTrue("Expected web search query allowed for: $prompt", searchQuery is WebSearchClient.SafeQueryResult.Valid)
        }
    }

    @Test
    fun wakeWord_requiresConsentOnceAndShowsExactUnavailableMessage() {
        // Dialog is required only until consent is acknowledged
        assertTrue(WakeWordListenerController.shouldShowConsentDialog(consentAcknowledged = false))
        assertFalse(WakeWordListenerController.shouldShowConsentDialog(consentAcknowledged = true))

        val controller = WakeWordListenerController()

        // Without consent, refuse to enable even when STT and mic are available
        assertFalse(
            controller.start(
                hasMicPermission = true,
                isOnDeviceSttAvailable = true,
                consentAcknowledged = false,
            )
        )
        assertFalse(controller.state.value.isEnabled)
        assertFalse(controller.state.value.isActivelyListening)
        assertEquals(WakeWordListenerController.CONSENT_REQUIRED_MESSAGE, controller.state.value.statusNote)

        // With consent, but without on-device STT (e.g. Mi 10T), keep toggle off with exact message
        assertFalse(
            controller.start(
                hasMicPermission = true,
                isOnDeviceSttAvailable = false,
                consentAcknowledged = true,
            )
        )
        assertFalse(controller.state.value.isEnabled)
        assertFalse(controller.state.value.isActivelyListening)
        assertEquals(
            "Wake word needs on-device speech recognition, which this device does not have",
            controller.state.value.statusNote,
        )

        // With consent and on-device STT, but no mic permission, keep toggle off
        assertFalse(
            controller.start(
                hasMicPermission = false,
                isOnDeviceSttAvailable = true,
                consentAcknowledged = true,
            )
        )
        assertFalse(controller.state.value.isEnabled)

        // With consent, on-device STT, and mic permission, enable cleanly
        assertTrue(
            controller.start(
                hasMicPermission = true,
                isOnDeviceSttAvailable = true,
                consentAcknowledged = true,
            )
        )
        assertTrue(controller.state.value.isEnabled)
        assertTrue(controller.state.value.isActivelyListening)
    }
}
