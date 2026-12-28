package com.receiptscanner.ynab.core

data class Plan(val id: String, val name: String)
data class Account(val id: String, val name: String, val note: String)
data class Category(val id: String, val name: String)
data class Payee(val id: String, val name: String)

data class YnabData(
    val accounts: List<Account> = emptyList(),
    val categories: List<Category> = emptyList(),
    val payees: List<Payee> = emptyList(),
)

/** A transaction waiting to be sent. [amount] is in milliunits, negative for spending. */
data class Draft(
    val ref: String,
    val planId: String,
    val accountId: String,
    val date: String,
    val amount: Long,
    val payeeId: String?,
    val payeeName: String,
    val categoryId: String?,
    val memo: String,
) {
    /** The memo as sent: the reference lets a retry recognise a transaction that already arrived. */
    val sentMemo: String
        get() = listOf(memo.trim().take(500 - ref.length - 4), "[$ref]").filter { it.isNotEmpty() }.joinToString(" ")
}
