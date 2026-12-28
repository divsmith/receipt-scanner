package com.receiptscanner.ynab.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.receiptscanner.ynab.core.Outbox
import com.receiptscanner.ynab.core.YnabClient
import java.io.File

fun outbox(context: Context) = Outbox(File(context.filesDir, "outbox"))

/** Sends the outbox when there is a network, retrying with a growing delay. */
class SendWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val token = TokenStore(applicationContext).load() ?: return Result.success()
        return if (outbox(applicationContext).flush(YnabClient(token))) Result.retry() else Result.success()
    }

    companion object {
        const val NAME = "send"

        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<SendWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            // Appending means two runs never send at once. A send cut off midway is
            // marked "attempted", so the next run checks YNAB before sending it again.
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
