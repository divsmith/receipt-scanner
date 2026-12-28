package com.receiptscanner.ynab.core

object Matching {
    /**
     * Accounts whose name carries these four digits as a number of their own; failing that,
     * accounts whose note does.
     */
    fun accountsForCard(accounts: List<Account>, last4: String?): List<Account> {
        if (last4 == null) return emptyList()
        val whole = Regex("""(?<!\d)${Regex.escape(last4)}(?!\d)""")
        return accounts.filter { whole.containsMatchIn(it.name) }
            .ifEmpty { accounts.filter { whole.containsMatchIn(it.note) } }
    }

    private fun words(s: String): List<String> =
        s.lowercase().replace("'", "").replace("’", "")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { word -> word.isNotEmpty() && word.any { it.isLetter() } }

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val swap = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(swap, previous[j] + 1, current[j - 1] + 1)
            }
            previous = current
        }
        return previous[b.length]
    }

    /** 0 to 1: how likely [text], a line from a receipt, names [payee]. */
    private fun score(text: String, payee: String): Double {
        val t = words(text)
        val p = words(payee)
        if (t.isEmpty() || p.isEmpty()) return 0.0
        val a = t.joinToString("")
        val b = p.joinToString("")
        if (a == b) return 1.0
        // "TARGET STORE" names Target; "SHELL" inside "SHELLYS" does not.
        if (b.length >= 3 && t.windowed(p.size).any { it == p }) return 0.9
        return 1.0 - distance(a, b).toDouble() / maxOf(a.length, b.length)
    }

    /** The payee named near the top of the receipt, if any is a close enough match. */
    fun payee(payees: List<Payee>, lines: List<String>): Payee? =
        lines.flatMap { line -> payees.map { it to score(line, it.name) } }
            .filter { it.second >= 0.75 }
            .maxWithOrNull(compareBy<Pair<Payee, Double>> { it.second }.thenBy { it.first.name.length })
            ?.first

    /** The most used of a payee's recent categories; [history] is newest first. */
    fun category(history: List<String>): String? =
        history.take(10).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
}
