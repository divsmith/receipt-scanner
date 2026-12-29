package com.receiptscanner.ynab

import com.receiptscanner.ynab.core.ReceiptParser
import com.receiptscanner.ynab.core.TextBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class ReceiptParserTest {
    private val today = LocalDate.of(2026, 12, 27)

    @Test
    fun readsATypicalReceipt() {
        val r = ReceiptParser.parse(
            listOf(
                "TRADER JOE'S", "123 Main Street", "(555) 123-4567", "12/24/2026 14:02",
                "BANANAS 1.99", "SUBTOTAL 41.20", "TAX 2.06", "TOTAL $43.26",
                "VISA ************4821", "CASH BACK 0.00",
            ),
            today,
        )
        assertEquals("TRADER JOE'S", r.vendor)
        assertEquals(BigDecimal("43.26"), r.total)
        assertEquals("4821", r.cardLast4)
        assertEquals(LocalDate.of(2026, 12, 24), r.date)
    }

    @Test
    fun totalIgnoresSubtotalSavingsAndCash() {
        assertEquals(BigDecimal("1204.50"), ReceiptParser.total(listOf("Subtotal 1,100.00", "Total 1,204.50", "Total Savings 9.00", "Cash 1,300.00")))
        assertEquals(BigDecimal("18.00"), ReceiptParser.total(listOf("Food 15.00", "Amount Due", "18.00")))
        assertEquals(BigDecimal("7.25"), ReceiptParser.total(listOf("Latte 7.25", "Cash 20.00", "Change 12.75").take(2)))
        assertNull(ReceiptParser.total(listOf("no prices here", "tax 8.25%")))
    }

    @Test
    fun cardNumberNeedsAMaskOrLabel() {
        assertEquals("0042", ReceiptParser.cardLast4(listOf("XXXXXXXXXXXX0042")))
        assertEquals("9911", ReceiptParser.cardLast4(listOf("Card ending in 9911")))
        assertEquals("3005", ReceiptParser.cardLast4(listOf("AMEX 3005")))
        assertNull(ReceiptParser.cardLast4(listOf("Order 5512", "12/24/2026")))
    }

    @Test
    fun futureDatesAreDropped() {
        assertNull(ReceiptParser.date(listOf("01/15/2027"), today))
        assertEquals(LocalDate.of(2026, 3, 5), ReceiptParser.date(listOf("3/5/26"), today))
    }

    @Test
    fun dateSurvivesAStraySpace() {
        assertEquals(LocalDate.of(2026, 12, 24), ReceiptParser.date(listOf("12/24/2 026 14:02"), today))
    }

    @Test
    fun rowsJoinALabelWithItsPrice() {
        val rows = ReceiptParser.rows(
            listOf(TextBox("9.99", 300, 102, 122), TextBox("TOTAL", 10, 100, 120), TextBox("SHOP", 10, 10, 40)),
        )
        assertEquals(listOf("SHOP", "TOTAL 9.99"), rows)
    }

    @Test
    fun readsDatesWithMonthNamesOrLostSlashes() {
        assertEquals(LocalDate.of(2026, 3, 3), ReceiptParser.date(listOf("03-Mar-2026 1:23P"), today))
        assertEquals(LocalDate.of(2026, 2, 14), ReceiptParser.date(listOf("02 14 2026 10.45:12"), today))
    }

    @Test
    fun aTimeIsNotAnAmount() {
        assertNull(ReceiptParser.total(listOf("02/14/2026 10.45:12")))
    }

    @Test
    fun aLongMaskBeatsAShortOne() {
        assertEquals("4821", ReceiptParser.cardLast4(listOf("XXX5555 Drawer: 1", "XXXXXXXXXXXX4821")))
        assertEquals("4821", ReceiptParser.cardLast4(listOf("Card Number: XX0X4821")))
    }

    @Test
    fun bannersAreNotTheStoreName() {
        assertEquals("CORNER DINER", ReceiptParser.vendor(listOf("REPRINT", "For a chance to win", "CORNER DINER")))
    }
}
