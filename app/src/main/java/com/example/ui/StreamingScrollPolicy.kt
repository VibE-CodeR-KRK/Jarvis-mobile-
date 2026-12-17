package com.example.ui

/**
 * Pure-Kotlin rules for chat streaming auto-scroll pinning, one-tap jump-to-bottom visibility,
 * and composer input locking during both local and online replies.
 */
object StreamingScrollPolicy {

    fun isNearBottom(
        lastVisibleItemIndex: Int,
        totalItemCount: Int,
        thresholdItems: Int = 1,
    ): Boolean {
        if (totalItemCount <= 0) return true
        return lastVisibleItemIndex >= (totalItemCount - 1 - thresholdItems)
    }

    fun isPinnedToBottom(
        canScrollForward: Boolean,
        totalItemCount: Int,
    ): Boolean = totalItemCount <= 0 || !canScrollForward

    fun computeBottomScrollOverflow(
        itemOffset: Int,
        itemSize: Int,
        viewportEndOffset: Int,
    ): Int = (itemOffset + itemSize - viewportEndOffset).coerceAtLeast(0)

    fun shouldAutoScroll(
        autoFollowBottom: Boolean,
        isUserScrolling: Boolean,
    ): Boolean = autoFollowBottom && !isUserScrolling

    fun shouldShowJumpToBottom(
        isNearBottom: Boolean,
        totalItemCount: Int,
    ): Boolean = totalItemCount > 0 && !isNearBottom

    /**
     * True whenever a local or online reply is pending, searching, or streaming.
     * Ensures the Send button is replaced by Stop and the text box is disabled on both paths.
     */
    fun isReplyActive(
        isGenerating: Boolean,
        streamingResponse: String?,
    ): Boolean = isGenerating || streamingResponse != null

    fun isComposerLocked(
        isGenerating: Boolean,
        streamingResponse: String?,
        isSwitchingModel: Boolean,
    ): Boolean = isReplyActive(isGenerating, streamingResponse) || isSwitchingModel
}
