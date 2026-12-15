package com.example.memory

import java.util.Locale

data class ExtractedMemoryCandidate(
    val category: String, // "FACT", "PREFERENCE", "CONTEXT", "WORKFLOW"
    val keyLabel: String,
    val content: String,
    val isPinned: Boolean = false,
    val replacesAgeWhenBirthDateHasYear: Boolean = false,
)

data class ExtractionOutcome(
    val candidates: List<ExtractedMemoryCandidate>,
    val blockedExplicitSecret: Boolean = false,
    val isPureSecretStatement: Boolean = false,
)

/**
 * Deterministic, user-only memory extractor for Phase 3.
 * Only ever call this with the USER's own typed/spoken message — never with files,
 * web pages, screen text, or model replies.
 */
object UserMemoryExtractor {

    const val KEY_USER_NAME = "User Name"
    const val KEY_BIRTH_DATE = "Birth Date"
    const val KEY_AGE = "Age"
    const val KEY_LOCATION = "Location"
    const val KEY_ROLE = "Work & Role"
    const val KEY_LANGUAGES = "Languages"
    const val KEY_PROJECT = "Current Project"

    private val NON_NAME_WORDS = setOf(
        "a", "an", "the", "my", "not", "so", "very", "really", "just", "also", "still",
        "here", "back", "done", "ready", "sure", "fine", "good", "bad", "happy", "sad",
        "tired", "bored", "busy", "free", "lost", "new", "old", "big", "small", "sorry",
        "building", "working", "trying", "using", "learning", "studying", "testing",
        "asking", "looking", "making", "writing", "coding", "running", "going", "coming",
        "from", "based", "living", "born", "years", "year", "into", "interested", "curious",
        "confused", "having", "getting", "doing", "thinking", "planning", "excited",
        "interested", "python", "kotlin", "java", "javascript", "android", "developer",
        "when", "if", "unless", "until", "while", "whenever", "wherever", "because",
        "tomorrow", "today", "tonight", "yesterday", "later", "soon", "now", "then",
        "next", "last", "this", "that", "these", "those", "there", "again", "once",
        "after", "before", "during", "around", "about", "asap", "maybe", "please",
        "you", "your", "yours", "it", "its", "them", "they", "me", "us", "we",
        "up", "out", "over", "home", "at", "in", "on", "by", "for", "with", "to",
        "something", "anything", "everything", "nothing", "someone", "anyone",
        "every", "each", "morning", "afternoon", "evening", "night",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "noon", "midnight", "weekend", "weekday", "dawn", "dusk", "early", "late",
        "sometime", "anytime", "shortly", "immediately", "right", "away", "daily",
        "weekly", "monthly", "actually", "literally", "seriously", "totally", "really",
        "call", "text", "ring", "ping", "email", "message", "dm", "notify", "alert",
        "remind", "wake", "meet", "visit", "help", "check", "send", "tell", "ask",
        "show", "find", "start", "starts", "stop", "wait", "hold", "stay", "leave",
        "come", "go", "get", "give", "take", "make", "let", "keep", "try", "know",
        "need", "want", "save", "open", "close", "run", "read", "write", "finish",
        "finishes", "download", "update", "build", "fix", "crazy", "silly", "stupid",
        "weird", "boss", "bro", "dude", "mate", "friend", "sir", "madam",
    )

    private val EXPLICIT_REMEMBER_REGEX = Regex(
        "^(?:please\\s+)?(?:remember\\s+that|don'?t\\s+forget\\s+that|keep\\s+in\\s+mind\\s+that|remember\\s*:)\\s+(.+)$",
        RegexOption.IGNORE_CASE,
    )

    private val MY_NAME_IS_REGEX = Regex(
        "\\bmy\\s+name\\s+is\\s+([A-Za-z][A-Za-z'\\-]{1,24}(?:\\s+[A-Za-z][A-Za-z'\\-]{1,24})?)",
        RegexOption.IGNORE_CASE,
    )

    // Case-sensitive on the name capture so "call me tomorrow / right away / help" never match.
    private val CALL_ME_REGEX = Regex(
        "\\b(?i:call\\s+me)\\s+([A-Z][a-zA-Z'\\-]{1,24}(?:\\s+[A-Z][a-zA-Z'\\-]{1,24})?)",
    )

