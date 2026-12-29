package com.receiptscanner.ynab.data

import android.graphics.Bitmap
import android.graphics.Matrix
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.receiptscanner.ynab.core.ReceiptParser
import com.receiptscanner.ynab.core.TextBox
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Reads the printed lines of a receipt photo, entirely on the phone. */
suspend fun readRows(photo: Bitmap): List<String> {
    val image = InputImage.fromBitmap(photo, 0)
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        val text = suspendCoroutine { done ->
            recognizer.process(image)
                .addOnSuccessListener { done.resume(it) }
                .addOnFailureListener { done.resumeWithException(it) }
        }
        val lines = text.textBlocks.flatMap { it.lines }
        // A sideways or tilted receipt is turned upright first, or its printed lines cannot be told apart.
        val tilt = lines.map { it.angle }.sorted().getOrElse(lines.size / 2) { 0f }
        val upright = Matrix().apply { setRotate(-tilt) }
        val boxes = lines.mapNotNull { line ->
            line.cornerPoints?.let { corners ->
                val points = corners.flatMap { listOf(it.x.toFloat(), it.y.toFloat()) }.toFloatArray()
                upright.mapPoints(points)
                val xs = points.filterIndexed { i, _ -> i % 2 == 0 }
                val ys = points.filterIndexed { i, _ -> i % 2 == 1 }
                TextBox(line.text, xs.min().toInt(), ys.min().toInt(), ys.max().toInt())
            }
        }
        return ReceiptParser.rows(boxes)
    } finally {
        recognizer.close()
    }
}
