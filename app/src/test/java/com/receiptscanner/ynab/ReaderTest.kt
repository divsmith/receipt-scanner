package com.receiptscanner.ynab

import com.receiptscanner.ynab.core.AnthropicReader
import com.receiptscanner.ynab.core.GroqReader
import com.receiptscanner.ynab.core.ReceiptAnswer
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

class ReaderTest {
    private val server = MockWebServer()
    private val answer = """{"vendor":"Shop","total":43.26,"card_last4":"4821","date":null}"""

    @After fun stop() = server.shutdown()

    private fun reply(body: String, code: Int = 200) = server.enqueue(
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    )

    @Test
    fun implausibleValuesAreLeftBlank() {
        val r = ReceiptAnswer.parse(
            """{"vendor":null,"total":-3,"card_last4":"XX12","date":"2027-02-01"}""", LocalDate.of(2026, 12, 28),
        )
        assertNull(r.vendor)
        assertNull(r.total)
        assertNull(r.cardLast4)
        assertNull(r.date)
        assertThrows(IOException::class.java) { ReceiptAnswer.parse("sorry") }
    }

    @Test
    fun groqSendsThePhotoAndReadsTheAnswer() {
        reply(JSONObject().put("choices", listOf(mapOf("message" to mapOf("content" to answer)))).toString())
        val receipt = GroqReader("k", server.url("/chat").toString()).read(byteArrayOf(1, 2, 3))
        assertEquals(BigDecimal("43.26"), receipt.total)
        assertEquals("4821", receipt.cardLast4)
        val request = server.takeRequest()
        assertEquals("Bearer k", request.getHeader("Authorization"))
        assertEquals("qwen/qwen3.8-27b", JSONObject(request.body.readUtf8()).getString("model"))
    }

    @Test
    fun claudeSendsThePhotoAndReadsTheAnswer() {
        val message = JSONObject()
            .put("id", "msg_1").put("type", "message").put("role", "assistant").put("model", "claude-haiku-5-5")
            .put("content", listOf(mapOf("type" to "text", "text" to answer)))
            .put("stop_reason", "end_turn").put("stop_sequence", JSONObject.NULL)
            .put("usage", mapOf("input_tokens" to 1, "output_tokens" to 1))
        reply(message.toString())
        val receipt = AnthropicReader("k", server.url("/").toString().removeSuffix("/")).read(byteArrayOf(1, 2, 3))
        assertEquals("Shop", receipt.vendor)
        assertEquals(BigDecimal("43.26"), receipt.total)
        val request = server.takeRequest()
        assertEquals("/v1/messages", request.path)
        assertEquals("Bearer k", request.getHeader("Authorization"))
        assertEquals("claude-haiku-5-5", JSONObject(request.body.readUtf8()).getString("model"))
    }

    @Test
    fun aRefusedKeyIsReported() {
        reply("{}", 401)
        val error = assertThrows(IOException::class.java) { GroqReader("k", server.url("/chat").toString()).read(byteArrayOf(1)) }
        assertEquals("Groq rejected the API key.", error.message)
    }
}
