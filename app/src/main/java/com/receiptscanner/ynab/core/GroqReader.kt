package com.receiptscanner.ynab.core

class GroqReader(
    apiKey: String,
    url: String = "https://api.groq.com/openai/v1/chat/completions",
) : ChatCompletionsReader("Groq", url, apiKey, 30, {
    put("model", "qwen/qwen3.8-27b")
    put("max_completion_tokens", 600)
    put("reasoning_effort", "none")
    put("response_format", org.json.JSONObject().put("type", "json_object"))
})
