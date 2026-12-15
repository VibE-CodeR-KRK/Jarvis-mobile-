package com.example.search

data class WebSearchResult(
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String,
)

data class WebSearchPromptContext(
    val query: String,
    val results: List<WebSearchResult>,
    val sourcesSummary: String,
    val providerLabel: String = "DuckDuckGo",
)

sealed class WebSearchOutcome {
    data class Success(
        val context: WebSearchPromptContext,
    ) : WebSearchOutcome()

    data class Empty(val query: String) : WebSearchOutcome()
    data class Blocked(val reason: String) : WebSearchOutcome()
    data class Failed(val reason: String) : WebSearchOutcome()
}

object WebSearchLimits {
    const val MAX_QUERY_CHARS = 160
    const val MAX_RESULTS = 5
    const val MAX_TITLE_CHARS = 120
    const val MAX_SNIPPET_CHARS = 360
    const val MAX_TOTAL_CONTEXT_CHARS = 1800
    const val MAX_RESPONSE_BYTES = 1_048_576L // 1 MB cap
}
