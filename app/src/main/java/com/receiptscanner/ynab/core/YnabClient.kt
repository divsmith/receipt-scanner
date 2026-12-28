package com.receiptscanner.ynab.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class YnabException(val code: Int, message: String) : IOException(message) {
    /** Worth trying again later: rate limit or a server fault. */
    val temporary get() = code == 429 || code >= 500
}

/** Blocking calls to the YNAB API; run them off the main thread. */
class YnabClient(
    private val token: String,
    private val base: HttpUrl = "https://api.ynab.com/v1/".toHttpUrl(),
) {
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    private fun url(path: String) = base.newBuilder().addPathSegments(path).build()

    private fun call(url: HttpUrl, body: JSONObject? = null): JSONObject {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
        if (body != null) request.post(body.toString().toRequestBody("application/json".toMediaType()))
        http.newCall(request.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(text).getJSONObject("error").getString("detail") }.getOrNull()
                val message = when (response.code) {
                    401 -> "YNAB rejected the access token."
                    429 -> "YNAB's hourly request limit was reached."
                    else -> detail ?: "YNAB returned error ${response.code}."
                }
                throw YnabException(response.code, message)
            }
            return try {
                JSONObject(text).getJSONObject("data")
            } catch (e: org.json.JSONException) {
                throw IOException("YNAB sent an unreadable response.", e)
            }
        }
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.text(key: String) = if (isNull(key)) "" else getString(key)
    private fun JSONObject.live() = !optBoolean("deleted") && !optBoolean("closed") && !optBoolean("hidden")

    fun plans(): List<Plan> =
        call(url("plans")).getJSONArray("plans").objects().map { Plan(it.getString("id"), it.getString("name")) }

    fun data(planId: String): YnabData {
        val accounts = call(url("plans/$planId/accounts")).getJSONArray("accounts").objects()
            .filter { it.live() && it.optBoolean("on_budget") && it.text("type") == "creditCard" }
            .map { Account(it.getString("id"), it.getString("name"), it.text("note")) }
        val categories = call(url("plans/$planId/categories")).getJSONArray("category_groups").objects()
            .filter { it.live() }
            .flatMap { group ->
                group.getJSONArray("categories").objects().filter { it.live() }
                    .map { Category(it.getString("id"), "${group.getString("name")}: ${it.getString("name")}") }
            }
        val payees = call(url("plans/$planId/payees")).getJSONArray("payees").objects()
            // Transfer payees move money between accounts; a receipt is never one.
            .filter { it.live() && it.isNull("transfer_account_id") }
            .map { Payee(it.getString("id"), it.getString("name")) }
        return YnabData(accounts, categories, payees)
    }

    /** Category ids used with a payee, newest first. */
    fun categoryHistory(planId: String, payeeId: String): List<String> =
        call(url("plans/$planId/payees/$payeeId/transactions")).getJSONArray("transactions").objects()
            .filter { it.live() && !it.isNull("category_id") && it.text("category_name") != "Split" }
            .sortedByDescending { it.getString("date") }
            .map { it.getString("category_id") }

    fun exists(draft: Draft): Boolean {
        val url = url("plans/${draft.planId}/accounts/${draft.accountId}/transactions")
            .newBuilder().addQueryParameter("since_date", draft.date).build()
        return call(url).getJSONArray("transactions").objects()
            .any { !it.optBoolean("deleted") && it.text("memo").contains("[${draft.ref}]") }
    }

    fun create(draft: Draft) {
        // No import_id: YNAB can then match this entry with the bank's copy when it is imported.
        val transaction = JSONObject()
            .put("account_id", draft.accountId)
            .put("date", draft.date)
            .put("amount", draft.amount)
            .put("payee_id", draft.payeeId ?: JSONObject.NULL)
            .put("payee_name", draft.payeeName)
            .put("category_id", draft.categoryId ?: JSONObject.NULL)
            .put("memo", draft.sentMemo)
            .put("cleared", "uncleared")
            .put("approved", true)
        call(url("plans/${draft.planId}/transactions"), JSONObject().put("transaction", transaction))
    }
}
