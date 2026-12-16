package com.example.online

/**
 * Minimal pure-Kotlin JSON encoder/decoder so request building and response parsing
 * work identically on Android and in fast pure-JVM unit tests without external dependencies.
 */
object OnlineJsonCodec {

    fun escapeString(value: String): String = buildString(value.length + 2) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
    }

    fun quote(value: String): String = "\"${escapeString(value)}\""

    fun encodeChatRequest(payload: OnlineChatPayload, stream: Boolean = false): String = buildString {
        append('{')
        append("\"model\":").append(quote(payload.model)).append(',')
        append("\"stream\":").append(stream).append(',')
        append("\"messages\":[")
        payload.messages.forEachIndexed { idx, msg ->
            if (idx > 0) append(',')
            append("{\"role\":").append(quote(msg.role))
            append(",\"content\":").append(quote(msg.content))
            append('}')
        }
        append("]}")
    }

    fun encodeImageRequest(
        model: String,
        prompt: String,
        size: String = OnlineApiLimits.DEFAULT_IMAGE_SIZE,
    ): String = buildString {
        append('{')
        append("\"model\":").append(quote(model.trim())).append(',')
        append("\"prompt\":").append(quote(prompt.trim())).append(',')
        append("\"n\":1,")
        append("\"size\":").append(quote(size))
        append('}')
    }

    fun encodeSpeechRequest(
        model: String,
        voice: String,
        input: String,
        speed: Float = 1.0f,
    ): String = buildString {
        val clampedSpeed = speed.coerceIn(0.5f, 2.0f)
        append('{')
        append("\"model\":").append(quote(model.trim())).append(',')
        append("\"voice\":").append(quote(voice.trim())).append(',')
        append("\"input\":").append(quote(input.trim())).append(',')
        append("\"speed\":").append(clampedSpeed)
        append('}')
    }

    fun parse(json: String): Any? = JsonReader(json).parseValue()

    private class JsonReader(private val input: String) {
        private var pos = 0
        private val len = input.length

        private fun skipWs() {
            while (pos < len && input[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWs()
            if (pos >= len) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = input[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> if (ch == '-' || ch in '0'..'9') parseNumber()
                else throw IllegalArgumentException("Unexpected character '$ch' at index $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < len && input[pos] == '}') {
                pos++
                return map
            }
            while (pos < len) {
                skipWs()
                if (pos >= len || input[pos] != '"') {
                    throw IllegalArgumentException("Expected string key at index $pos")
                }
                val key = parseString()
                skipWs()
                if (pos >= len || input[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' at index $pos")
                }
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos >= len) throw IllegalArgumentException("Unterminated JSON object")
                when (input[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                }
            }
            throw IllegalArgumentException("Unterminated JSON object")
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < len && input[pos] == ']') {
                pos++
                return list
            }
            while (pos < len) {
                list += parseValue()
                skipWs()
                if (pos >= len) throw IllegalArgumentException("Unterminated JSON array")
                when (input[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                }
            }
            throw IllegalArgumentException("Unterminated JSON array")
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < len) {
                val ch = input[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (pos >= len) throw IllegalArgumentException("Unterminated escape sequence")
                    when (val esc = input[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > len) throw IllegalArgumentException("Incomplete unicode escape")
                            val hex = input.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16)
                                ?: throw IllegalArgumentException("Invalid unicode escape: \\u$hex")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseLiteral(expected: String, value: Any?): Any? {
            if (input.startsWith(expected, startIndex = pos)) {
                pos += expected.length
                return value
            }
            throw IllegalArgumentException("Invalid literal at index $pos")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (input[pos] == '-') pos++
            while (pos < len && input[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < len && input[pos] == '.') {
                isFloat = true
                pos++
                while (pos < len && input[pos] in '0'..'9') pos++
            }
            if (pos < len && (input[pos] == 'e' || input[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < len && (input[pos] == '+' || input[pos] == '-')) pos++
                while (pos < len && input[pos] in '0'..'9') pos++
            }
            val token = input.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLongOrNull() ?: token.toDouble()
        }
    }
}