    private val I_AM_NAME_REGEX = Regex(
        "\\b(?:i\\s+am|i'?m)\\s+([A-Z][a-z]{1,24})(?=\\s*[.,!]|\\s+(?:and|from|living|based|a|an|building|working|in)\\b|$)",
    )

    private val BIRTH_DATE_TRIGGER_REGEX = Regex(
        "\\b(?:my\\s+birthday\\s+is(?:\\s+on)?|my\\s+birth\\s*date\\s+is(?:\\s+on)?|i\\s+was\\s+born\\s+on|i\\s+was\\s+born\\s+in\\s+\\w+\\s+on|born\\s+on|birthday\\s*:)\\s+([^.;!?\\n]{3,40})",
        RegexOption.IGNORE_CASE,
    )

    private val AGE_REGEX = Regex(
        "\\b(?:i\\s+am|i'?m)\\s+(\\d{1,3})\\s*(?:years?\\s*old|yo|yrs?\\s*old)\\b|\\bmy\\s+age\\s+is\\s+(\\d{1,3})\\b|\\bi\\s+turned\\s+(\\d{1,3})\\b",
        RegexOption.IGNORE_CASE,
    )

    private val FAVORITE_REGEX = Regex(
        "\\b(?:actually\\s+)?my\\s+favo(?:u)?rite\\s+([A-Za-z][A-Za-z\\s]{0,28}?)\\s+is\\s+([^.,;!?\\n]{1,60})",
        RegexOption.IGNORE_CASE,
    )

    private val PREFER_REGEX = Regex(
        "\\bi\\s+prefer\\s+([^.,;!?\\n]{2,80})",
        RegexOption.IGNORE_CASE,
    )

    private val LOCATION_REGEX = Regex(
        "\\b(?:i\\s+live\\s+in|i'?m\\s+from|i\\s+am\\s+from|i'?m\\s+based\\s+in|i\\s+am\\s+based\\s+in)\\s+([A-Za-z][A-Za-z\\s,'\\-]{1,40})",
        RegexOption.IGNORE_CASE,
    )

    private val ROLE_REGEX = Regex(
        "\\b(?:i\\s+work\\s+as\\s+(?:a|an)\\s+|i'?m\\s+(?:a|an)\\s+|i\\s+am\\s+(?:a|an)\\s+)([A-Za-z][A-Za-z\\s\\-]{2,36}(?:developer|engineer|student|designer|teacher|doctor|writer|researcher|manager|analyst|freelancer|founder))\\b",
        RegexOption.IGNORE_CASE,
    )

    private val SPEAK_REGEX = Regex(
        "\\bi\\s+speak\\s+([A-Za-z][A-Za-z\\s,&]{1,50})",
        RegexOption.IGNORE_CASE,
    )

    private val BUILDING_REGEX = Regex(
        "\\b(?:i\\s+am\\s+building|i'?m\\s+building|i\\s+am\\s+working\\s+on|i'?m\\s+working\\s+on)\\s+([^.,;!?\\n]{3,70})",
        RegexOption.IGNORE_CASE,
    )

