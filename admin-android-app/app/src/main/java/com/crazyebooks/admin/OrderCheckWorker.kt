package com.crazyebooks.admin

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * One scheduled pass over the orders. The rules live in OrderWatch, shared with the foreground
 * service, so the two can never disagree about what has already rung.
 */
class OrderCheckWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = SessionStore(applicationContext)
        if (!store.isLoggedIn()) return Result.success()
        if (!store.alertsEnabled) return Result.success()

        val token = SupabaseApi.ensureFreshToken(store) ?: return Result.retry()
        val orders = SupabaseApi.fetchPurchases(token).getOrNull() ?: return Result.retry()
        OrderWatch.check(applicationContext, store, orders)
        return Result.success()
    }
}
