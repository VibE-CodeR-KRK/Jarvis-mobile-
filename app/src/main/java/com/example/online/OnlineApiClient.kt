package com.example.online

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.memory.SensitiveDataGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

fun interface OnlineConnectivityChecker {
    fun hasInternet(): Boolean
}

class AndroidConnectivityChecker(context: Context) : OnlineConnectivityChecker {
    private val appContext = context.applicationContext

    override fun hasInternet(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

/**
 * HTTPS-only OkHttp client for user-configured OpenAI-compatible endpoints.
 * Handles Test Connection, Chat Completions, and Online TTS with strict timeouts,
 * capped response sizes, no redirects, and clean offline fallback.
 */
class OnlineApiClient(
    private val connectivityChecker: OnlineConnectivityChecker,
    private val chatHttpClient: OkHttpClient = buildDefaultClient(
        readTimeoutSec = OnlineApiLimits.READ_TIMEOUT_SEC,
        callTimeoutSec = OnlineApiLimits.CALL_TIMEOUT_SEC,
    ),
) {

    suspend fun testConnection(
        baseUrl: String,
        apiKey: String,
    ): OnlineTestResult = withContext(Dispatchers.IO) {
        val urlCheck = OnlineUrlValidator.validateHttpsBaseUrl(baseUrl)
        if (urlCheck !is BaseUrlValidationResult.Valid) {
            return@withContext OnlineTestResult.Error((urlCheck as BaseUrlValidationResult.Invalid).reason)
        }
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext OnlineTestResult.Error("Enter and save an API key first.")
        }
        if (!connectivityChecker.hasInternet()) {
            return@withContext OnlineTestResult.Error("No internet connection. Connect to Wi-Fi or mobile data and try again.")
        }

        val request = Request.Builder()
            .url("${urlCheck.normalizedUrl}/models")
            .get()
            .header("Authorization", "Bearer $cleanKey")
            .header("Accept", "application/json")
            .build()

        try {
            chatHttpClient.newCall(request).awaitCancellable().use { resp ->
                val rawBody = readBodyCapped(resp.body, OnlineApiLimits.MAX_MODELS_RESPONSE_BYTES)
                if (!resp.isSuccessful) {
                    return@withContext OnlineTestResult.Error(
                        formatHttpError(resp.code, rawBody, "Connection test failed"),
                    )
                }
                val text = rawBody.toString(Charsets.UTF_8)
                val count = parseModelsCount(text)
                OnlineTestResult.Success(host = urlCheck.host, modelCount = count)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            OnlineTestResult.Error(friendlyNetworkError(e))
        } catch (e: Exception) {
            OnlineTestResult.Error(e.message ?: "Connection test failed.")
        }
    }

    suspend fun sendChatCompletion(
        config: OnlineApiConfig,
        apiKey: String,
        currentPrompt: String,
        recentHistory: List<Pair<String, String>>,
        approvedMemoryLines: List<String>,
        attachedFileText: String = "",
        systemInstructions: String = "",
        webSearchContextText: String = "",
        webSearchAvailable: Boolean = false,
    ): OnlineChatOutcome = withContext(Dispatchers.IO) {
        val urlCheck = OnlineUrlValidator.validateHttpsBaseUrl(config.baseUrl)
        if (urlCheck !is BaseUrlValidationResult.Valid) {
            return@withContext OnlineChatOutcome.Error((urlCheck as BaseUrlValidationResult.Invalid).reason)
        }
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext OnlineChatOutcome.Error("No API key saved. Add one in Settings → Online AI (API).")
        }
        if (!connectivityChecker.hasInternet()) {
            return@withContext OnlineChatOutcome.FallbackToOffline(
                "No internet connection — using your offline model instead."
            )
        }

        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = config.chatModel,
            currentPrompt = currentPrompt,
            recentHistory = recentHistory,
            approvedMemoryLines = approvedMemoryLines,
            includeMemoriesApproved = config.includeMemoriesApproved,
            attachedFileText = attachedFileText,
            systemInstructions = systemInstructions,
            webSearchContextText = webSearchContextText,
            webSearchAvailable = webSearchAvailable,
        )
        val jsonBody = OnlineJsonCodec.encodeChatRequest(payload)
        val request = Request.Builder()
            .url("${urlCheck.normalizedUrl}/chat/completions")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $cleanKey")
            .header("Accept", "application/json")
            .build()

        val call = chatHttpClient.newCall(request)
        try {
            call.awaitCancellable().use { resp ->
                val rawBytes = readBodyCapped(resp.body, OnlineApiLimits.MAX_CHAT_RESPONSE_BYTES)
                val bodyText = rawBytes.toString(Charsets.UTF_8)
                if (!resp.isSuccessful) {
                    val errorMsg = formatHttpError(resp.code, rawBytes, "Online reply failed")
                    return@withContext OnlineChatOutcome.Error(
                        reason = errorMsg,
                        statusCode = resp.code,
                        isRecoverableWithFallback = resp.code in setOf(401, 402, 429),
                    )
                }
                parseChatCompletionResponse(bodyText, fallbackModel = config.chatModel)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (call.isCanceled() || !currentCoroutineContext().isActive) {
                throw CancellationException("Online request cancelled.", e)
            }
            if (isConnectivityFailure(e)) {
                OnlineChatOutcome.FallbackToOffline(
                    "Could not reach ${urlCheck.host} — using your offline model instead."
                )
            } else {
                OnlineChatOutcome.Error(
                    reason = friendlyNetworkError(e),
                    statusCode = 0,
                    isRecoverableWithFallback = true,
                )
            }
        } catch (e: Exception) {
            if (call.isCanceled() || !currentCoroutineContext().isActive) {
                throw CancellationException("Online request cancelled.", e)
            }
            OnlineChatOutcome.Error(e.message ?: "Could not read the online reply.")
        }
    }

    suspend fun sendChatCompletionStream(
        config: OnlineApiConfig,
        apiKey: String,
        currentPrompt: String,
        recentHistory: List<Pair<String, String>>,
        approvedMemoryLines: List<String>,
        attachedFileText: String = "",
        systemInstructions: String = "",
        webSearchContextText: String = "",
        webSearchAvailable: Boolean = false,
        onToken: (String) -> Unit,
    ): OnlineChatOutcome = withContext(Dispatchers.IO) {
        val urlCheck = OnlineUrlValidator.validateHttpsBaseUrl(config.baseUrl)
        if (urlCheck !is BaseUrlValidationResult.Valid) {
            return@withContext OnlineChatOutcome.Error((urlCheck as BaseUrlValidationResult.Invalid).reason)
        }
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext OnlineChatOutcome.Error("No API key saved. Add one in Settings → Online AI (API).")
        }
        if (!connectivityChecker.hasInternet()) {
            return@withContext OnlineChatOutcome.FallbackToOffline(
                "No internet connection — using your offline model instead."
            )
        }

        val payload = OnlineDisclosureFormatter.buildChatPayload(
            model = config.chatModel,
            currentPrompt = currentPrompt,
            recentHistory = recentHistory,
            approvedMemoryLines = approvedMemoryLines,
            includeMemoriesApproved = config.includeMemoriesApproved,
            attachedFileText = attachedFileText,
            systemInstructions = systemInstructions,
            webSearchContextText = webSearchContextText,
            webSearchAvailable = webSearchAvailable,
        )
        val jsonBody = OnlineJsonCodec.encodeChatRequest(payload, stream = true)
        val request = Request.Builder()
            .url("${urlCheck.normalizedUrl}/chat/completions")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $cleanKey")
            .header("Accept", "text/event-stream, application/json")
            .build()

        val call = chatHttpClient.newCall(request)
        val activeResponseRef = AtomicReference<Response?>(null)
        val streamCompleted = AtomicBoolean(false)
        coroutineScope {
            val cancelWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (!streamCompleted.get()) {
                        runCatching { call.cancel() }
                        runCatching { activeResponseRef.getAndSet(null)?.close() }
                    }
                }
            }
            try {
                currentCoroutineContext().ensureActive()
                call.awaitCancellable().use { resp ->
                    activeResponseRef.set(resp)
                    currentCoroutineContext().ensureActive()
                    if (!resp.isSuccessful) {
                        val rawBytes = readBodyCapped(resp.body, OnlineApiLimits.MAX_CHAT_RESPONSE_BYTES)
                        val errorMsg = formatHttpError(resp.code, rawBytes, "Online reply failed")
                        return@coroutineScope OnlineChatOutcome.Error(
                            reason = errorMsg,
                            statusCode = resp.code,
                            isRecoverableWithFallback = resp.code in setOf(401, 402, 429),
                        )
                    }

                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    val body = resp.body ?: return@coroutineScope OnlineChatOutcome.Error("Empty response from server.")

                    if (!contentType.contains("event-stream")) {
                        val rawBytes = readBodyCapped(body, OnlineApiLimits.MAX_CHAT_RESPONSE_BYTES)
                        currentCoroutineContext().ensureActive()
                        val parsed = parseChatCompletionResponse(rawBytes.toString(Charsets.UTF_8), config.chatModel)
                        if (parsed is OnlineChatOutcome.Success) {
                            currentCoroutineContext().ensureActive()
                            onToken(parsed.content)
                        }
                        return@coroutineScope parsed
                    }

                    val accumulated = StringBuilder()
                    var modelUsed = config.chatModel
                    var totalTokens = 0
                    var bytesRead = 0L

                    body.source().use { source ->
                        while (!source.exhausted()) {
                            currentCoroutineContext().ensureActive()
                            val line = source.readUtf8Line() ?: break
                            currentCoroutineContext().ensureActive()
                            bytesRead += line.length + 1
                            if (bytesRead > OnlineApiLimits.MAX_CHAT_RESPONSE_BYTES) {
                                throw IOException("Streaming response exceeded size limit.")
                            }
                            when (val parsed = parseSseLine(line)) {
                                is SseParseResult.Ignore -> continue
                                is SseParseResult.Done -> break
                                is SseParseResult.Error -> return@coroutineScope OnlineChatOutcome.Error(parsed.reason)
                                is SseParseResult.Delta -> {
                                    if (!parsed.model.isNullOrBlank()) modelUsed = parsed.model
                                    if (parsed.totalTokens != null && parsed.totalTokens > 0) {
                                        totalTokens = parsed.totalTokens
                                    }
                                    if (!parsed.text.isNullOrEmpty()) {
                                        currentCoroutineContext().ensureActive()
                                        accumulated.append(parsed.text)
                                        onToken(parsed.text)
                                    }
                                }
                            }
                        }
                    }

                    currentCoroutineContext().ensureActive()
                    val finalContent = accumulated.toString().trim()
                    if (finalContent.isEmpty()) {
                        return@coroutineScope OnlineChatOutcome.Error("Server returned an empty streaming reply.")
                    }
                    OnlineChatOutcome.Success(
                        content = finalContent,
                        modelUsed = modelUsed,
                        totalTokens = totalTokens,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (call.isCanceled() || !currentCoroutineContext().isActive) {
                    throw CancellationException("Online streaming reply cancelled.", e)
                }
                if (isConnectivityFailure(e)) {
                    OnlineChatOutcome.FallbackToOffline(
                        "Could not reach ${urlCheck.host} — using your offline model instead."
                    )
                } else {
                    OnlineChatOutcome.Error(
                        reason = friendlyNetworkError(e),
                        statusCode = 0,
                        isRecoverableWithFallback = true,
                    )
                }
            } catch (e: Exception) {
                if (call.isCanceled() || !currentCoroutineContext().isActive) {
                    throw CancellationException("Online streaming reply cancelled.", e)
                }
                OnlineChatOutcome.Error(e.message ?: "Could not read the streaming online reply.")
            } finally {
                streamCompleted.set(true)
                cancelWatcher.cancel()
                activeResponseRef.set(null)
            }
        }
    }



