package com.receiptscanner.ynab.ui

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import com.receiptscanner.ynab.core.Matching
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

/** Opens the scanner, camera or photo library and hands the result to the model. */
class Capture(val open: (Source) -> Unit)

@Composable
fun rememberCapture(model: MainViewModel): Capture {
    val context = LocalContext.current
    fun uri() = FileProvider.getUriForFile(context, "${context.packageName}.files", captureFile(context))
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (taken) model.take(uri(), Source.CAMERA) { captureFile(context).delete() }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { chosen ->
        if (chosen != null) model.take(chosen, Source.LIBRARY) {}
    }

    // Google's scanner has its own camera screen; it finds the receipt's edges and straightens it.
    val scanner = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val page = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages?.firstOrNull()?.imageUri
        if (page != null) model.take(page, Source.SCANNER) { if (page.scheme == "file") File(page.path!!).delete() }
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

    return Capture { source ->
        when (source) {
            Source.SCANNER -> openScanner()
            Source.CAMERA -> {
                captureFile(context).parentFile?.mkdirs()
                camera.launch(uri())
            }
            Source.LIBRARY -> picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}

@Composable
fun HomeScreen(model: MainViewModel, capture: Capture) = Box(Modifier.fillMaxSize().padding(16.dp)) {
    Column(Modifier.align(Alignment.TopCenter).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(model.plan?.name.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            IconButton({ model.openSettings(true) }) { Icon(Icons.Filled.Settings, "Settings") }
        }
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        model.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }

    Column(Modifier.align(Alignment.Center).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val size = Modifier.fillMaxWidth().height(56.dp)
        Button({ capture.open(Source.SCANNER) }, size, enabled = !model.busy) { Text("Scan receipt (auto-crop)") }
        OutlinedButton({ capture.open(Source.CAMERA) }, size, enabled = !model.busy) { Text("Take receipt photo") }
        OutlinedButton({ capture.open(Source.LIBRARY) }, size, enabled = !model.busy) { Text("Choose an existing photo") }
    }

    if (model.pending.isNotEmpty()) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Not in YNAB yet", style = MaterialTheme.typography.titleMedium)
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
        }
    }
}

@Composable
private fun TopBar(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(title, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
fun SettingsScreen(model: MainViewModel) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    TopBar("Settings") { model.openSettings(false) }
    if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    model.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

    Text("Receipt reading", style = MaterialTheme.typography.titleMedium)
    ReaderChoice(model)

    HorizontalDivider()
    Text("YNAB", style = MaterialTheme.typography.titleMedium)
    Text("Budget: ${model.plan?.name.orEmpty()}")
    OutlinedButton({ model.sync() }, Modifier.fillMaxWidth(), enabled = !model.busy) { Text("Sync from YNAB") }
    var confirm by remember { mutableStateOf(false) }
    TextButton({ if (confirm) model.disconnect() else confirm = true }, enabled = !model.busy) {
        Text(if (confirm) "Tap again: disconnect and drop unsent" else "Disconnect YNAB")
    }
}

@Composable
fun PreviewScreen(model: MainViewModel, photo: Photo, capture: Capture) = Column(
    Modifier.fillMaxSize().padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    model.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    Image(photo.image, "Receipt photo", Modifier.weight(1f).fillMaxWidth(), contentScale = ContentScale.Fit)
    Button({ model.read() }, Modifier.fillMaxWidth().height(56.dp), enabled = !model.busy) { Text("Submit") }
    OutlinedButton({ capture.open(photo.source) }, Modifier.fillMaxWidth().height(56.dp), enabled = !model.busy) { Text("Retry") }
}

/** The photo full screen; pinch to zoom and drag to move around it. */
@Composable
fun PhotoViewer(photo: Photo, onBack: () -> Unit) = Box(Modifier.fillMaxSize()) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Image(
        photo.image, "Receipt photo",
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, change, _ ->
                    zoom = (zoom * change).coerceIn(1f, 5f)
                    val x = size.width * (zoom - 1) / 2
                    val y = size.height * (zoom - 1) / 2
                    offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
                }
            }
            .graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = offset.x, translationY = offset.y),
        contentScale = ContentScale.Fit,
    )
    FilledTonalIconButton(onBack, Modifier.align(Alignment.TopStart).padding(8.dp)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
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
fun ReviewScreen(model: MainViewModel, photo: Photo) = Page(model, "Review transaction") {
    val form = model.form ?: return@Page

    Image(
        photo.image, "Receipt photo, tap to enlarge",
        Modifier.fillMaxWidth().height(240.dp).clickable { model.enlarged = true },
        contentScale = ContentScale.Fit,
    )

    OutlinedTextField(form.payee, model::editPayee, Modifier.fillMaxWidth(), label = { Text("Vendor / payee") }, singleLine = true)
    val typed = form.payee.trim()
    if (typed.length >= 2 && model.data.payees.none { it.name.equals(typed, ignoreCase = true) }) {
        model.data.payees.filter { it.name.contains(typed, ignoreCase = true) }.take(3).forEach {
            TextButton({ model.editPayee(it.name) }) { Text("Use “${it.name}”") }
        }
    }

    OutlinedTextField(
        form.amount, { model.updateForm(form.copy(amount = it)) }, Modifier.fillMaxWidth(),
        label = { Text("Total") }, singleLine = true, isError = form.amount.isNotEmpty() && !form.amountOk,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
    OutlinedTextField(
        form.date, { model.updateForm(form.copy(date = it)) }, Modifier.fillMaxWidth(),
        label = { Text("Date (YYYY-MM-DD)") }, singleLine = true, isError = !form.dateOk,
    )

    Dropdown("Card / account", model.data.accounts.map { it.id to it.name }, form.accountId) {
        model.updateForm(form.copy(accountId = it))
    }
    form.cardLast4?.let { last4 ->
        val matched = Matching.accountsForCard(model.data.accounts, last4).any { it.id == form.accountId }
        Text(
            if (matched) "Matched card ending $last4." else "Card ending $last4: choose the account.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Dropdown(
        "Category",
        listOf<Pair<String?, String>>(null to "Uncategorized") + model.data.categories.map { it.id to it.name },
        form.categoryId,
    ) { model.updateForm(form.copy(categoryId = it)) }
    OutlinedTextField(form.memo, { model.updateForm(form.copy(memo = it)) }, Modifier.fillMaxWidth(), label = { Text("Memo (optional)") })

    Button({ model.submit() }, Modifier.fillMaxWidth(), enabled = form.complete && !model.busy) { Text("Submit to YNAB") }
    TextButton({ model.discardReceipt() }, enabled = !model.busy) { Text("Cancel") }
}
