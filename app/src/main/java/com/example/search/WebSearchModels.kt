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
    private val NON_SEARCH_PATTERNS = listOf(
        // Personal / memory questions about the user
        Regex("""\b(my name|who am i|what(?:'s| is) my|where do i live|my age|my birthday|my favorite|my favourite|about me|remember about me|do you know my|what do you know about me|tell me about myself|my email|my phone|my job|my hobby|my hobbies)\b"""),
        // Greetings and short conversational turns
        Regex("""^(hi|hello|hey|yo|sup|good\s+(?:morning|afternoon|evening|night)|how are you|what'?s up|thanks|thank you|thx|ok|okay|cool|nice|great|bye|goodbye)[!.?\s]*$"""),
        // Questions about earlier turns in this chat
        Regex("""\b(earlier|previous message|last message|above|what did i (?:say|ask)|what did you (?:say|reply)|we talked about|our chat|this conversation|in this thread|summarize (?:our|this) chat)\b"""),
    )

    private val CURRENT_INFO_PATTERNS = listOf(
        Regex("""\b(today|tonight|yesterday|this week|this month|this year|right now|currently|latest|recent|breaking|live|up to date|newest)\b"""),
        Regex("""\b(news|headlines|weather|forecast|temperature|stock|price|exchange rate|crypto|bitcoin|score|match|standings|election|schedule|release date|launch date|version|specs)\b"""),
        Regex("""\b(who won|who is the current|what happened|what is the latest|when does|is .* open|who plays)\b"""),
        Regex("""\b(202[5-9]|203[0-9])\b"""),
        Regex("""\b(iphone\s+\d+|pixel\s+\d+|galaxy\s+s\d+|android\s+\d+|ios\s+\d+|wwdc|google\s+i/o|keynote|world cup|olympics|super bowl|ipl|nba|nfl)\b"""),
    )

    private val SAFE_URL_REGEX = Regex("""https?://[^\s)\]>,"']+""", RegexOption.IGNORE_CASE)

    fun isPersonalOrChatMeta(prompt: String): Boolean {
        val cleaned = prompt.trim().lowercase()
        if (cleaned.isEmpty()) return true
        return NON_SEARCH_PATTERNS.any { it.containsMatchIn(cleaned) }
    }

    fun needsCurrentInfo(prompt: String): Boolean {
        val cleaned = prompt.trim().lowercase()
        if (cleaned.length < 4) return false
        if (isPersonalOrChatMeta(cleaned)) return false
        if (LiveClockHelper.tryAnswerDateTime(prompt) != null) return false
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