    suspend fun synthesizeGoogleTts(
        apiKey: String,
        text: String,
        speedPercent: Int = 100,
        voiceName: String = OnlineTtsLimits.DEFAULT_GOOGLE_VOICE,
        endpointUrl: String = OnlineTtsLimits.GOOGLE_TTS_ENDPOINT,
    ): OnlineTtsOutcome = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext OnlineTtsOutcome.Error("Nothing to speak.")
        }
        if (SensitiveDataGuard.containsSensitiveData(cleanText) ||
            SensitiveDataGuard.isSecretAssignment(cleanText)
        ) {
            return@withContext OnlineTtsOutcome.Error(
                "Blocked Online TTS: text appears to contain sensitive data. Using Android TTS instead."
            )
        }
        val urlCheck = OnlineUrlValidator.validateHttpsBaseUrl(endpointUrl)
        if (urlCheck !is BaseUrlValidationResult.Valid) {
            return@withContext OnlineTtsOutcome.Error((urlCheck as BaseUrlValidationResult.Invalid).reason)
        }
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext OnlineTtsOutcome.Error("No Online TTS API key saved.")
        }
        if (!connectivityChecker.hasInternet()) {
            return@withContext OnlineTtsOutcome.Error("No internet connection for Online TTS.")
        }

        val cleanVoice = voiceName.trim().ifBlank { OnlineTtsLimits.DEFAULT_GOOGLE_VOICE }
        val langParts = cleanVoice.split("-")
        val languageCode = if (langParts.size >= 2) "${langParts[0]}-${langParts[1]}" else "en-US"
        val cappedText = cleanText.take(OnlineTtsLimits.MAX_TTS_INPUT_CHARS)
        val speedFactor = (speedPercent.coerceIn(50, 200)) / 100f
        val jsonBody = OnlineJsonCodec.encodeGoogleTtsRequest(
            text = cappedText,
            languageCode = languageCode,
            voiceName = cleanVoice,
            ssmlGender = "NEUTRAL",
            speakingRate = speedFactor,
        )
        val request = Request.Builder()
            .url(urlCheck.normalizedUrl)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("X-Goog-Api-Key", cleanKey)
            .header("Accept", "application/json")
            .build()

        try {
            chatHttpClient.newCall(request).awaitCancellable().use { resp ->
                val rawBody = readBodyCapped(resp.body, OnlineTtsLimits.MAX_TTS_AUDIO_BYTES)
                if (!resp.isSuccessful) {
                    return@withContext OnlineTtsOutcome.Error(
                        formatHttpError(resp.code, rawBody, "Google Cloud TTS failed")
                    )
                }
                val jsonText = rawBody.toString(Charsets.UTF_8)
                val parsedMap = OnlineJsonCodec.parse(jsonText) as? Map<*, *>
                    ?: return@withContext OnlineTtsOutcome.Error("Invalid TTS response JSON.")
                val audioContentB64 = parsedMap["audioContent"] as? String
                    ?: return@withContext OnlineTtsOutcome.Error("Server did not return audioContent.")
                val bytes = decodeBase64OrNull(audioContentB64)
                    ?: return@withContext OnlineTtsOutcome.Error("Could not decode audioContent base64.")
                if (bytes.isEmpty()) {
                    return@withContext OnlineTtsOutcome.Error("Google Cloud TTS returned empty audio.")
                }
                OnlineTtsOutcome.Success(audioBytes = bytes, mimeType = "audio/mp3")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            OnlineTtsOutcome.Error(friendlyNetworkError(e))
        } catch (e: Exception) {
            OnlineTtsOutcome.Error(e.message ?: "Google Cloud TTS failed.")
        }
    }




    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun buildDefaultClient(
            readTimeoutSec: Long,
            callTimeoutSec: Long,
        ): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(OnlineApiLimits.CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(OnlineApiLimits.WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(callTimeoutSec, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain ->
                val req = chain.request()
                if (!req.url.isHttps) {
                    throw IOException("Blocked non-HTTPS request.")
                }
                chain.proceed(req)
            }
            .build()

        private suspend fun Call.awaitCancellable(): Response =
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { runCatching { cancel() } }
                enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!cont.isCancelled) {
                            cont.resumeWith(Result.failure(e))
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isCancelled) {
                            runCatching { response.close() }
                            return
                        }
                        cont.resumeWith(Result.success(response))
                    }
                })
            }

        internal fun readBodyCapped(body: ResponseBody?, maxBytes: Long): ByteArray {
            if (body == null) return ByteArray(0)
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) {
                throw IOException("Response exceeded size limit (${maxBytes / (1024 * 1024)} MB).")
            }
            body.byteStream().use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IOException("Response exceeded size limit (${maxBytes / (1024 * 1024)} MB).")
                    }
                    out.write(buf, 0, read)
                }
                return out.toByteArray()
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun parseModelsCount(jsonText: String): Int = runCatching {
            val root = OnlineJsonCodec.parse(jsonText) as? Map<String, Any?> ?: return@runCatching 0
            val data = root["data"] as? List<Any?> ?: return@runCatching 0
            data.size
        }.getOrDefault(0)

        @Suppress("UNCHECKED_CAST")
        fun parseChatCompletionResponse(
            jsonText: String,
            fallbackModel: String,
        ): OnlineChatOutcome {
            val root = runCatching { OnlineJsonCodec.parse(jsonText) as? Map<String, Any?> }.getOrNull()
                ?: return OnlineChatOutcome.Error("Server returned invalid JSON.")

            extractErrorMessage(root)?.let { return OnlineChatOutcome.Error(it) }

            val modelUsed = (root["model"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackModel
            val choices = root["choices"] as? List<Any?>
            val firstChoice = choices?.firstOrNull() as? Map<String, Any?>
            val message = firstChoice?.get("message") as? Map<String, Any?>
            val content = (message?.get("content") as? String)?.trim()
                ?: return OnlineChatOutcome.Error("Server reply did not contain any text.")
            if (content.isEmpty()) {
                return OnlineChatOutcome.Error("Server returned an empty reply.")
            }

            val usage = root["usage"] as? Map<String, Any?>
            val totalTokens = (usage?.get("total_tokens") as? Number)?.toInt() ?: 0
            return OnlineChatOutcome.Success(
                content = content,
                modelUsed = modelUsed,
                totalTokens = totalTokens,
            )
        }

        sealed interface SseParseResult {
            data object Ignore : SseParseResult
            data object Done : SseParseResult
            data class Delta(
                val text: String?,
                val model: String?,
                val totalTokens: Int?,
            ) : SseParseResult
            data class Error(val reason: String) : SseParseResult
        }

        @Suppress("UNCHECKED_CAST")
        fun parseSseLine(rawLine: String): SseParseResult {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith(":")) return SseParseResult.Ignore
            if (!line.startsWith("data:")) return SseParseResult.Ignore
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty()) return SseParseResult.Ignore
            if (payload == "[DONE]") return SseParseResult.Done

            val root = runCatching { OnlineJsonCodec.parse(payload) as? Map<String, Any?> }.getOrNull()
                ?: return SseParseResult.Ignore

            extractErrorMessage(root)?.let { return SseParseResult.Error(it) }

            val model = (root["model"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val choices = root["choices"] as? List<Any?>
            val firstChoice = choices?.firstOrNull() as? Map<String, Any?>
            val delta = firstChoice?.get("delta") as? Map<String, Any?>
            val deltaText = (delta?.get("content") as? String)
                ?: (firstChoice?.get("message") as? Map<String, Any?>)?.get("content") as? String
            val usage = root["usage"] as? Map<String, Any?>
            val totalTokens = (usage?.get("total_tokens") as? Number)?.toInt()

            return SseParseResult.Delta(
                text = deltaText,
                model = model,
                totalTokens = totalTokens,
            )
        }



        @Suppress("UNCHECKED_CAST")
        private fun extractErrorMessage(root: Map<String, Any?>): String? {
            val errObj = root["error"] as? Map<String, Any?> ?: return null
            val msg = (errObj["message"] as? String)?.trim()?.take(240)
            return msg?.takeIf { it.isNotEmpty() }
        }

        internal fun formatHttpError(code: Int, rawBytes: ByteArray, prefix: String): String {
            val apiMsg = runCatching {
                val root = OnlineJsonCodec.parse(rawBytes.toString(Charsets.UTF_8)) as? Map<*, *>
                val err = root?.get("error") as? Map<*, *>
                (err?.get("message") as? String)?.trim()?.take(200)
            }.getOrNull()
            return when {
                code == 401 -> "API key was rejected (HTTP 401). Check your key in Settings."
                code == 402 -> "Out of credits or billing required (HTTP 402). Check your provider balance or switch providers."
                code == 403 -> "Access denied by server (HTTP 403)."
                code == 404 -> apiMsg ?: "Endpoint or model not found (HTTP 404). Check your base URL and model name."
                code == 429 -> "Rate limit or quota reached (HTTP 429)."
                !apiMsg.isNullOrBlank() -> "$prefix (HTTP $code): $apiMsg"
                else -> "$prefix (HTTP $code)."
            }
        }

        private fun isConnectivityFailure(e: IOException): Boolean =
            e is UnknownHostException || e is ConnectException || e is SocketTimeoutException

        private fun friendlyNetworkError(e: IOException): String = when (e) {
            is UnknownHostException -> "No internet connection or server address could not be found."
            is SocketTimeoutException -> "Connection timed out. Try again or switch back to offline mode."
            is ConnectException -> "Could not connect to the server."
            else -> e.message ?: "Network error."
        }

        /**
         * Pure-Kotlin RFC 4648 Base64 decoder compatible with Android minSdk 24+ and JVM tests.
         * Ignores ASCII whitespace (newlines/spaces) often inserted by JSON serializers.
         */
        internal fun decodeBase64OrNull(input: String): ByteArray? {
            val cleaned = buildString(input.length) {
                for (ch in input) {
                    if (!ch.isWhitespace()) append(ch)
                }
            }
            if (cleaned.isEmpty() || cleaned.length % 4 != 0) return null
            val out = ByteArrayOutputStream((cleaned.length / 4) * 3)
            var i = 0
            while (i < cleaned.length) {
                val c0 = base64Index(cleaned[i])
                val c1 = base64Index(cleaned[i + 1])
                val ch2 = cleaned[i + 2]
                val ch3 = cleaned[i + 3]
                val pad2 = ch2 == '='
                val pad3 = ch3 == '='
                if (c0 < 0 || c1 < 0) return null
                if (pad2 && (!pad3 || i + 4 != cleaned.length)) return null
                if (pad3 && i + 4 != cleaned.length) return null
                val c2 = if (pad2) 0 else base64Index(ch2)
                val c3 = if (pad3) 0 else base64Index(ch3)
                if (c2 < 0 || c3 < 0) return null

                val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
                out.write((triple shr 16) and 0xFF)
                if (!pad2) out.write((triple shr 8) and 0xFF)
                if (!pad3) out.write(triple and 0xFF)
                i += 4
            }
            return out.toByteArray()
        }

        private fun base64Index(ch: Char): Int = when (ch) {
            in 'A'..'Z' -> ch - 'A'
            in 'a'..'z' -> ch - 'a' + 26
            in '0'..'9' -> ch - '0' + 52
            '+' -> 62
            '/' -> 63
            else -> -1
        }
    }
}
