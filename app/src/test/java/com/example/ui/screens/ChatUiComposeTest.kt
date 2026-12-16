package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import com.example.domain.model.HardwareProfile
import com.example.ui.JarvisUiState
import com.example.ui.StreamingScrollPolicy
import com.example.ui.theme.JarvisTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatUiComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testState(
        isGenerating: Boolean = false,
        streamingResponse: String? = null,
    ): JarvisUiState = JarvisUiState(
        isGenerating = isGenerating,
        streamingResponse = streamingResponse,
        hardwareProfile = HardwareProfile(
            deviceName = "Mi 10T",
            soc = "SD865",
            gpu = "Adreno 650",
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

    @Test
    fun composer_swapsSendToStopAndDisablesInputDuringReply() {
        var state by mutableStateOf(testState(isGenerating = false, streamingResponse = null))

        composeRule.setContent {
            JarvisTheme {
                ChatComposerBar(
                    state = state,
                    inputText = "Hello",
                    onInputTextChange = {},
                    pendingAttachments = emptyList(),
                    userAttachedFiles = emptyList(),
                    showAttachMenu = false,
                    onShowAttachMenuChange = {},
                    onPickDocument = {},
                    onPickImage = {},
                    onInspectAttachment = {},
                    onRemoveAttachment = {},
                    onOpenVoice = {},
                    onStopGeneration = {},
                    onSendClick = {},
                )
            }
        }

        composeRule.onNodeWithTag("chat_send_button").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("chat_prompt_input").assertIsEnabled()
        composeRule.onNodeWithTag("chat_stop_button").assertDoesNotExist()

        composeRule.runOnIdle { state = testState(isGenerating = true, streamingResponse = null) }
        composeRule.onNodeWithTag("chat_stop_button").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_prompt_input").assertIsNotEnabled()
        composeRule.onNodeWithTag("chat_send_button").assertDoesNotExist()

        composeRule.runOnIdle { state = testState(isGenerating = false, streamingResponse = "Streaming...") }
        composeRule.onNodeWithTag("chat_stop_button").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_prompt_input").assertIsNotEnabled()
    }

    @Test
    fun composer_rendersControlsAtLargeFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                JarvisTheme {
                    ChatComposerBar(
                        state = testState(isGenerating = true, streamingResponse = "Hi"),
                        inputText = "Scaled text",
                        onInputTextChange = {},
                        pendingAttachments = emptyList(),
                        userAttachedFiles = emptyList(),
                        showAttachMenu = false,
                        onShowAttachMenuChange = {},
                        onPickDocument = {},
                        onPickImage = {},
                        onInspectAttachment = {},
                        onRemoveAttachment = {},
                        onOpenVoice = {},
                        onStopGeneration = {},
                        onSendClick = {},
                    )
                }
            }
        }
        composeRule.onNodeWithTag("chat_prompt_input").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_stop_button").assertIsDisplayed()
    }

    @Test
    fun streamingScroll_showsJumpToBottomWhenUserScrollsUp() {
        var nearBottomResult = true
        var showJumpResult = false

        composeRule.setContent {
            JarvisTheme {
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = 0)
                val isNearBottom by remember {
                    derivedStateOf {
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        StreamingScrollPolicy.isNearBottom(lastVisible, 40)
                    }
                }
                val showJump = StreamingScrollPolicy.shouldShowJumpToBottom(isNearBottom, 40)
                nearBottomResult = isNearBottom
                showJumpResult = showJump

                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(40) { idx -> Text("Message $idx") }
                    }
                    if (showJump) {
                        SmallFloatingActionButton(
                            onClick = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .testTag("chat_jump_to_bottom"),
                        ) {
                            Text("Down")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse(nearBottomResult)
        assertTrue(showJumpResult)
        composeRule.onNodeWithTag("chat_jump_to_bottom").assertIsDisplayed()
    }
}
