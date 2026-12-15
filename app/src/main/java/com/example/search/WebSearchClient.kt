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
                    val htmlResults = fetchHtmlResults(query)
                    if (htmlResults.isNotEmpty()) {
                        val ctx = buildPromptContext(query, htmlResults, "DuckDuckGo")
                        if (ctx != null) return@withContext WebSearchOutcome.Success(ctx)
                    }
                    val instantResults = fetchInstantResults(query)
                    if (instantResults.isNotEmpty()) {
                        val ctx = buildPromptContext(query, instantResults, "DuckDuckGo Instant Answer")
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

    private fun fetchHtmlResults(query: String): List<WebSearchResult> {
        val baseUrl = baseHtmlEndpoint.toHttpUrlOrNull() ?: return emptyList()
        val url = baseUrl.newBuilder()
            .addQueryParameter("q", query)
            .build()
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

        val ALLOWED_SEARCH_HOSTS = setOf(
            "html.duckduckgo.com",
            "api.duckduckgo.com",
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
