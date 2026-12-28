package com.receiptscanner.ynab

import com.receiptscanner.ynab.core.Draft
import com.receiptscanner.ynab.core.Outbox
import com.receiptscanner.ynab.core.Pending
import com.receiptscanner.ynab.core.YnabClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SendingTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val client by lazy { YnabClient("secret", server.url("/v1/")) }
    private val outbox by lazy { Outbox(folder.root) }
    private val draft = Draft("rs-abc", "p", "a", "2026-12-24", -43260, null, "Shop", null, "milk")

    @After fun stop() = server.shutdown()

    private fun reply(code: Int, body: String = """{"data":{}}""") =
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test
    fun sendsAndClears() {
        reply(201)
        outbox.put(Pending(draft))
        assertFalse(outbox.flush(client))
        assertTrue(outbox.all().isEmpty())
        val request = server.takeRequest()
        assertEquals("/v1/plans/p/transactions", request.path)
        assertEquals("Bearer secret", request.getHeader("Authorization"))
        val sent = JSONObject(request.body.readUtf8()).getJSONObject("transaction")
        assertEquals(-43260L, sent.getLong("amount"))
        assertEquals("milk [rs-abc]", sent.getString("memo"))
        assertFalse(sent.has("import_id"))
    }

    @Test
    fun aRetryDoesNotSendWhatYnabAlreadyHas() {
        reply(503)
        outbox.put(Pending(draft))
        assertTrue(outbox.flush(client))
        reply(200, """{"data":{"transactions":[{"memo":"milk [rs-abc]","deleted":false}]}}""")
        assertFalse(outbox.flush(client))
        assertTrue(outbox.all().isEmpty())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aRejectionWaitsForTheUser() {
        reply(400, """{"error":{"detail":"date must not be in the future"}}""")
        outbox.put(Pending(draft))
        assertFalse(outbox.flush(client))
        assertEquals("date must not be in the future", outbox.all().single().error)
        assertFalse(outbox.flush(client))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun syncSkipsClosedHiddenAndTransferEntries() {
        reply(200, """{"data":{"accounts":[{"id":"a","name":"Visa","type":"creditCard","on_budget":true,"closed":false,"note":null},{"id":"c","name":"Bank","type":"checking","on_budget":true,"closed":false},{"id":"b","name":"Old","type":"creditCard","on_budget":true,"closed":true}]}}""")
        reply(200, """{"data":{"category_groups":[{"name":"Food","categories":[{"id":"c","name":"Groceries"},{"id":"d","name":"Gone","hidden":true}]}]}}""")
        reply(200, """{"data":{"payees":[{"id":"e","name":"Shop","transfer_account_id":null},{"id":"f","name":"Transfer : Visa","transfer_account_id":"a"}]}}""")
        val data = client.data("p")
        assertEquals(listOf("a"), data.accounts.map { it.id })
        assertEquals(listOf("Food: Groceries"), data.categories.map { it.name })
        assertEquals(listOf("Shop"), data.payees.map { it.name })
    }
}
