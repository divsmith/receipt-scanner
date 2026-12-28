package com.receiptscanner.ynab.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/** For providers with an OpenAI-style chat completions endpoint. */
open class ChatCompletionsReader(
    private val company: String,
    private val url: String,
    private val apiKey: String,
    timeoutSeconds: Long,
    private val configure: JSONObject.() -> Unit,
) : ReceiptReader {
    private val http = OkHttpClient.Builder()
        .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .build()

    override fun read(jpeg: ByteArray): ParsedReceipt {
        val image = JSONObject().put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg))
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", ReceiptAnswer.PROMPT))
            .put(JSONObject().put("type", "image_url").put("image_url", image))
        val body = JSONObject()
            .put("temperature", 0)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .apply(configure)
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (response.code != 200) {
                throw IOException(
                    when (response.code) {
                        401, 403 -> "$company rejected the API key."
                        429 -> "$company's free limit was reached."
                        else -> "$company returned error ${response.code}."
                    }
                )
            }
            val answer = try {
                JSONObject(response.body?.string().orEmpty())
                    .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            } catch (e: JSONException) {
                throw IOException("$company sent an unreadable response.", e)
            }
            return ReceiptAnswer.parse(answer)
        }
    }
}
