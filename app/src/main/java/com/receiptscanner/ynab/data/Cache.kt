package com.receiptscanner.ynab.data

import android.content.Context
import com.receiptscanner.ynab.core.Account
import com.receiptscanner.ynab.core.Category
import com.receiptscanner.ynab.core.Payee
import com.receiptscanner.ynab.core.Plan
import com.receiptscanner.ynab.core.YnabData
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The last sync, replaced as a whole each time so nothing can be listed twice. */
class Cache(context: Context) {
    private companion object { const val VERSION = 2 }

    private val file = File(context.filesDir, "ynab.json")

    fun save(plan: Plan, data: YnabData) {
        val json = JSONObject()
            .put("version", VERSION)
            .put("planId", plan.id)
            .put("planName", plan.name)
            .put("accounts", JSONArray(data.accounts.map { JSONObject().put("id", it.id).put("name", it.name).put("note", it.note) }))
            .put("categories", JSONArray(data.categories.map { JSONObject().put("id", it.id).put("name", it.name) }))
            .put("payees", JSONArray(data.payees.map { JSONObject().put("id", it.id).put("name", it.name) }))
        file.writeText(json.toString())
    }

    fun load(): Pair<Plan, YnabData>? = runCatching {
        val json = JSONObject(file.readText())
        fun <T> list(key: String, read: (JSONObject) -> T) =
            json.getJSONArray(key).let { a -> (0 until a.length()).map { read(a.getJSONObject(it)) } }
        Plan(json.getString("planId"), json.getString("planName")) to YnabData(
            list("accounts") { Account(it.getString("id"), it.getString("name"), it.getString("note")) },
            list("categories") { Category(it.getString("id"), it.getString("name")) },
            list("payees") { Payee(it.getString("id"), it.getString("name")) },
        )
    }.getOrNull()

    /** Saved by an older build, which also kept bank accounts. */
    fun outdated() = runCatching { JSONObject(file.readText()).optInt("version") < VERSION }.getOrDefault(false)

    fun clear() {
        file.delete()
    }
}
