package com.receiptscanner.ynab.ui

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.receiptscanner.ynab.core.CloudProvider
import com.receiptscanner.ynab.core.Draft
import com.receiptscanner.ynab.core.ParsedReceipt
import com.receiptscanner.ynab.core.Matching
import com.receiptscanner.ynab.core.Pending
import com.receiptscanner.ynab.core.Plan
import com.receiptscanner.ynab.core.ReceiptParser
import com.receiptscanner.ynab.core.YnabClient
import com.receiptscanner.ynab.core.YnabData
import com.receiptscanner.ynab.data.Cache
import com.receiptscanner.ynab.data.SendWorker
import com.receiptscanner.ynab.data.TokenStore
import com.receiptscanner.ynab.data.outbox
import com.receiptscanner.ynab.data.readRows
import com.receiptscanner.ynab.data.uploadJpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

data class Form(
    val payee: String = "",
    val amount: String = "",
    val date: String = LocalDate.now().toString(),
    val accountId: String? = null,
    val categoryId: String? = null,
    val memo: String = "",
    val cardLast4: String? = null,
) {
    private val value get() = amount.trim().replace(",", "").toBigDecimalOrNull()
    val amountOk get() = value.let { it != null && it > BigDecimal.ZERO && it < BigDecimal("1000000000") }
    val dateOk get() = runCatching { !LocalDate.parse(date).isAfter(LocalDate.now()) }.getOrDefault(false)
    val complete get() = payee.isNotBlank() && amountOk && dateOk && accountId != null

    fun milliunits(): Long {
        // Receipts are spending, which YNAB records as negative.
        return -value!!.movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValueExact()
    }
}

enum class Source { SCANNER, CAMERA, LIBRARY }

