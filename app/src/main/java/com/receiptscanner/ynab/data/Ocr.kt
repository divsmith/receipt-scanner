package com.receiptscanner.ynab.data

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.receiptscanner.ynab.core.ReceiptParser
import com.receiptscanner.ynab.core.TextBox
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Reads the printed lines of a receipt photo, entirely on the phone. */
suspend fun readRows(context: Context, photo: Uri): List<String> {
    val image = InputImage.fromFilePath(context, photo)
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        val text = suspendCoroutine { done ->
            recognizer.process(image)
                .addOnSuccessListener { done.resume(it) }
                .addOnFailureListener { done.resumeWithException(it) }
        }
        val boxes = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            line.boundingBox?.let { TextBox(line.text, it.left, it.top, it.bottom) }
        }
        return ReceiptParser.rows(boxes)
    } finally {
        recognizer.close()
    }
}
