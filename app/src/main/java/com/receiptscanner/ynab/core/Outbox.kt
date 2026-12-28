package com.receiptscanner.ynab.core

import org.json.JSONObject
import java.io.File
import java.io.IOException

/** [attempted] means a send started, so YNAB may already have it. [error] means it needs the user. */
data class Pending(val draft: Draft, val attempted: Boolean = false, val error: String? = null)

/** Unsent transactions, one file each, so they survive the app closing. */
class Outbox(private val dir: File) {
    fun all(): List<Pending> =
        dir.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.lastModified() }
            .mapNotNull { runCatching { read(JSONObject(it.readText())) }.getOrNull() }

    fun put(item: Pending) {
        dir.mkdirs()
        val temp = File(dir, "${item.draft.ref}.tmp")
        temp.writeText(write(item).toString())
        if (!temp.renameTo(File(dir, "${item.draft.ref}.json"))) throw IOException("Could not save the transaction.")
    }

    fun remove(ref: String) {
        File(dir, "$ref.json").delete()
    }

    /** Sends everything that can be sent. Returns true if something should be tried again later. */
    fun flush(client: YnabClient): Boolean {
        var again = false
        for (item in all().filter { it.error == null }) {
            val draft = item.draft
            try {
                if (!item.attempted || !client.exists(draft)) {
                    put(item.copy(attempted = true))
                    client.create(draft)
                }
                remove(draft.ref)
            } catch (e: YnabException) {
                if (e.temporary) again = true else put(item.copy(attempted = true, error = e.message))
            } catch (e: IOException) {
                again = true
            }
        }
        return again
    }

    private fun write(p: Pending) = with(p.draft) {
        JSONObject()
            .put("ref", ref).put("planId", planId).put("accountId", accountId).put("date", date)
            .put("amount", amount).put("payeeId", payeeId).put("payeeName", payeeName)
            .put("categoryId", categoryId).put("memo", memo)
            .put("attempted", p.attempted).put("error", p.error)
    }

    private fun read(j: JSONObject): Pending {
        fun optional(key: String) = if (j.isNull(key)) null else j.getString(key)
        return Pending(
            Draft(
                j.getString("ref"), j.getString("planId"), j.getString("accountId"), j.getString("date"),
                j.getLong("amount"), optional("payeeId"), j.getString("payeeName"), optional("categoryId"),
                j.getString("memo"),
            ),
            j.getBoolean("attempted"),
            optional("error"),
        )
    }
}