/** The receipt being worked on: [jpeg] is what a cloud reader is sent. */
class Photo(val jpeg: ByteArray, val image: ImageBitmap, val source: Source)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val tokens = TokenStore(app)
    private val cache = Cache(app)
    private val outbox = outbox(app)
    private val settings = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    private fun keyStore(provider: CloudProvider) = TokenStore(getApplication(), "key-${provider.name}")

    /** The cloud reader in use; null reads on the phone only. */
    var provider by mutableStateOf(CloudProvider.entries.firstOrNull { it.name == settings.getString("provider", null) })
        private set
    var hasKey by mutableStateOf(provider?.let { keyStore(it).load() } != null)
        private set

    fun chooseProvider(chosen: CloudProvider?) {
        settings.edit().putString("provider", chosen?.name).apply()
        provider = chosen
        hasKey = chosen?.let { keyStore(it).load() } != null
    }

    fun saveKey(key: String) {
        keyStore(provider ?: return).save(key.trim())
        hasKey = true
    }

    fun removeKey() {
        keyStore(provider ?: return).clear()
        hasKey = false
    }

    var plan by mutableStateOf<Plan?>(null)
        private set
    var data by mutableStateOf(YnabData())
        private set
    var plans by mutableStateOf<List<Plan>>(emptyList())
        private set
    var form by mutableStateOf<Form?>(null)
        private set
    var photo by mutableStateOf<Photo?>(null)
        private set
    var enlarged by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
        private set
    var pending by mutableStateOf<List<Pending>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    private var suggestion: Job? = null

    init {
        cache.load()?.let { (savedPlan, savedData) ->
            plan = savedPlan
            data = savedData
        }
        viewModelScope.launch {
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(SendWorker.NAME).collect { refresh() }
        }
        if (outbox.all().any { it.error == null }) SendWorker.start(app)
        if (cache.outdated()) sync()
    }

    fun openSettings(open: Boolean) {
        message = null
        settingsOpen = open
    }

    fun updateForm(changed: Form) {
        form = changed
    }

    /** Leaves the photo and its form without sending anything. */
    fun discardReceipt() {
        suggestion?.cancel()
        message = null
        form = null
        photo = null
        enlarged = false
    }

    private fun refresh() {
        pending = outbox.all()
    }

    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                if (e is kotlin.coroutines.cancellation.CancellationException) throw e
                message = e.message ?: "Something went wrong."
            } finally {
                busy = false
            }
        }
    }

    private fun client() = YnabClient(tokens.load() ?: error("Enter your access token again."))

    fun connect(token: String) = work {
        val found = withContext(Dispatchers.IO) { YnabClient(token.trim()).plans() }
        tokens.save(token.trim())
        if (found.size == 1) load(found[0]) else plans = found
    }

    fun choose(chosen: Plan) = work { load(chosen) }

    fun sync() = work {
        load(plan ?: return@work)
        message = "Synced with YNAB."
    }

    private suspend fun load(chosen: Plan) {
        val loaded = withContext(Dispatchers.IO) { client().data(chosen.id).also { cache.save(chosen, it) } }
        plan = chosen
        data = loaded
        plans = emptyList()
    }

    fun disconnect() {
        discardReceipt()
        settingsOpen = false
        tokens.clear()
        cache.clear()
        pending.forEach { outbox.remove(it.draft.ref) }
        refresh()
        plan = null
        plans = emptyList()
        data = YnabData()
    }

    /** Takes in a new photo to preview. The original is deleted by [delete] straight away. */
    fun take(uri: Uri, source: Source, delete: () -> Unit) = work {
        try {
            photo = withContext(Dispatchers.IO) {
                val jpeg = uploadJpeg(getApplication(), uri)
                Photo(jpeg, BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).asImageBitmap(), source)
            }
        } finally {
            delete()
        }
    }

    /** Reads the previewed photo and fills in the form. */
    fun read() = work {
        val current = photo ?: return@work
        var notice: String? = null
        var lines = emptyList<String>()
        var cloud: ParsedReceipt? = null
        val chosen = provider
        val key = chosen?.let { keyStore(it).load() }
        if (chosen != null && key != null) {
            try {
                cloud = withContext(Dispatchers.IO) { chosen.create(key).read(current.jpeg) }
            } catch (e: java.io.IOException) {
                // Offline, over the limit or a bad key: the phone can still read it.
                notice = "${e.message ?: "${chosen.company} could not be reached."} Read on this phone instead."
            }
        }
        val receipt = cloud ?: run {
            val rows = withContext(Dispatchers.Default) { readRows(current.image.asAndroidBitmap()) }
            lines = rows.take(8)
            if (rows.isEmpty()) notice = "No text found. Retake the photo or fill in the form."
            ReceiptParser.parse(rows)
        }
        val payee = Matching.payee(data.payees, listOfNotNull(receipt.vendor) + lines)
        val matches = Matching.accountsForCard(data.accounts, receipt.cardLast4)
        form = Form(
            payee = payee?.name ?: receipt.vendor.orEmpty(),
            amount = receipt.total?.toPlainString().orEmpty(),
            date = (receipt.date ?: LocalDate.now()).toString(),
            // Only a single match is safe to pick for the user.
            accountId = matches.singleOrNull()?.id,
            cardLast4 = receipt.cardLast4,
        )
        message = notice
        suggestCategory()
    }

    fun editPayee(name: String) {
        form = form?.copy(payee = name, categoryId = null)
        suggestCategory()
    }

    private fun payeeNamed(name: String) = data.payees.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    private fun suggestCategory() {
        suggestion?.cancel()
        val planId = plan?.id ?: return
        val payee = payeeNamed(form?.payee.orEmpty()) ?: return
        suggestion = viewModelScope.launch {
            // Offline or rate limited just means no suggestion; the user picks one.
            val history = withContext(Dispatchers.IO) {
                runCatching { client().categoryHistory(planId, payee.id) }.getOrDefault(emptyList())
            }
            val id = Matching.category(history.filter { id -> data.categories.any { it.id == id } })
            val current = form
            if (current != null && current.categoryId == null && payeeNamed(current.payee) == payee) {
                form = current.copy(categoryId = id)
            }
        }
    }

    fun submit() {
        val f = form?.takeIf { it.complete } ?: return
        val planId = plan?.id ?: return
        val payee = payeeNamed(f.payee)
        val draft = Draft(
            ref = "rs-" + UUID.randomUUID().toString().take(8),
            planId = planId,
            accountId = f.accountId!!,
            date = f.date,
            amount = f.milliunits(),
            payeeId = payee?.id,
            payeeName = payee?.name ?: f.payee.trim().take(200),
            categoryId = f.categoryId,
            memo = f.memo,
        )
        try {
            outbox.put(Pending(draft))
        } catch (e: java.io.IOException) {
            message = e.message
            return
        }
        discardReceipt()
        refresh()
        SendWorker.start(getApplication())
    }

    fun retry(item: Pending) {
        outbox.put(item.copy(error = null))
        refresh()
        SendWorker.start(getApplication())
    }

    fun discard(item: Pending) {
        outbox.remove(item.draft.ref)
        refresh()
    }
}
