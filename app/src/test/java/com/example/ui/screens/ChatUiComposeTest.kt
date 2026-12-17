package com.example.ui.screens

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.example.domain.model.HardwareProfile
import com.example.ui.JarvisUiState
import com.example.ui.StreamingScrollPolicy
import com.example.ui.theme.JarvisTheme
import org.junit.Assert.assertEquals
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

    @Test
    fun streamingScroll_followsChunksStopsOnScrollUpAndResumesOnJumpTap() {
        var streamingText by mutableStateOf("Chunk 1\n")
        var messageCount by mutableStateOf(12)
        var autoFollowBottom by mutableStateOf(true)
        var isProgrammaticScroll by mutableStateOf(false)
        var capturedListState: androidx.compose.foundation.lazy.LazyListState? = null
        var capturedScope: kotlinx.coroutines.CoroutineScope? = null

        composeRule.setContent {
            JarvisTheme {
                val listState = rememberLazyListState()
                val scope = rememberCoroutineScope()
                capturedListState = listState
                capturedScope = scope
                val isPinnedToBottom by remember {
                    derivedStateOf {
                        StreamingScrollPolicy.isPinnedToBottom(
                            canScrollForward = listState.canScrollForward,
                            totalItemCount = listState.layoutInfo.totalItemsCount,
                        )
                    }
                }
                LaunchedEffect(listState) {
                    snapshotFlow { listState.isScrollInProgress to isPinnedToBottom }
                        .collect { (scrolling, pinned) ->
                            if (scrolling && !isProgrammaticScroll) {
                                autoFollowBottom = pinned
                            }
                        }
                }
                LaunchedEffect(messageCount, streamingText, listState.layoutInfo.totalItemsCount) {
                    val totalItems = listState.layoutInfo.totalItemsCount
                    if (totalItems > 0 && StreamingScrollPolicy.shouldAutoScroll(autoFollowBottom, listState.isScrollInProgress)) {
                        val lastIndex = totalItems - 1
                        isProgrammaticScroll = true
                        try {
                            listState.scrollToItem(lastIndex)
                            val info = listState.layoutInfo
                            val lastInfo = info.visibleItemsInfo.lastOrNull { it.index == lastIndex }
                            if (lastInfo != null) {
                                val overflow = StreamingScrollPolicy.computeBottomScrollOverflow(
                                    itemOffset = lastInfo.offset,
                                    itemSize = lastInfo.size,
                                    viewportEndOffset = info.viewportEndOffset,
                                )
                                if (overflow > 0) {
                                    listState.scrollBy(overflow.toFloat())
                                }
                            }
                        } finally {
                            isProgrammaticScroll = false
                        }
                    }
                }

                val treatAsNearBottom = isPinnedToBottom || (autoFollowBottom && streamingText.isNotEmpty())
                Box(modifier = Modifier.fillMaxWidth().height(320.dp)) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(messageCount) { idx ->
                            Box(modifier = Modifier.fillMaxWidth().height(60.dp)) {
                                Text("History $idx")
                            }
                        }
                        item(key = "streaming_active") {
                            Text(streamingText, modifier = Modifier.fillMaxWidth().testTag("streaming_item"))
                        }
                    }
                    if (StreamingScrollPolicy.shouldShowJumpToBottom(treatAsNearBottom, listState.layoutInfo.totalItemsCount)) {
                        SmallFloatingActionButton(
                            onClick = {
                                autoFollowBottom = true
                                scope.launch {
                                    val totalItems = listState.layoutInfo.totalItemsCount
                                    if (totalItems > 0) {
                                        val lastIndex = totalItems - 1
                                        isProgrammaticScroll = true
                                        try {
                                            listState.scrollToItem(lastIndex)
                                            val info = listState.layoutInfo
                                            val lastInfo = info.visibleItemsInfo.lastOrNull { it.index == lastIndex }
                                            if (lastInfo != null) {
                                                val overflow = StreamingScrollPolicy.computeBottomScrollOverflow(
                                                    itemOffset = lastInfo.offset,
                                                    itemSize = lastInfo.size,
                                                    viewportEndOffset = info.viewportEndOffset,
                                                )
                                                if (overflow > 0) {
                                                    listState.scrollBy(overflow.toFloat())
                                                }
                                            }
                                        } finally {
                                            isProgrammaticScroll = false
                                        }
                                    }
                                }
                            },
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

        // Stream multiple chunks until the single streaming item is taller than the 320dp viewport.
        repeat(6) { chunkIdx ->
            composeRule.runOnIdle {
                streamingText += (1..10).joinToString("\n") { "Chunk $chunkIdx line $it" } + "\n"
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                val ls = requireNotNull(capturedListState)
                val lastVisible = ls.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                assertEquals("Must stay on last item during streaming", ls.layoutInfo.totalItemsCount - 1, lastVisible)
                assertFalse("Must stay pinned at bottom pixels of tall streaming item", ls.canScrollForward)
            }
        }

        // Simulate user scrolling up and stopping auto-follow.
        composeRule.runOnIdle {
            autoFollowBottom = false
            val ls = requireNotNull(capturedListState)
            requireNotNull(capturedScope).launch {
                ls.scrollToItem(0)
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val ls = requireNotNull(capturedListState)
            assertTrue("List must remain scrolled up", ls.canScrollForward)
            assertEquals(0, ls.firstVisibleItemIndex)
        }
        composeRule.onNodeWithTag("chat_jump_to_bottom").assertIsDisplayed()

        // New streamed chunk arrives while user is scrolled up — must NOT snap back to bottom.
        composeRule.runOnIdle { streamingText += "Chunk while scrolled up\n" }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val ls = requireNotNull(capturedListState)
            assertTrue("Must not jump back while user is scrolled up", ls.canScrollForward)
            assertEquals(0, ls.firstVisibleItemIndex)
        }

        // Tap Jump-to-bottom — must resume auto-follow and land at the very bottom of the last item.
        composeRule.onNodeWithTag("chat_jump_to_bottom").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val ls = requireNotNull(capturedListState)
            val lastVisible = ls.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            assertTrue("Auto-follow must resume after tapping Jump-to-bottom", autoFollowBottom)
            assertEquals("Must jump to last item", ls.layoutInfo.totalItemsCount - 1, lastVisible)
            assertFalse("Must be pinned to bottom pixels after jump", ls.canScrollForward)
        }
    }
}
