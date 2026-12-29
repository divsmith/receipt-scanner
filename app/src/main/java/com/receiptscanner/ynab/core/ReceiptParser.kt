package com.receiptscanner.ynab.core

import java.math.BigDecimal
import java.time.LocalDate

/** One piece of recognised text and where it sits on the photo. */
data class TextBox(val text: String, val left: Int, val top: Int, val bottom: Int)

data class ParsedReceipt(
    val vendor: String?,
    val total: BigDecimal?,
    val cardLast4: String?,
    val date: LocalDate?,
)

object ReceiptParser {
    private val amount = Regex("""(?<![\d.,])(\d{1,3}(?:,\d{3})+|\d+)\s?\.\s?(\d{2})(?![\d%:]|[.,]\d)""")
    private val strongTotal = Regex("""grand\s*total|amount\s*due|balance\s*due|total\s*due""", RegexOption.IGNORE_CASE)
    private val plainTotal = Regex("""\btotal\b""", RegexOption.IGNORE_CASE)
    private val notTotal = Regex("""sub\s*-?\s*total|total\s*(tax|savings|saved|discounts?|items?)|(tax|savings)\s*total""", RegexOption.IGNORE_CASE)
    private val notPurchase = Regex("""cash|change|tender|savings|saved|balance|limit|points""", RegexOption.IGNORE_CASE)


    private val cardPatterns = listOf(
        // Masked numbers: ************1234, XXXX-1234, •••• 1234. A long mask wins over a short one, which
        // may be a cashier or merchant number. Text recognition can read an X in a long mask as 0 or O.
        Regex("""(?:[*•●]|[xX]{2})[*•●xX#0O.\-\s]{2,}(\d{4})(?!\d)"""),
        Regex("""(?:[*•●]|[xX]{2}|#{2}|\.{3})[*•●xX#.\-\s]*(\d{4})(?!\d)"""),
        Regex("""(?:ending(?:\s+in)?|last\s*4(?:\s+digits)?)\s*[:#]?\s*(\d{4})(?!\d)""", RegexOption.IGNORE_CASE),
        Regex("""(?:visa|mastercard|master card|amex|american express|discover|debit|credit|card|acct|account)\b[^\d]{0,12}(\d{4})\s*$""", RegexOption.IGNORE_CASE),
    )

    private val isoDate = Regex("""\b(20\d{2})-(\d{1,2})-(\d{1,2})\b""")
    // Text recognition sometimes puts a space inside a date, as in "12/24/2 026".
    private val usDate = Regex("""\b(\d{1,2})\s?[/\-]\s?(\d{1,2})\s?[/\-]\s?(2\s?0\s?\d\s?\d|\d{2})\b""")

    // 03-Mar-2025, 3 March 2025
    private val namedDate = Regex("""\b(\d{1,2})[\s\-](jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[\s\-,]+(20\d{2})\b""", RegexOption.IGNORE_CASE)
    // 02 14 2025: the slashes were not recognised.
    private val spacedDate = Regex("""\b(0\d|1[0-2]) ([0-3]\d) (20\d{2})\b""")
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private val notVendor = Regex(
        """welcome|receipt|reprint|chance|survey|feedback|\bwin\b|\bvisit\b|thank|invoice|order|store\s*#|cashier|register|www\.|\.com|\btel\b|phone|""" +
            """\d{3}[)\-.\s]\s*\d{3}[\-.\s]\d{4}|\b(street|st\.|ave|avenue|blvd|road|rd\.|suite|hwy|drive|dr\.)\b|\b[A-Z]{2}\s+\d{5}\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Joins boxes that share a printed line, so a label and its price end up together. */
    fun rows(boxes: List<TextBox>): List<String> {
        val rows = mutableListOf<MutableList<TextBox>>()
        for (box in boxes.sortedBy { it.top + it.bottom }) {
            val first = rows.lastOrNull()?.first()
            val centre = (box.top + box.bottom) / 2
            if (first != null && centre >= first.top && centre <= first.bottom) rows.last().add(box)
            else rows.add(mutableListOf(box))
        }
        return rows.map { row -> row.sortedBy { it.left }.joinToString(" ") { it.text } }
    }

    fun parse(rows: List<String>, today: LocalDate = LocalDate.now()) =
        ParsedReceipt(vendor(rows), total(rows), cardLast4(rows), date(rows, today))

    private fun amounts(row: String): List<BigDecimal> =
        amount.findAll(row).map { BigDecimal(it.groupValues[1].replace(",", "") + "." + it.groupValues[2]) }.toList()

    fun total(rows: List<String>): BigDecimal? {
        fun labelled(label: Regex): BigDecimal? {
            for (i in rows.indices.reversed()) {
                if (!label.containsMatchIn(rows[i]) || notTotal.containsMatchIn(rows[i])) continue
                val found = amounts(rows[i]).lastOrNull()
                    // The price is sometimes printed on the line below its label.
                    ?: rows.getOrNull(i + 1)?.takeIf { next -> next.none { it.isLetter() } }?.let { amounts(it).lastOrNull() }
                if (found != null) return found
            }
            return null
        }
        return labelled(strongTotal)
            ?: labelled(plainTotal)
            ?: rows.filterNot { notPurchase.containsMatchIn(it) }.flatMap { amounts(it) }.maxOrNull()
    }

    fun cardLast4(rows: List<String>): String? =
        cardPatterns.firstNotNullOfOrNull { pattern ->
            rows.firstNotNullOfOrNull { pattern.find(it)?.groupValues?.get(1) }
        }

    fun date(rows: List<String>, today: LocalDate): LocalDate? {
        fun build(y: Int, m: Int, d: Int) = runCatching { LocalDate.of(y, m, d) }.getOrNull()
            // YNAB rejects future dates, and a very old one is almost certainly a misread.
            ?.takeIf { !it.isAfter(today) && it.isAfter(today.minusYears(2)) }

        return rows.firstNotNullOfOrNull { row ->
            namedDate.find(row)?.destructured?.let { (d, m, y) -> build(y.toInt(), months.indexOf(m.lowercase()) + 1, d.toInt()) }
                ?: spacedDate.find(row)?.destructured?.let { (m, d, y) -> build(y.toInt(), m.toInt(), d.toInt()) }
                ?: isoDate.find(row)?.destructured?.let { (y, m, d) -> build(y.toInt(), m.toInt(), d.toInt()) }
                ?: usDate.find(row)?.destructured?.let { (m, d, spacedYear) ->
                    val y = spacedYear.filterNot { it.isWhitespace() }
                    build(if (y.length == 2) 2000 + y.toInt() else y.toInt(), m.toInt(), d.toInt())
                }
        }
    }

    fun vendor(rows: List<String>): String? =
        rows.take(8).firstOrNull { row ->
            row.count { it.isLetter() } >= 3 &&
                row.count { it.isLetter() } > row.count { it.isDigit() } &&
                !notVendor.containsMatchIn(row) &&
                amounts(row).isEmpty()
        }?.trim(' ', '*', '-', '=', '#')
}
