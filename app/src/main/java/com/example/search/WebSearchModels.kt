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

/**
 * Pure-Kotlin heuristics for auto-triggering web search on current-info queries
 * and safely extracting HTTP/HTTPS source links from reply metadata.
 */
object WebSearchTriggers {
    private val CURRENT_INFO_PATTERNS = listOf(
        Regex("""\b(today|tonight|yesterday|this week|this month|this year|right now|currently|latest|recent|breaking|live|up to date|newest)\b"""),
        Regex("""\b(news|headlines|weather|forecast|temperature|stock|price|exchange rate|crypto|bitcoin|score|match|standings|election|schedule|release date|version)\b"""),
        Regex("""\b(who won|who is the current|what happened|what is the latest|when does|is .* open)\b"""),
        Regex("""\b(202[5-9]|203[0-9])\b"""),
    )

    private val SAFE_URL_REGEX = Regex("""https?://[^\s)\]>,"']+""", RegexOption.IGNORE_CASE)

    fun needsCurrentInfo(prompt: String): Boolean {
        val cleaned = prompt.trim().lowercase()
        if (cleaned.length < 4) return false
        return CURRENT_INFO_PATTERNS.any { it.containsMatchIn(cleaned) }
    }

    fun extractSafeHttpUrls(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return SAFE_URL_REGEX.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ':') }
            .filter { url ->
                val lower = url.lowercase()
                lower.startsWith("https://") || lower.startsWith("http://")
            }
            .distinct()
            .toList()
    }
}
