package com.receiptscanner.ynab.core

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * A cloud model that reads a receipt photo. To add a provider, implement this and list it
 * in [CloudProvider]. Calls block, and throw [IOException] when the photo could not be read.
 */
fun interface ReceiptReader {
    fun read(jpeg: ByteArray): ParsedReceipt
}

enum class CloudProvider(
    val label: String,
    val company: String,
    val create: (apiKey: String) -> ReceiptReader,
) {
    GROQ("Groq (qwen3.8-27b)", "Groq", { GroqReader(it) }),
    ANTHROPIC("Claude (Haiku 5.5)", "Anthropic", { AnthropicReader(it) }),
}

/** The question every provider is asked, and how its answer is checked. */
object ReceiptAnswer {
    const val PROMPT = "This is a photo of a store receipt. Reply with only a JSON object with keys: " +
        "\"vendor\" (store name), \"total\" (final amount charged including any handwritten tip, a number), " +
        "\"card_last4\" (string of the last 4 digits of the payment card, taken only from a masked card or " +
        "account number such as XXXX1234 or ACCOUNT #1234, never from transaction, approval, sequence, " +
        "reference, TC or AID numbers; null if paid in cash), \"date\" (YYYY-MM-DD). " +
        "Use null for anything you cannot read; do not guess."

    /** Anything implausible is dropped, so the form shows a blank rather than a wrong value. */
    fun parse(answer: String, today: LocalDate = LocalDate.now()): ParsedReceipt {
        val json = try {
            JSONObject(answer.substring(answer.indexOf('{').coerceAtLeast(0)))
        } catch (e: JSONException) {
            throw IOException("The answer was not readable.", e)
        }
        fun text(key: String) =
            if (json.isNull(key)) null else json.get(key).toString().trim().takeIf { it.isNotEmpty() && it != "null" }

        val total = text("total")?.replace(",", "")?.removePrefix("$")?.toBigDecimalOrNull()
            ?.takeIf { it > BigDecimal.ZERO && it < BigDecimal("1000000") }
            ?.setScale(2, RoundingMode.HALF_UP)
        val date = text("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?.takeIf { !it.isAfter(today) && it.isAfter(today.minusYears(2)) }
        return ParsedReceipt(
            vendor = text("vendor")?.take(200),
            total = total,
            cardLast4 = text("card_last4")?.takeIf { it.matches(Regex("[0-9]{4}")) },
            date = date,
        )
    }
}
