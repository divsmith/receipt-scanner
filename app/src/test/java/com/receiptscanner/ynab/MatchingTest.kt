package com.receiptscanner.ynab

import com.receiptscanner.ynab.core.Account
import com.receiptscanner.ynab.core.Matching
import com.receiptscanner.ynab.core.Payee
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatchingTest {
    @Test
    fun cardMustBeAWholeNumberInTheNote() {
        val accounts = listOf(Account("a", "Visa", "cards 4821, 1111"), Account("b", "Loan", "ref 948210"))
        assertEquals(listOf("a"), Matching.accountsForCard(accounts, "4821").map { it.id })
        assertEquals(emptyList<Account>(), Matching.accountsForCard(accounts, null))
    }

    @Test
    fun cardInTheAccountNameWinsOverTheNote() {
        val accounts = listOf(Account("a", "Visa 4821", ""), Account("b", "Amex", "old card 4821"), Account("c", "Card 94821", ""))
        assertEquals(listOf("a"), Matching.accountsForCard(accounts, "4821").map { it.id })
    }

    @Test
    fun payeeToleratesExtraWordsAndMisreads() {
        val payees = listOf(Payee("1", "Trader Joe's"), Payee("2", "Target"), Payee("3", "Shell"))
        assertEquals("1", Matching.payee(payees, listOf("TRADER JOES #552"))?.id)
        assertEquals("2", Matching.payee(payees, listOf("TARGFT"))?.id)
        assertEquals("2", Matching.payee(payees, listOf("Target Store T-1234"))?.id)
        assertNull(Matching.payee(payees, listOf("Shellys Diner")))
    }

    @Test
    fun categoryIsTheMostUsedRecently() {
        assertEquals("food", Matching.category(listOf("home", "food", "food")))
        assertNull(Matching.category(emptyList()))
    }
}