    private val ISO_DATE_REGEX = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})")
    private val SLASH_DATE_YMD_REGEX = Regex("(\\d{4})[/\\.](\\d{1,2})[/\\.](\\d{1,2})")
    private val SLASH_DATE_DMY_REGEX = Regex("(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{4})")
    private val MONTH_DAY_YEAR_REGEX = Regex(
        "\\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?\\b",
        RegexOption.IGNORE_CASE,
    )
    private val DAY_MONTH_YEAR_REGEX = Regex(
        "\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)(?:,?\\s+(\\d{4}))?\\b",
        RegexOption.IGNORE_CASE,
    )

    fun extract(userMessage: String): ExtractionOutcome {
        val raw = userMessage.trim()
        if (raw.length < 4) return ExtractionOutcome(emptyList())

        val results = linkedMapOf<String, ExtractedMemoryCandidate>()
        var blockedExplicitSecret = false
        var blockedSentenceCount = 0
        var nonEmptySentenceCount = 0

        val sentences = raw.split(Regex("(?<=[.!?\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        for (sentence in sentences) {
            nonEmptySentenceCount++
            // Never extract from questions.
            if (sentence.endsWith("?")) continue

            val explicitMatch = EXPLICIT_REMEMBER_REGEX.find(sentence)
            if (SensitiveDataGuard.containsSensitiveData(sentence)) {
                if (explicitMatch != null || SensitiveDataGuard.isSecretAssignment(sentence)) {
                    blockedExplicitSecret = true
                    blockedSentenceCount++
                }
                continue
            }

            if (explicitMatch != null) {
                val payload = explicitMatch.groupValues[1].trim().trimEnd('.', '!')
                val inner = extractStructuredFacts(payload)
                if (inner.isNotEmpty()) {
                    inner.forEach { results[it.keyLabel.lowercase(Locale.US)] = it }
                } else if (payload.length in 3..180) {
                    val label = deriveExplicitLabel(payload)
                    val candidate = ExtractedMemoryCandidate(
                        category = classifyExplicitCategory(payload),
                        keyLabel = label,
                        content = payload,
                        isPinned = true,
                    )
                    results[candidate.keyLabel.lowercase(Locale.US)] = candidate
                }
                continue
            }

            extractStructuredFacts(sentence).forEach { candidate ->
                results[candidate.keyLabel.lowercase(Locale.US)] = candidate
            }
        }

        val isPureSecret = blockedExplicitSecret &&
            results.isEmpty() &&
            blockedSentenceCount > 0 &&
            blockedSentenceCount == nonEmptySentenceCount

        return ExtractionOutcome(
            candidates = results.values.toList(),
            blockedExplicitSecret = blockedExplicitSecret,
            isPureSecretStatement = isPureSecret,
        )
    }

    private fun extractStructuredFacts(sentence: String): List<ExtractedMemoryCandidate> {
        if (SensitiveDataGuard.containsSensitiveData(sentence)) return emptyList()
        val found = mutableListOf<ExtractedMemoryCandidate>()

        // 1. Name
        val nameMatch = MY_NAME_IS_REGEX.find(sentence)?.let { it to false }
            ?: CALL_ME_REGEX.find(sentence)?.let { it to true }
        nameMatch?.let { (m, requireCapitalized) ->
            val rawCandidate = trimTrailingFiller(m.groupValues[1])
            val tokens = rawCandidate
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .takeWhile { token ->
                    val lower = token.lowercase(Locale.US).trimEnd(',', '.')
                    val capOk = !requireCapitalized || token.first().isUpperCase()
                    capOk && lower !in NON_NAME_WORDS
                }
            val cleanName = tokens.joinToString(" ").trim()
            if (tokens.isNotEmpty() && cleanName.length in 2..40) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "FACT",
                        keyLabel = KEY_USER_NAME,
                        content = titleCaseWords(cleanName),
                        isPinned = true,
                    )
                )
            }
        } ?: I_AM_NAME_REGEX.find(sentence)?.let { m ->
            val word = m.groupValues[1].trim()
            if (word.lowercase(Locale.US) !in NON_NAME_WORDS && word.length in 2..24) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "FACT",
                        keyLabel = KEY_USER_NAME,
                        content = word,
                        isPinned = true,
                    )
                )
            }
        }

        // 2. Birth date
        var foundFullBirthDate = false
        BIRTH_DATE_TRIGGER_REGEX.find(sentence)?.let { m ->
            val parsed = parseBirthDateText(m.groupValues[1])
            if (parsed != null) {
                foundFullBirthDate = parsed.hasYear
                found.add(
                    ExtractedMemoryCandidate(
                        category = "FACT",
                        keyLabel = KEY_BIRTH_DATE,
                        content = parsed.storedValue,
                        isPinned = true,
                        replacesAgeWhenBirthDateHasYear = parsed.hasYear,
                    )
                )
            }
        }

        // 3. Age (skip if a full birth date was given in the same sentence)
        if (!foundFullBirthDate) {
            AGE_REGEX.find(sentence)?.let { m ->
                val ageStr = m.groupValues[1].ifBlank { m.groupValues[2] }.ifBlank { m.groupValues[3] }
                val age = ageStr.toIntOrNull()
                if (age != null && age in 1..120) {
                    found.add(
                        ExtractedMemoryCandidate(
                            category = "FACT",
                            keyLabel = KEY_AGE,
                            content = age.toString(),
                            isPinned = true,
                        )
                    )
                }
            }
        }

        // 4. Favorites (topic-agnostic slot key so newer value replaces older value)
        FAVORITE_REGEX.find(sentence)?.let { m ->
            val topicRaw = normalizeSlotTopic(m.groupValues[1])
            val value = m.groupValues[2].trim().trimEnd('.', '!', ' ')
            if (topicRaw.isNotBlank() && value.isNotBlank() && !SensitiveDataGuard.containsSensitiveData(value)) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "PREFERENCE",
                        keyLabel = "Favorite ${titleCaseWords(topicRaw)}",
                        content = value,
                        isPinned = false,
                    )
                )
            }
        }

        // 5. Preferences
        PREFER_REGEX.find(sentence)?.let { m ->
            val value = m.groupValues[1].trim().trimEnd('.', '!', ' ')
            if (value.length in 2..80 && !value.lowercase(Locale.US).startsWith("not ") && !value.equals("it", true)) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "PREFERENCE",
                        keyLabel = derivePreferenceLabel(value),
                        content = "Prefers $value",
                        isPinned = false,
                    )
                )
            }
        }

        // 6. Location
        LOCATION_REGEX.find(sentence)?.let { m ->
            val loc = trimTrailingFiller(m.groupValues[1]).trimEnd(',', ' ', '.')
            if (loc.length in 2..40 && loc.lowercase(Locale.US) !in NON_NAME_WORDS) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "CONTEXT",
                        keyLabel = KEY_LOCATION,
                        content = titleCaseWords(loc),
                        isPinned = false,
                    )
                )
            }
        }

        // 7. Work / role
        ROLE_REGEX.find(sentence)?.let { m ->
            val role = m.groupValues[1].trim()
            if (role.length in 3..45) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "CONTEXT",
                        keyLabel = KEY_ROLE,
                        content = role.replaceFirstChar { it.uppercaseChar() },
                        isPinned = false,
                    )
                )
            }
        }

        // 8. Spoken languages
        SPEAK_REGEX.find(sentence)?.let { m ->
            val langs = trimTrailingFiller(m.groupValues[1]).trimEnd('.', ',', ' ')
            if (langs.length in 2..50) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "CONTEXT",
                        keyLabel = KEY_LANGUAGES,
                        content = titleCaseWords(langs),
                        isPinned = false,
                    )
                )
            }
        }

        // 9. Active project
        BUILDING_REGEX.find(sentence)?.let { m ->
            val project = m.groupValues[1].trim().trimEnd('.', '!', ' ')
            if (project.length in 3..70) {
                found.add(
                    ExtractedMemoryCandidate(
                        category = "CONTEXT",
                        keyLabel = KEY_PROJECT,
                        content = project,
                        isPinned = false,
                    )
                )
            }
        }

        return found
    }

    private data class ParsedBirthDate(val storedValue: String, val hasYear: Boolean)

    private fun parseBirthDateText(raw: String): ParsedBirthDate? {
        val text = raw.trim()
        ISO_DATE_REGEX.find(text)?.let { m ->
            val d = SimpleDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            if (d.isValid()) return ParsedBirthDate(d.toIsoString(), hasYear = true)
        }
        SLASH_DATE_YMD_REGEX.find(text)?.let { m ->
            val d = SimpleDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            if (d.isValid()) return ParsedBirthDate(d.toIsoString(), hasYear = true)
        }
        MONTH_DAY_YEAR_REGEX.find(text)?.let { m ->
            val month = SimpleDate.monthNumber(m.groupValues[1]) ?: return@let
            val day = m.groupValues[2].toIntOrNull() ?: return@let
            val year = m.groupValues[3].toIntOrNull()
            if (year != null) {
                val d = SimpleDate(year, month, day)
                if (d.isValid()) return ParsedBirthDate(d.toIsoString(), hasYear = true)
            } else if (day in 1..SimpleDate.daysInMonth(2000, month)) {
                return ParsedBirthDate(SimpleDate.formatMonthDay(month, day), hasYear = false)
            }
        }
        DAY_MONTH_YEAR_REGEX.find(text)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return@let
            val month = SimpleDate.monthNumber(m.groupValues[2]) ?: return@let
            val year = m.groupValues[3].toIntOrNull()
            if (year != null) {
                val d = SimpleDate(year, month, day)
                if (d.isValid()) return ParsedBirthDate(d.toIsoString(), hasYear = true)
            } else if (day in 1..SimpleDate.daysInMonth(2000, month)) {
                return ParsedBirthDate(SimpleDate.formatMonthDay(month, day), hasYear = false)
            }
        }
        SLASH_DATE_DMY_REGEX.find(text)?.let { m ->
            val first = m.groupValues[1].toIntOrNull() ?: return@let
            val second = m.groupValues[2].toIntOrNull() ?: return@let
            val year = m.groupValues[3].toIntOrNull() ?: return@let
            val (day, month) = when {
                first > 12 && second in 1..12 -> first to second
                second > 12 && first in 1..12 -> second to first
                else -> first to second // default to day/month (matches reference device locale)
            }
            val d = SimpleDate(year, month, day)
            if (d.isValid()) return ParsedBirthDate(d.toIsoString(), hasYear = true)
        }
        return null
    }

    private fun trimTrailingFiller(raw: String): String {
        val stopWords = setOf(
            "and", "but", "so", "because", "please", "what", "who", "when", "where", "how",
            "i", "my", "tomorrow", "today", "tonight", "later", "soon", "again", "now", "then",
            "if", "after", "before", "once", "until", "while", "at", "on", "in", "by", "for",
            "with", "from", "back", "up", "out", "over", "next", "this", "that", "asap",
        )
        val words = raw.trim().split(Regex("\\s+")).toMutableList()
        while (words.size > 1 && words.last().lowercase(Locale.US).trimEnd(',', '.') in stopWords) {
            words.removeAt(words.lastIndex)
        }
        return words.joinToString(" ").trim()
    }

    private fun normalizeSlotTopic(raw: String): String {
        val cleaned = raw.lowercase(Locale.US)
            .replace(Regex("\\s+in\\s+"), " ")
            .replace(Regex("\\s+for\\s+"), " ")
            .replace(Regex("\\s+of\\s+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        // Normalize "language coding" / "coding language" / "programming language" nicely
        val tokens = cleaned.split(" ").filter { it.isNotBlank() }
        return if (tokens.size == 2 && tokens[0] == "language") {
            "${tokens[1]} language"
        } else {
            tokens.joinToString(" ")
        }
    }

    private fun derivePreferenceLabel(value: String): String {
        val words = value
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in setOf("the", "and", "for", "with", "that", "this", "use", "using", "replies", "answers") }
            .take(2)
        return if (words.isEmpty()) "Preference" else "Preference: ${titleCaseWords(words.joinToString(" "))}"
    }

    private fun deriveExplicitLabel(payload: String): String {
        val lower = payload.lowercase(Locale.US)
        return when {
            lower.startsWith("always ") || lower.startsWith("never ") ||
                lower.startsWith("i always ") || lower.startsWith("i never ") -> {
                val words = payload.split(Regex("\\s+")).take(4).joinToString(" ")
                "Rule: ${words.take(28)}"
            }
            payload.contains(":") -> payload.substringBefore(":").trim().take(32).ifBlank { "Remembered Note" }
            else -> {
                val words = payload
                    .replace(Regex("[^A-Za-z0-9\\s]"), " ")
                    .trim()
                    .split(Regex("\\s+"))
                    .filter { it.length >= 2 }
                    .take(3)
                if (words.isEmpty()) "Remembered Note" else "Note: ${titleCaseWords(words.joinToString(" "))}"
            }
        }
    }

    private fun classifyExplicitCategory(payload: String): String {
        val lower = payload.lowercase(Locale.US)
        return when {
            lower.startsWith("always ") || lower.startsWith("never ") || "prefer" in lower -> "PREFERENCE"
            "working on" in lower || "project" in lower || "building" in lower -> "CONTEXT"
            else -> "FACT"
        }
    }

    private fun titleCaseWords(raw: String): String =
        raw.split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" ") { w ->
                w.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
            }
}
