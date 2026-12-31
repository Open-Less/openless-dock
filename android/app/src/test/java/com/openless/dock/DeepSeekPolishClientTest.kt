package com.openless.dock

import com.openless.dock.data.DeepSeekPolishClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekPolishClientTest {

    @After
    fun tearDown() {
        DeepSeekPolishClient.clearRuntimeApiKey()
    }

    @Test
    fun requestPayloadContainsDeepSeekChatModelAndUserPrompt() {
        val json = JSONObject(DeepSeekPolishClient.buildRequestPayload("呃 明天下午三点开会"))
        assertEquals("deepseek-chat", json.getString("model"))
        val messages = json.getJSONArray("messages")
        assertEquals(2, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("呃 明天下午三点开会", messages.getJSONObject(1).getString("content"))
    }

    @Test
    fun parsesStandardChatCompletionResponse() {
        val body = """
            {
              "choices": [
                {
                  "index": 0,
                  "finish_reason": "stop",
                  "message": {
                    "role": "assistant",
                    "content": "  明天下午三点开会。  "
                  }
                }
              ]
            }
        """.trimIndent()
        assertEquals("明天下午三点开会。", DeepSeekPolishClient.parsePolishedResponse(body))
    }

    @Test
    fun rejectsEmptyInputOrMissingKeyWithoutNetworkCall() {
        DeepSeekPolishClient.clearRuntimeApiKey()
        assertFalse(DeepSeekPolishClient.hasRuntimeApiKey())
        assertTrue(DeepSeekPolishClient.polishBlocking("").isFailure)
        assertTrue(DeepSeekPolishClient.polishBlocking("hello").isFailure)
    }

    @Test
    fun runtimeKeySetAndClearAreVolatileOnly() {
        DeepSeekPolishClient.setRuntimeApiKey("dummy-non-secret-test-placeholder")
        assertTrue(DeepSeekPolishClient.hasRuntimeApiKey())
        DeepSeekPolishClient.clearRuntimeApiKey()
        assertFalse(DeepSeekPolishClient.hasRuntimeApiKey())
    }
}
