package com.openless.dock.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ephemeral in-memory DeepSeek Chat Completions text-polish client used for live verification of
 * the Voice Polish action when OpenLess Android's companion bridge is not installed.
 *
 * SECURITY: API keys are held ONLY in volatile process memory and are NEVER written to disk,
 * SharedPreferences, logs, or source files.
 */
object DeepSeekPolishClient {
    private const val DEFAULT_ENDPOINT = "https://api.deepseek.com/chat/completions"
    private const val DEFAULT_MODEL = "deepseek-chat"

    @Volatile
    private var runtimeApiKey: String? = null

    fun setRuntimeApiKey(key: String?) {
        runtimeApiKey = key?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun hasRuntimeApiKey(): Boolean = !runtimeApiKey.isNullOrBlank()

    fun clearRuntimeApiKey() {
        runtimeApiKey = null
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
        val msg = choices.getJSONObject(0).optJSONObject("message")
            ?: throw IllegalStateException("Missing message object in choice")
        val content = msg.optString("content", "").trim()
        if (content.isEmpty()) {
            throw IllegalStateException("Empty polished content returned")
        }
        return content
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
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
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
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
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
