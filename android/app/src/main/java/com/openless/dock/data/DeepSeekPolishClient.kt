package com.openless.dock.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Ephemeral in-memory DeepSeek Chat Completions text-polish client used for debug verification of
 * the Voice Polish action when OpenLess Android's companion bridge is not installed.
 *
 * SECURITY:
 * - API keys are held ONLY in volatile process memory and NEVER written to disk or logs.
 * - Endpoint URLs are strictly allowlisted to HTTPS on api.deepseek.com before sending Authorization.
 * - Incomplete/truncated completions (finish_reason != "stop") are rejected so user text is never
 *   replaced with cut-off output.
 */
object DeepSeekPolishClient {
    private const val DEFAULT_ENDPOINT = "https://api.deepseek.com/chat/completions"
    private const val DEFAULT_MODEL = "deepseek-chat"
    internal const val MAX_RESPONSE_BYTES = 256 * 1024
    private val ALLOWED_HOSTS = setOf("api.deepseek.com")

    @Volatile
    private var runtimeApiKey: String? = null

    fun setRuntimeApiKey(key: String?) {
        runtimeApiKey = key?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun hasRuntimeApiKey(): Boolean = !runtimeApiKey.isNullOrBlank()

    fun clearRuntimeApiKey() {
        runtimeApiKey = null
    }

    fun validateEndpoint(endpoint: String): URL {
        val url = URL(endpoint)
        if (!url.protocol.equals("https", ignoreCase = true)) {
            throw IllegalArgumentException("Polish endpoint must use HTTPS")
        }
        val host = url.host?.lowercase(Locale.ROOT).orEmpty()
        if (host !in ALLOWED_HOSTS) {
            throw IllegalArgumentException("Polish endpoint host '$host' is not allowlisted")
        }
        return url
    }

    fun buildRequestPayload(rawText: String, model: String = DEFAULT_MODEL): String {
        val messages = JSONArray()
            .put(
                JSONObject()
                    .put("role", "system")
                    .put(
                        "content",
                        "You are a concise dictation polisher. Fix typos, punctuation, and spoken fillers in the user's text while preserving the original language and meaning. Return ONLY the polished text with no explanation.",
                    ),
            )
            .put(
                JSONObject()
                    .put("role", "user")
                    .put("content", rawText),
            )
        return JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put("messages", messages)
            .toString()
    }

    fun parsePolishedResponse(responseBody: String): String {
        val root = JSONObject(responseBody)
        val choices = root.optJSONArray("choices")
            ?: throw IllegalStateException("Missing choices array in response")
        if (choices.length() == 0) {
            throw IllegalStateException("Empty choices array in response")
        }
        val firstChoice = choices.getJSONObject(0)
        val finishReason = firstChoice.optString("finish_reason", "").trim()
        if (!finishReason.equals("stop", ignoreCase = true)) {
            throw IllegalStateException("Incomplete polish response: finish_reason='${finishReason.ifEmpty { "missing" }}'")
        }
        val msg = firstChoice.optJSONObject("message")
            ?: throw IllegalStateException("Missing message object in choice")
        val content = msg.optString("content", "").trim()
        if (content.isEmpty()) {
            throw IllegalStateException("Empty polished content returned")
        }
        return content
    }

    internal fun readBoundedUtf8(input: InputStream, maxResponseBytes: Int = MAX_RESPONSE_BYTES): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxResponseBytes) {
                throw IllegalStateException("Polish response exceeded $maxResponseBytes byte safety limit")
            }
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun polishBlocking(
        rawText: String,
        apiKeyOverride: String? = null,
        endpoint: String = DEFAULT_ENDPOINT,
        timeoutMs: Int = 15_000,
    ): Result<String> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Input text is empty"))
        }
        val key = (apiKeyOverride ?: runtimeApiKey)?.trim()
        if (key.isNullOrEmpty()) {
            return Result.failure(IllegalStateException("Runtime API key not configured"))
        }

        return runCatching {
            val validatedUrl = validateEndpoint(endpoint)
            val conn = (validatedUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                instanceFollowRedirects = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer $key")
            }
            try {
                val bodyBytes = buildRequestPayload(trimmed).toByteArray(Charsets.UTF_8)
                conn.outputStream.use { it.write(bodyBytes) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val responseText = stream?.use { input ->
                    readBoundedUtf8(input, MAX_RESPONSE_BYTES)
                }.orEmpty()

                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code from polish endpoint")
                }
                parsePolishedResponse(responseText)
            } finally {
                conn.disconnect()
            }
        }
    }
}
