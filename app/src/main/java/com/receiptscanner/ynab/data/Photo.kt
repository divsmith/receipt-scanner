package com.receiptscanner.ynab.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream

/** An upright JPEG no larger than 2576 px. At 1568 px a pen-marked total was misread. */
fun uploadJpeg(context: Context, photo: Uri): ByteArray {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, photo)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = minOf(1f, 2576f / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
    }
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
}
