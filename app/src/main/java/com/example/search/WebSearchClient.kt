package com.example.search

import com.example.attachments.DocumentChunker
import com.example.memory.SensitiveDataGuard
import com.example.runtime.LocalInferenceRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class WebSearchClient(
    private val allowLoopbackHttpForTesting: Boolean = false,
    private val baseHtmlEndpoint: String = DEFAULT_HTML_ENDPOINT,
    private val baseInstantEndpoint: String = DEFAULT_INSTANT_ENDPOINT,
    private val baseNewsRssEndpoint: String = DEFAULT_NEWS_RSS_ENDPOINT,
    private val baseNewsSearchRssEndpoint: String = DEFAULT_NEWS_SEARCH_RSS_ENDPOINT,
    private val httpClient: OkHttpClient = buildDefaultClient(allowLoopbackHttpForTesting),
) {

    suspend fun search(rawPrompt: String): WebSearchOutcome = withContext(Dispatchers.IO) {
        val safeQuery = buildSafeQuery(rawPrompt)
        when (safeQuery) {
            is SafeQueryResult.Blocked -> return@withContext WebSearchOutcome.Blocked(safeQuery.reason)
            is SafeQueryResult.Empty -> return@withContext WebSearchOutcome.Empty("")
            is SafeQueryResult.Valid -> {
                val query = safeQuery.query
                try {
                    if (isNewsQuery(query)) {
                        val newsResults = fetchGoogleNewsRss(query)
                        if (newsResults.isNotEmpty()) {
                            val ctx = buildPromptContext(query, newsResults, "Google News")
                            if (ctx != null) return@withContext WebSearchOutcome.Success(ctx)
                        }
                    }
                    val keywordQuery = extractKeywordQuery(query).ifBlank { query }
                    val freshness = resolveDuckDuckGoFreshness(query)
                    val htmlResults = fetchHtmlResults(keywordQuery, freshness)
                    if (htmlResults.isNotEmpty()) {
                        val ctx = buildPromptContext(keywordQuery, htmlResults, "DuckDuckGo")
                        if (ctx != null) return@withContext WebSearchOutcome.Success(ctx)
                    }
                    val instantResults = fetchInstantResults(keywordQuery)
                    if (instantResults.isNotEmpty()) {
                        val ctx = buildPromptContext(keywordQuery, instantResults, "DuckDuckGo Instant Answer")
                        if (ctx != null) return@withContext WebSearchOutcome.Success(ctx)
                    }
                    WebSearchOutcome.Empty(query)
                } catch (ioe: IOException) {
                    WebSearchOutcome.Failed(
                        "Web search could not connect. Check your internet connection or try again."
                    )
                } catch (t: Throwable) {
                    WebSearchOutcome.Failed(
                        "Web search failed right now. Continuing offline."
                    )
                }
            }
        }
    }

    private fun fetchGoogleNewsRss(query: String): List<WebSearchResult> {
        val regionCode = resolveNewsRegionCode(query)
        val topicKeywords = extractNewsTopicKeywords(query)
        val url = if (topicKeywords.isBlank()) {
            val base = baseNewsRssEndpoint.toHttpUrlOrNull() ?: return emptyList()
            base.newBuilder()
                .addQueryParameter("hl", "en-$regionCode")
                .addQueryParameter("gl", regionCode)
                .addQueryParameter("ceid", "$regionCode:en")
                .build()
        } else {
            val base = baseNewsSearchRssEndpoint.toHttpUrlOrNull() ?: return emptyList()
            base.newBuilder()
                .addQueryParameter("q", "$topicKeywords when:2d")
                .addQueryParameter("hl", "en-$regionCode")
                .addQueryParameter("gl", regionCode)
                .addQueryParameter("ceid", "$regionCode:en")
                .build()
        }
        val body = executeSafeGet(url, accept = "application/rss+xml, application/xml, text/xml") ?: return emptyList()
        return parseGoogleNewsRss(body)
    }

    private fun fetchHtmlResults(query: String, freshness: String? = null): List<WebSearchResult> {
        val baseUrl = baseHtmlEndpoint.toHttpUrlOrNull() ?: return emptyList()
        val builder = baseUrl.newBuilder()
            .addQueryParameter("q", query)
        if (!freshness.isNullOrBlank()) {
            builder.addQueryParameter("df", freshness)
        }
        val url = builder.build()
        val body = executeSafeGet(url, accept = "text/html") ?: return emptyList()
        return parseDuckDuckGoHtml(body)
    }

    private fun fetchInstantResults(query: String): List<WebSearchResult> {
        val baseUrl = baseInstantEndpoint.toHttpUrlOrNull() ?: return emptyList()
        val url = baseUrl.newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("format", "json")
            .addQueryParameter("no_html", "1")
            .addQueryParameter("skip_disambig", "1")
            .build()
        val body = executeSafeGet(url, accept = "application/json") ?: return emptyList()
        return parseDuckDuckGoInstantJson(body)
    }

    private fun executeSafeGet(url: HttpUrl, accept: String): String? {
        if (!isAllowedEndpoint(url, allowLoopbackHttpForTesting)) {
            throw IOException("Blocked disallowed search endpoint: ${url.host}")
        }
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", accept)
            .header("Accept-Language", "en-US,en;q=0.8")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 12; Mobile) PALM/1.0")
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body ?: return null
            val input = body.byteStream()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > WebSearchLimits.MAX_RESPONSE_BYTES) break
                out.write(buffer, 0, read)
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }
    }

    sealed class SafeQueryResult {
        data class Valid(val query: String) : SafeQueryResult()
        data class Blocked(val reason: String) : SafeQueryResult()
        data object Empty : SafeQueryResult()
    }

    companion object {
        const val DEFAULT_HTML_ENDPOINT = "https://html.duckduckgo.com/html/"
        const val DEFAULT_INSTANT_ENDPOINT = "https://api.duckduckgo.com/"
        const val DEFAULT_NEWS_RSS_ENDPOINT = "https://news.google.com/rss"
        const val DEFAULT_NEWS_SEARCH_RSS_ENDPOINT = "https://news.google.com/rss/search"

        val ALLOWED_SEARCH_HOSTS = setOf(
            "html.duckduckgo.com",
            "api.duckduckgo.com",
            "news.google.com",
        )

        private val CONTROL_CHARS = Regex("[\\u0000-\\u001F\\u007F]")
        private val WHITESPACE_RUN = Regex("\\s+")
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val HTML_SCRIPT_STYLE_REGEX = Regex(
            "<(script|style)[^>]*>.*?</\\1>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val DDG_LINK_REGEX = Regex(
            "<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val DDG_SNIPPET_REGEX = Regex(
            "<(?:a|div|span)[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</(?:a|div|span)>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val DDG_BLOCK_REGEX = Regex(
            "<div[^>]*class=\"[^\"]*result(?:\\s+results_links|\\s+result--|\\s+web-result)[^\"]*\"[^>]*>",
            RegexOption.IGNORE_CASE,
        )
        private val RSS_ITEM_REGEX = Regex(
            "<item\\b[^>]*>(.*?)</item>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val RSS_TITLE_REGEX = Regex(
            "<title[^>]*>(.*?)</title>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val RSS_LINK_REGEX = Regex(
            "<link[^>]*>(.*?)</link>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val RSS_PUBDATE_REGEX = Regex(
            "<pubDate[^>]*>(.*?)</pubDate>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val RSS_SOURCE_REGEX = Regex(
            "<source[^>]*>(.*?)</source>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val NEWS_QUERY_REGEX = Regex(
            "\\b(news|headline|headlines|breaking|top\\s+stories|current\\s+events|happened\\s+today|what\\s+happened)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val DAILY_FRESHNESS_REGEX = Regex(
            "\\b(today|today'?s|breaking|right\\s+now|yesterday)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val WEEKLY_FRESHNESS_REGEX = Regex(
            "\\b(latest|recent|recently|this\\s+week|current|newest|update|updates)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val CONVERSATIONAL_STOP_WORDS = setOf(
            "tell", "me", "an", "a", "the", "is", "are", "was", "were", "what", "whats",
            "please", "can", "you", "give", "show", "find", "about", "that", "this",
            "some", "any", "important", "big", "major", "good", "interesting", "cool",
            "one", "and", "or", "with", "mention", "include", "entire", "whole", "full",
            "detail", "details", "everything", "explain", "summary", "summarize",
        )
        private val NEWS_FILLER_WORDS = CONVERSATIONAL_STOP_WORDS + setOf(
            "news", "headline", "headlines", "breaking", "top", "story", "stories",
            "article", "articles", "happened", "happening", "today", "todays", "latest",
            "recent", "recently", "currently", "current", "events", "event", "right",
            "now", "in", "on", "of", "for", "from", "to", "at", "into", "date", "time",
            "field", "area", "sector", "space", "related", "topic",
        )

        private fun buildDefaultClient(allowLoopbackHttpForTesting: Boolean): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(false)
                .addNetworkInterceptor { chain ->
                    val req = chain.request()
                    if (!isAllowedEndpoint(req.url, allowLoopbackHttpForTesting)) {
                        throw IOException("Blocked non-allowlisted search request or redirect.")
                    }
                    chain.proceed(req)
                }
                .build()

        fun isAllowedEndpoint(url: HttpUrl, allowLoopbackHttpForTesting: Boolean = false): Boolean {
            if (allowLoopbackHttpForTesting &&
                url.scheme == "http" &&
                (url.host == "127.0.0.1" || url.host == "localhost")
            ) {
                return true
            }
            return url.isHttps && url.host.lowercase() in ALLOWED_SEARCH_HOSTS
        }

        /**
         * Prepares only the user's question text for web search.
         * Blocks queries that appear to contain secrets, credentials, card numbers, or government IDs.
         */
        fun buildSafeQuery(rawPrompt: String): SafeQueryResult {
            val cleaned = rawPrompt
                .replace(LocalInferenceRuntime.VISION_IMAGE_MARKER, "")
                .replace(CONTROL_CHARS, " ")
                .replace(WHITESPACE_RUN, " ")
                .trim()
            if (cleaned.isEmpty()) return SafeQueryResult.Empty
            if (SensitiveDataGuard.containsSensitiveData(cleaned)) {
                return SafeQueryResult.Blocked(
                    "Web search blocked because the message looks like it contains sensitive info (password, key, card, or ID)."
                )
            }
            val capped = cleaned.take(WebSearchLimits.MAX_QUERY_CHARS).trim()
            return if (capped.isEmpty()) SafeQueryResult.Empty else SafeQueryResult.Valid(capped)
        }

        fun isNewsQuery(query: String): Boolean = NEWS_QUERY_REGEX.containsMatchIn(query)

        fun resolveDuckDuckGoFreshness(query: String): String? = when {
            DAILY_FRESHNESS_REGEX.containsMatchIn(query) -> "d"
            WEEKLY_FRESHNESS_REGEX.containsMatchIn(query) -> "w"
            else -> null
        }

        fun extractKeywordQuery(rawQuery: String): String {
            val tokens = rawQuery
                .replace(Regex("[^A-Za-z0-9\\s'-]"), " ")
                .trim()
                .split(WHITESPACE_RUN)
                .filter { it.isNotBlank() && it.lowercase() !in CONVERSATIONAL_STOP_WORDS }
            return tokens.joinToString(" ").trim()
        }

        fun extractNewsTopicKeywords(rawQuery: String): String {
            val tokens = rawQuery
                .replace(Regex("[^A-Za-z0-9\\s'-]"), " ")
                .trim()
                .split(WHITESPACE_RUN)
                .filter { it.isNotBlank() && it.lowercase() !in NEWS_FILLER_WORDS }
                .distinct()
                .take(5)
            val joined = tokens.joinToString(" ").trim()
            return if (joined.equals("ai", ignoreCase = true)) {
                "\"artificial intelligence\" OR AI"
            } else {
                joined
            }
        }

        private fun resolveNewsRegionCode(query: String): String {
            val lower = query.lowercase()
            return when {
                Regex("\\b(india|indian|mumbai|delhi|bengaluru)\\b").containsMatchIn(lower) -> "IN"
                Regex("\\b(uk|britain|england|london)\\b").containsMatchIn(lower) -> "GB"
                Regex("\\b(australia|sydney|melbourne)\\b").containsMatchIn(lower) -> "AU"
                Regex("\\b(canada|toronto|vancouver)\\b").containsMatchIn(lower) -> "CA"
                else -> {
                    val country = java.util.Locale.getDefault().country.uppercase()
                    if (country.length == 2 && country.all { it in 'A'..'Z' }) country else "US"
                }
            }
        }

        fun parseGoogleNewsRss(xml: String, maxResults: Int = WebSearchLimits.MAX_RESULTS): List<WebSearchResult> {
            if (xml.isBlank()) return emptyList()
            val results = mutableListOf<WebSearchResult>()
            val seenTitles = HashSet<String>()

            for (match in RSS_ITEM_REGEX.findAll(xml)) {
                if (results.size >= maxResults) break
                val itemXml = match.groupValues[1]
                val rawTitle = unwrapCdata(RSS_TITLE_REGEX.find(itemXml)?.groupValues?.getOrNull(1).orEmpty())
                val rawLink = unwrapCdata(RSS_LINK_REGEX.find(itemXml)?.groupValues?.getOrNull(1).orEmpty()).trim()
                val rawPubDate = unwrapCdata(RSS_PUBDATE_REGEX.find(itemXml)?.groupValues?.getOrNull(1).orEmpty())
                val rawSource = unwrapCdata(RSS_SOURCE_REGEX.find(itemXml)?.groupValues?.getOrNull(1).orEmpty())

                val safeUrl = resolveSafeResultUrl(rawLink) ?: continue
                val cleanTitle = sanitizeWebText(rawTitle, WebSearchLimits.MAX_TITLE_CHARS)
                if (cleanTitle.isBlank()) continue
                val dedupeKey = cleanTitle.lowercase()
                if (!seenTitles.add(dedupeKey)) continue

                val cleanSource = sanitizeWebText(rawSource, 48).ifBlank {
                    cleanTitle.substringAfterLast(" - ", missingDelimiterValue = "").take(48).trim()
                }.ifBlank { extractDisplayDomain(safeUrl) }
                val cleanDate = sanitizeWebText(rawPubDate, 40)
                val headlineOnly = if (cleanTitle.endsWith(" - $cleanSource")) {
                    cleanTitle.removeSuffix(" - $cleanSource").trim()
                } else {
                    cleanTitle
                }
                val snippet = buildString {
                    append(cleanSource)
                    if (cleanDate.isNotBlank()) {
                        append(" · ")
                        append(cleanDate)
                    }
                }.take(WebSearchLimits.MAX_SNIPPET_CHARS)

                results.add(
                    WebSearchResult(
                        title = headlineOnly,
                        url = safeUrl,
                        domain = cleanSource,
                        snippet = snippet,
                    )
                )
            }
            return results
        }

        private fun unwrapCdata(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.startsWith("<![CDATA[") && trimmed.endsWith("]]>")) {
                trimmed.removePrefix("<![CDATA[").removeSuffix("]]>").trim()
            } else {
                trimmed
            }
        }

        fun sanitizeWebText(raw: String, maxChars: Int): String {
            val stripped = raw
                .replace(HTML_SCRIPT_STYLE_REGEX, " ")
                .replace(HTML_TAG_REGEX, " ")
                .let(::decodeHtmlEntities)
                .replace(WHITESPACE_RUN, " ")
                .trim()
            return DocumentChunker.sanitizeUntrustedText(stripped, maxChars = maxChars)
                .replace(LocalInferenceRuntime.VISION_IMAGE_MARKER, "")
                .trim()
        }

        fun parseDuckDuckGoHtml(html: String, maxResults: Int = WebSearchLimits.MAX_RESULTS): List<WebSearchResult> {
            if (html.isBlank()) return emptyList()
            val results = mutableListOf<WebSearchResult>()
            val seenUrls = HashSet<String>()

            val blockStarts = DDG_BLOCK_REGEX.findAll(html).map { it.range.first }.toList()
            val sections = if (blockStarts.isNotEmpty()) {
                blockStarts.mapIndexed { idx, start ->
                    val end = blockStarts.getOrNull(idx + 1) ?: html.length
                    html.substring(start, end)
                }
            } else {
                listOf(html)
            }

            for (section in sections) {
                if (results.size >= maxResults) break
                val linkMatch = DDG_LINK_REGEX.find(section) ?: continue
                val rawHref = decodeHtmlEntities(linkMatch.groupValues[1].trim())
                val resolvedUrl = resolveSafeResultUrl(rawHref) ?: continue
                if (!seenUrls.add(resolvedUrl)) continue

                val title = sanitizeWebText(linkMatch.groupValues[2], WebSearchLimits.MAX_TITLE_CHARS)
                if (title.isBlank()) continue

                val snippetRaw = DDG_SNIPPET_REGEX.find(section)?.groupValues?.getOrNull(1).orEmpty()
                val snippet = sanitizeWebText(snippetRaw, WebSearchLimits.MAX_SNIPPET_CHARS)
                val domain = extractDisplayDomain(resolvedUrl)

                results.add(
                    WebSearchResult(
                        title = title,
                        url = resolvedUrl,
                        domain = domain,
                        snippet = snippet,
                    )
                )
            }
            return results
        }

        fun parseDuckDuckGoInstantJson(
            jsonText: String,
            maxResults: Int = WebSearchLimits.MAX_RESULTS,
        ): List<WebSearchResult> {
            if (jsonText.isBlank()) return emptyList()
            val results = mutableListOf<WebSearchResult>()
            val seenUrls = HashSet<String>()
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()

            val abstractText = sanitizeWebText(root.optString("AbstractText"), WebSearchLimits.MAX_SNIPPET_CHARS)
            val abstractUrl = resolveSafeResultUrl(root.optString("AbstractURL"))
            val heading = sanitizeWebText(root.optString("Heading"), WebSearchLimits.MAX_TITLE_CHARS)
            if (abstractText.isNotBlank() && abstractUrl != null && seenUrls.add(abstractUrl)) {
                results.add(
                    WebSearchResult(
                        title = heading.ifBlank { extractDisplayDomain(abstractUrl) },
                        url = abstractUrl,
                        domain = extractDisplayDomain(abstractUrl),
                        snippet = abstractText,
                    )
                )
            }

            val related = root.optJSONArray("RelatedTopics") ?: JSONArray()
            collectRelatedTopics(related, results, seenUrls, maxResults)
            return results.take(maxResults)
        }

        private fun collectRelatedTopics(
            array: JSONArray,
            out: MutableList<WebSearchResult>,
            seenUrls: MutableSet<String>,
            maxResults: Int,
        ) {
            for (i in 0 until array.length()) {
                if (out.size >= maxResults) return
                val obj = array.optJSONObject(i) ?: continue
                val nested = obj.optJSONArray("Topics")
                if (nested != null) {
                    collectRelatedTopics(nested, out, seenUrls, maxResults)
                    continue
                }
                val rawUrl = obj.optString("FirstURL")
                val safeUrl = resolveSafeResultUrl(rawUrl) ?: continue
                if (!seenUrls.add(safeUrl)) continue
                val rawText = obj.optString("Text")
                val snippet = sanitizeWebText(rawText, WebSearchLimits.MAX_SNIPPET_CHARS)
                if (snippet.isBlank()) continue
                val domain = extractDisplayDomain(safeUrl)
                val title = snippet.substringBefore(" - ").take(WebSearchLimits.MAX_TITLE_CHARS).ifBlank { domain }
                out.add(
                    WebSearchResult(
                        title = title,
                        url = safeUrl,
                        domain = domain,
                        snippet = snippet,
                    )
                )
            }
        }

        fun resolveSafeResultUrl(rawHref: String): String? {
            if (rawHref.isBlank()) return null
            val candidate = when {
                rawHref.startsWith("//duckduckgo.com/l/?") || rawHref.startsWith("/l/?") -> {
                    val full = if (rawHref.startsWith("//")) "https:$rawHref" else "https://duckduckgo.com$rawHref"
                    val parsed = full.toHttpUrlOrNull() ?: return null
                    val uddg = parsed.queryParameter("uddg") ?: return null
                    runCatching { URLDecoder.decode(uddg, StandardCharsets.UTF_8.name()) }.getOrNull() ?: return null
                }
                else -> rawHref
            }
            val parsed = candidate.trim().toHttpUrlOrNull() ?: return null
            if (!parsed.isHttps) return null
            val host = parsed.host.lowercase()
            if (isDisallowedHost(host)) return null
            return parsed.toString()
        }

        private fun isDisallowedHost(host: String): Boolean {
            if (host.isBlank() || host == "localhost" || host.endsWith(".local")) return true
            if (host == "127.0.0.1" || host == "::1" || host == "[::1]" || host == "0.0.0.0" || host == "169.254.169.254") {
                return true
            }
            if (host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) {
                return true
            }
            if (host.startsWith("172.")) {
                val second = host.split('.').getOrNull(1)?.toIntOrNull()
                if (second != null && second in 16..31) return true
            }
            val cleanIpv6 = host.removePrefix("[").removeSuffix("]")
            if (cleanIpv6.contains(':') && (cleanIpv6.startsWith("fe80:") || cleanIpv6.startsWith("fc") || cleanIpv6.startsWith("fd"))) {
                return true
            }
            return false
        }

        fun extractDisplayDomain(url: String): String {
            val host = url.toHttpUrlOrNull()?.host?.lowercase().orEmpty()
            return host.removePrefix("www.").ifBlank { "web" }
        }

        fun buildPromptContext(
            query: String,
            results: List<WebSearchResult>,
            providerLabel: String,
            maxTotalChars: Int = WebSearchLimits.MAX_TOTAL_CONTEXT_CHARS,
        ): WebSearchPromptContext? {
            if (results.isEmpty()) return null
            val bounded = mutableListOf<WebSearchResult>()
            var remaining = maxTotalChars
            for (item in results.take(WebSearchLimits.MAX_RESULTS)) {
                if (remaining < 60) break
                val title = DocumentChunker.sanitizeUntrustedText(item.title, maxChars = WebSearchLimits.MAX_TITLE_CHARS)
                    .replace(LocalInferenceRuntime.VISION_IMAGE_MARKER, "")
                val snippetBudget = (remaining - title.length - 40).coerceAtLeast(0).coerceAtMost(WebSearchLimits.MAX_SNIPPET_CHARS)
                val snippet = DocumentChunker.sanitizeUntrustedText(item.snippet, maxChars = snippetBudget)
                    .replace(LocalInferenceRuntime.VISION_IMAGE_MARKER, "")
                val domain = DocumentChunker.sanitizeDisplayName(item.domain)
                if (title.isBlank() && snippet.isBlank()) continue
                bounded.add(item.copy(title = title, snippet = snippet, domain = domain))
                remaining -= (title.length + snippet.length + domain.length + 24)
            }
            if (bounded.isEmpty()) return null
            val domains = bounded.map { it.domain }.distinct().take(4).joinToString(", ")
            val summary = "Web search ($providerLabel): $domains"
            return WebSearchPromptContext(
                query = query,
                results = bounded,
                sourcesSummary = summary,
                providerLabel = providerLabel,
            )
        }

        private fun decodeHtmlEntities(input: String): String {
            return input
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
                .replace(Regex("&#(\\d+);")) { match ->
                    val code = match.groupValues[1].toIntOrNull()
                    if (code != null && code in 32..0x10FFFF) {
                        String(Character.toChars(code))
                    } else {
                        " "
                    }
                }
        }
    }
}
