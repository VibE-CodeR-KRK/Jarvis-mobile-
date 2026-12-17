package com.example.search

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object LiveClockHelper {

    data class DirectClockAnswer(
        val text: String,
        val sourceNote: String,
    )

    private val PURE_TIME_OR_DATE_REGEX = Regex(
        pattern = "^(?:hey\\s+|hi\\s+|please\\s+)?(?:(?:what(?:'?s|\\s+is)?|tell\\s+me|give\\s+me|show\\s+me)\\s+)?(?:the\\s+|today'?s?\\s+|current\\s+|exact\\s+)*(?:date\\s+and\\s+time|time\\s+and\\s+date|date|time|day\\s+(?:is\\s+it|of\\s+the\\s+week))\\b.*$",
        option = RegexOption.IGNORE_CASE,
    )

    private val NON_CLOCK_INTENT_REGEX = Regex(
        pattern = "\\b(news|headline|headlines|story|stories|article|articles|happened|happening|weather|forecast|temperature|score|match|price|stock|market|crypto|bitcoin|mention|entire|whole|full|detail|details|explain|summarize|summarise|summary|field|industry|release\\s+date|due\\s+date|birth\\s*date|expiration|expiry|deadline|start\\s+date|end\\s+date|screen\\s+time|run\\s*time|response\\s+time|time\\s+complexity|space\\s+time|time\\s+travel|in\\s+19\\d\\d|in\\s+20[01]\\d|in\\s+202[0-5]|ai|artificial\\s+intelligence)\\b",
        option = RegexOption.IGNORE_CASE,
    )

    private val NAMED_TIMEZONES: List<Pair<Regex, Pair<String, String>>> = listOf(
        Regex("\\b(india|ist|mumbai|delhi|new\\s+delhi|bengaluru|bangalore|kolkata|chennai|hyderabad)\\b", RegexOption.IGNORE_CASE) to
            ("Asia/Kolkata" to "India (IST)"),
        Regex("\\b(utc|gmt)\\b", RegexOption.IGNORE_CASE) to
            ("UTC" to "UTC"),
        Regex("\\b(uk|london|britain|england|bst)\\b", RegexOption.IGNORE_CASE) to
            ("Europe/London" to "London (UK)"),
        Regex("\\b(new\\s+york|nyc|eastern|est|edt)\\b", RegexOption.IGNORE_CASE) to
            ("America/New_York" to "New York (ET)"),
        Regex("\\b(los\\s+angeles|san\\s+francisco|california|pacific|pst|pdt)\\b", RegexOption.IGNORE_CASE) to
            ("America/Los_Angeles" to "Los Angeles (PT)"),
        Regex("\\b(chicago|central\\s+time|cst|cdt)\\b", RegexOption.IGNORE_CASE) to
            ("America/Chicago" to "Chicago (CT)"),
        Regex("\\b(dubai|uae|gst)\\b", RegexOption.IGNORE_CASE) to
            ("Asia/Dubai" to "Dubai (GST)"),
        Regex("\\b(singapore|sgt)\\b", RegexOption.IGNORE_CASE) to
            ("Asia/Singapore" to "Singapore (SGT)"),
        Regex("\\b(tokyo|japan|jst)\\b", RegexOption.IGNORE_CASE) to
            ("Asia/Tokyo" to "Tokyo (JST)"),
        Regex("\\b(sydney|australia|aest|aedt)\\b", RegexOption.IGNORE_CASE) to
            ("Australia/Sydney" to "Sydney (Australia)"),
        Regex("\\b(paris|berlin|cet|cest|europe)\\b", RegexOption.IGNORE_CASE) to
            ("Europe/Berlin" to "Central Europe"),
    )

    fun formatLocalDateTimePromptLabel(
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.US,
    ): String {
        val formatter = SimpleDateFormat("EEEE, d MMM yyyy, HH:mm z (XXX)", locale)
        formatter.timeZone = timeZone
        return formatter.format(Date(nowMs))
    }

    /**
     * Answers short, pure current date/time questions accurately from the device clock
     * without hijacking news, weather, or general knowledge queries that merely mention "today" or "date".
     */
    fun tryAnswerDateTime(
        rawPrompt: String,
        nowMs: Long = System.currentTimeMillis(),
        defaultTimeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.US,
    ): DirectClockAnswer? {
        val trimmed = rawPrompt.trim().replace(Regex("[?!.]+$"), "").trim()
        if (trimmed.isEmpty() || trimmed.length > 65) return null
        if (trimmed.split(Regex("\\s+")).size > 12) return null
        if (NON_CLOCK_INTENT_REGEX.containsMatchIn(trimmed)) return null
        if (!PURE_TIME_OR_DATE_REGEX.containsMatchIn(trimmed)) return null

        val matchedTz = NAMED_TIMEZONES.firstOrNull { (regex, _) -> regex.containsMatchIn(trimmed) }?.second
        val targetTz = if (matchedTz != null) TimeZone.getTimeZone(matchedTz.first) else defaultTimeZone
        val placeLabel = matchedTz?.second ?: "your local time (${targetTz.id})"

        val dateFmt = SimpleDateFormat("EEEE, d MMMM yyyy", locale).apply { timeZone = targetTz }
        val timeFmt = SimpleDateFormat("h:mm a", locale).apply { timeZone = targetTz }
        val offsetFmt = SimpleDateFormat("XXX", locale).apply { timeZone = targetTz }

        val now = Date(nowMs)
        val dateText = dateFmt.format(now)
        val timeText = timeFmt.format(now)
        val offsetText = offsetFmt.format(now)

        val wantsTime = Regex("\\btime\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        val wantsDate = Regex("\\b(date|day)\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)

        val answer = when {
            wantsTime && wantsDate -> "Right now in $placeLabel it is $timeText on $dateText (UTC$offsetText)."
            wantsTime -> "Right now in $placeLabel it is $timeText (UTC$offsetText)."
            else -> "Today in $placeLabel is $dateText (currently $timeText, UTC$offsetText)."
        }

        return DirectClockAnswer(
            text = answer,
            sourceNote = "Device clock (exact live time · no web search needed)",
        )
    }
}
