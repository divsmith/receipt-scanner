package com.receiptscanner.ynab.ui

import android.app.Activity
import android.content.Context
import androidx.activity.result.IntentSenderRequest
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.receiptscanner.ynab.core.CloudProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.math.BigDecimal

@Composable
private fun Page(model: MainViewModel, title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        model.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        content()
    }
}

@Composable
fun SetupScreen(model: MainViewModel) = Page(model, "Connect to YNAB") {
    var token by remember { mutableStateOf("") }
    if (model.plans.isEmpty()) {
        Text("In YNAB on the web, open Account Settings, then Developer Settings, create a personal access token and paste it here.")
        OutlinedTextField(
            token, { token = it }, Modifier.fillMaxWidth(),
            label = { Text("Personal access token") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button({ model.connect(token) }, Modifier.fillMaxWidth(), enabled = token.isNotBlank() && !model.busy) { Text("Connect") }
    } else {
        Text("Which budget should receipts go to?")
        model.plans.forEach { plan ->
            OutlinedButton({ model.choose(plan) }, Modifier.fillMaxWidth(), enabled = !model.busy) { Text(plan.name) }
        }
    }
}

private fun captureFile(context: Context) = File(context.cacheDir, "captures/receipt.jpg")

@Composable
fun HomeScreen(model: MainViewModel) = Page(model, model.plan?.name.orEmpty()) {
    val context = LocalContext.current
    fun uri() = FileProvider.getUriForFile(context, "${context.packageName}.files", captureFile(context))
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (taken) model.scan(uri()) { captureFile(context).delete() }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { chosen ->
        if (chosen != null) model.scan(chosen) {}
    }

    // Google's scanner has its own camera screen; it finds the receipt's edges and straightens it.
    val scanner = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val page = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages?.firstOrNull()?.imageUri
        if (page != null) model.scan(page) { if (page.scheme == "file") File(page.path!!).delete() }
    }
    fun openScanner() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(1)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(context as Activity)
            .addOnSuccessListener { scanner.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { model.message = "The document scanner is unavailable: ${it.message}" }
    }

    Button({ openScanner() }, Modifier.fillMaxWidth(), enabled = !model.busy) { Text("Scan receipt (auto-crop)") }
    OutlinedButton(
        {
            captureFile(context).parentFile?.mkdirs()
            camera.launch(uri())
        },
        Modifier.fillMaxWidth(), enabled = !model.busy,
    ) { Text("Take receipt photo") }
    OutlinedButton(
        { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        Modifier.fillMaxWidth(), enabled = !model.busy,
    ) { Text("Choose an existing photo") }
    TextButton({ model.form = Form() }, enabled = !model.busy) { Text("Enter without a photo") }

    ReaderChoice(model)

    if (model.pending.isNotEmpty()) Text("Not in YNAB yet", style = MaterialTheme.typography.titleMedium)
    model.pending.forEach { item ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                val value = BigDecimal.valueOf(item.draft.amount, 3).abs().setScale(2, java.math.RoundingMode.HALF_UP)
                Text("${item.draft.payeeName}  $value  ${item.draft.date}")
                Text(item.error ?: "Waiting to send")
                if (item.error != null) {
                    Row {
                        TextButton({ model.retry(item) }) { Text("Retry") }
                        TextButton({ model.discard(item) }) { Text("Discard") }
                    }
                }
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ model.sync() }, enabled = !model.busy) { Text("Sync from YNAB") }
        var confirm by remember { mutableStateOf(false) }
        TextButton({ if (confirm) model.disconnect() else confirm = true }) {
            Text(if (confirm) "Tap again: disconnect and drop unsent" else "Disconnect")
        }
    }
}

@Composable
private fun ReaderChoice(model: MainViewModel) {
    val provider = model.provider
    Dropdown(
        "Read receipts with",
        listOf<Pair<String?, String>>(null to "This phone only") + CloudProvider.entries.map { it.name to it.label },
        provider?.name,
    ) { name -> model.chooseProvider(CloudProvider.entries.firstOrNull { it.name == name }) }
    if (provider == null) return
    Text(
        "Receipt photos are sent to ${provider.company}. Without a connection they are read on this phone.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (model.hasKey) {
        TextButton({ model.removeKey() }) { Text("Remove ${provider.company} API key") }
    } else {
        var key by remember(provider) { mutableStateOf("") }
        OutlinedTextField(
            key, { key = it }, Modifier.fillMaxWidth(),
            label = { Text("${provider.company} API key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button({ model.saveKey(key) }, Modifier.fillMaxWidth(), enabled = key.isNotBlank()) { Text("Save key") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dropdown(label: String, options: List<Pair<String?, String>>, selected: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            options.firstOrNull { it.first == selected }?.second.orEmpty(), {},
            Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
            readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        ExposedDropdownMenu(open, { open = false }) {
            options.forEach { (id, name) ->
                DropdownMenuItem({ Text(name) }, {
                    onSelect(id)
                    open = false
                })
            }
        }
    }
}

@Composable
fun ReviewScreen(model: MainViewModel) = Page(model, "Review transaction") {
    val form = model.form ?: return@Page

    OutlinedTextField(form.payee, model::editPayee, Modifier.fillMaxWidth(), label = { Text("Vendor / payee") }, singleLine = true)
    val typed = form.payee.trim()
    if (typed.length >= 2 && model.data.payees.none { it.name.equals(typed, ignoreCase = true) }) {
        model.data.payees.filter { it.name.contains(typed, ignoreCase = true) }.take(3).forEach {
            TextButton({ model.editPayee(it.name) }) { Text("Use “${it.name}”") }
        }
    }

    OutlinedTextField(
        form.amount, { model.form = form.copy(amount = it) }, Modifier.fillMaxWidth(),
        label = { Text("Total") }, singleLine = true, isError = form.amount.isNotEmpty() && !form.amountOk,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(form.refund, { model.form = form.copy(refund = it) })
        Text("This is a refund")
    }
    OutlinedTextField(
        form.date, { model.form = form.copy(date = it) }, Modifier.fillMaxWidth(),
        label = { Text("Date (YYYY-MM-DD)") }, singleLine = true, isError = !form.dateOk,
    )

    Dropdown("Card / account", model.data.accounts.map { it.id to it.name }, form.accountId) {
        model.form = form.copy(accountId = it)
    }
    form.cardLast4?.let { last4 ->
        val matched = model.data.accounts.any { it.id == form.accountId && last4 in it.note }
        Text(
            if (matched) "Matched card ending $last4." else "Card ending $last4: choose the account.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Dropdown(
        "Category",
        listOf<Pair<String?, String>>(null to "Uncategorized") + model.data.categories.map { it.id to it.name },
        form.categoryId,
    ) { model.form = form.copy(categoryId = it) }
    OutlinedTextField(form.memo, { model.form = form.copy(memo = it) }, Modifier.fillMaxWidth(), label = { Text("Memo (optional)") })

    Button({ model.submit() }, Modifier.fillMaxWidth(), enabled = form.complete && !model.busy) { Text("Submit to YNAB") }
    TextButton({ model.form = null }) { Text("Cancel") }
}
