package com.receiptscanner.ynab.core

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import java.io.IOException
import java.time.Duration
import java.util.Base64

class AnthropicReader(
    private val apiKey: String,
    private val baseUrl: String = "https://api.anthropic.com",
) : ReceiptReader {
    override fun read(jpeg: ByteArray): ParsedReceipt {
        fun nullable(type: String) = mapOf("anyOf" to listOf(mapOf("type" to type), mapOf("type" to "null")))
        val fields = mapOf(
            "vendor" to nullable("string"), "total" to nullable("number"),
            "card_last4" to nullable("string"), "date" to nullable("string"),
        )
        val schema = JsonOutputFormat.Schema.builder()
            .putAdditionalProperty("type", JsonValue.from("object"))
            .putAdditionalProperty("properties", JsonValue.from(fields))
            .putAdditionalProperty("required", JsonValue.from(fields.keys.toList()))
            .putAdditionalProperty("additionalProperties", JsonValue.from(false))
            .build()
        val image = ImageBlockParam.builder()
            .source(
                Base64ImageSource.builder()
                    .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                    .data(Base64.getEncoder().encodeToString(jpeg))
                    .build()
            )
            .build()
        val params = MessageCreateParams.builder()
            .model("claude-haiku-5-5")
            .maxTokens(4000L)
            .outputConfig(
                OutputConfig.builder()
                    .effort(OutputConfig.Effort.LOW)
                    .format(JsonOutputFormat.builder().schema(schema).build())
                    .build()
            )
            .addUserMessageOfContentBlockParams(
                listOf(
                    ContentBlockParam.ofImage(image),
                    ContentBlockParam.ofText(TextBlockParam.builder().text(ReceiptAnswer.PROMPT).build()),
                )
            )
            .build()

        val client = AnthropicOkHttpClient.builder()
            .apiKey(apiKey).baseUrl(baseUrl).timeout(Duration.ofSeconds(30)).maxRetries(1)
            .build()
        val message = try {
            client.messages().create(params)
        } catch (e: UnauthorizedException) {
            throw IOException("Anthropic rejected the API key.", e)
        } catch (e: RateLimitException) {
            throw IOException("Anthropic's rate limit was reached.", e)
        } catch (e: AnthropicException) {
            throw IOException("The request to Anthropic failed.", e)
        } finally {
            client.close()
        }
        if (message.stopReason().orElse(null) != StopReason.END_TURN) throw IOException("Claude did not finish reading it.")
        return ReceiptAnswer.parse(message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString(""))
    }
}
