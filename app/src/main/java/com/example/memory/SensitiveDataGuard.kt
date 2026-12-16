package com.example.memory

/**
 * Guards automatic memory extraction against storing credentials, payment cards,
 * or government-issued identification numbers.
 */
object SensitiveDataGuard {

    private val SECRET_KEYWORDS = Regex(
        "\\b(password|passwd|passcode|pin\\s*code|my\\s+pin\\s+is|api[_\\s-]*key|secret[_\\s-]*key|" +
            "private[_\\s-]*key|access[_\\s-]*token|auth[_\\s-]*token|refresh[_\\s-]*token|" +
            "bearer\\s+\\S+|ssh[_\\s-]*key|recovery\\s+phrase|seed\\s+phrase|mnemonic|" +
            "otp|2fa|cvv|cvc|security\\s+code|bank\\s+account|routing\\s+number|iban|swift\\s+code)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val GOV_ID_KEYWORDS = Regex(
        "\\b(ssn|social\\s+security|aadhaar|aadhar|pan\\s+card|pan\\s+number|passport|" +
            "driver'?s?\\s+licen[cs]e|driving\\s+licen[cs]e|national\\s+id|gov(?:ernment|t)?\\s+id|" +
            "voter\\s+id|tax\\s+id|itin|ein|tin\\s+number|id\\s+number)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val CARD_CONTEXT_KEYWORDS = Regex(
        "\\b(card|credit|debit|visa|mastercard|amex|discover|rupay|maestro)\\b",
        RegexOption.IGNORE_CASE,
    )

    // Known provider key/token prefixes (case-sensitive where prefix casing is fixed).
    private val KNOWN_KEY_PREFIXES = Regex(
        "\\b(?:sk-[A-Za-z0-9_-]{4,}|" +
            "sk_live_[A-Za-z0-9_-]{4,}|" +
            "rk_live_[A-Za-z0-9_-]{4,}|" +
            "ghp_[A-Za-z0-9_-]{4,}|" +
            "github_pat_[A-Za-z0-9_-]{4,}|" +
            "AKIA[0-9A-Z]{6,}|" +
            "AIza[0-9A-Za-z_-]{6,}|" +
            "xox[0-9A-Za-z_-]{6,}|" +
            "hf_[A-Za-z0-9]{4,}|" +
            "nvapi-[A-Za-z0-9_-]{4,})",
    )

    // Bare assignments like "key is abcdef", "token = 123456", "secret: value1", "apikey=abcdef".
    private val BARE_SECRET_ASSIGNMENT = Regex(
        "\\b(?:key|token|secret|apikey)\\s*(?:\\bis\\b|[=:])\\s*[\"']?([^\\s\"',;]{6,})",
        RegexOption.IGNORE_CASE,
    )

    private val US_SSN_PATTERN = Regex("\\b\\d{3}-\\d{2}-\\d{4}\\b")
    private val INDIA_PAN_PATTERN = Regex("\\b[A-Za-z]{5}\\d{4}[A-Za-z]\\b")
    private val INDIA_AADHAAR_SPACED_PATTERN = Regex("\\b\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}\\b")
    private val CANDIDATE_DIGIT_SEQUENCE = Regex("(?:\\d[\\s-]?){13,19}")
    private val FOUR_BY_FOUR_CARD = Regex("\\b\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}[\\s-]\\d{3,4}\\b")
    private val TWELVE_CONSECUTIVE_DIGITS = Regex("\\b\\d{12}\\b")
    private val ASSIGNMENT_OPERATOR = Regex("(\\b(?:is|was|are|equals)\\b|[:=])", RegexOption.IGNORE_CASE)

    /**
     * Returns true if [text] contains a password/token, known API key format, bare secret assignment,
     * payment card number, or government ID pattern/keyword and must never be stored or sent online.
     */
    fun containsSensitiveData(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (KNOWN_KEY_PREFIXES.containsMatchIn(trimmed)) return true
        if (BARE_SECRET_ASSIGNMENT.containsMatchIn(trimmed)) return true
        if (SECRET_KEYWORDS.containsMatchIn(trimmed)) return true
        if (GOV_ID_KEYWORDS.containsMatchIn(trimmed)) return true
        if (US_SSN_PATTERN.containsMatchIn(trimmed)) return true
        if (INDIA_PAN_PATTERN.containsMatchIn(trimmed)) return true
        if (INDIA_AADHAAR_SPACED_PATTERN.containsMatchIn(trimmed) && !FOUR_BY_FOUR_CARD.containsMatchIn(trimmed)) {
            return true
        }
        if (FOUR_BY_FOUR_CARD.containsMatchIn(trimmed)) return true
        if (CARD_CONTEXT_KEYWORDS.containsMatchIn(trimmed) && containsCardLengthDigits(trimmed)) {
            return true
        }
        if (containsLuhnValidCard(trimmed)) return true
        if (TWELVE_CONSECUTIVE_DIGITS.containsMatchIn(trimmed)) return true
        return false
    }

    /**
     * Returns true when a non-question sentence looks like the user is sharing/assigning
     * a secret value (e.g., "my phone password is ...", "the api key for my model is ..."),
     * so PALM can warn the user and avoid echoing the secret back.
     */
    fun isSecretAssignment(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.endsWith("?")) return false
        return containsSensitiveData(trimmed) && ASSIGNMENT_OPERATOR.containsMatchIn(trimmed)
    }

    private fun containsCardLengthDigits(text: String): Boolean {
        return CANDIDATE_DIGIT_SEQUENCE.findAll(text).any { match ->
            val digits = match.value.filter { it.isDigit() }
            digits.length in 13..19
        }
    }

    private fun containsLuhnValidCard(text: String): Boolean {
        return CANDIDATE_DIGIT_SEQUENCE.findAll(text).any { match ->
            val digits = match.value.filter { it.isDigit() }
            digits.length in 13..19 && passesLuhn(digits)
        }
    }

    internal fun passesLuhn(digits: String): Boolean {
        if (digits.length !in 13..19 || digits.any { !it.isDigit() }) return false
        var sum = 0
        var doubleNext = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (doubleNext) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            doubleNext = !doubleNext
        }
        return sum % 10 == 0
    }
}
