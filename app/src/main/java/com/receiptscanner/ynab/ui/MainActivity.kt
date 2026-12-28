package com.receiptscanner.ynab.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize()) {
                    // Held here so a result still arrives whichever screen asked for it.
                    val capture = rememberCapture(model)
                    Box(Modifier.safeDrawingPadding().imePadding()) {
                        val photo = model.photo
                        when {
                            model.plan == null -> SetupScreen(model)
                            model.settingsOpen -> {
                                BackHandler { model.openSettings(false) }
                                SettingsScreen(model)
                            }
                            photo != null && model.enlarged -> {
                                BackHandler { model.enlarged = false }
                                PhotoViewer(photo) { model.enlarged = false }
                            }
                            photo != null -> {
                                // A read in progress can't be stopped, so stay until it ends.
                                BackHandler { if (!model.busy) model.discardReceipt() }
                                if (model.form == null) PreviewScreen(model, photo, capture)
                                else ReviewScreen(model, photo)
                            }
                            else -> HomeScreen(model, capture)
                        }
                    }
                }
            }
        }
    }
}
