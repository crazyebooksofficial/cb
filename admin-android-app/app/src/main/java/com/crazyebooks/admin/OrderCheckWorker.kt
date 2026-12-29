package com.crazyebooks.admin

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.text.DecimalFormat

/**
 * One scheduled pass over the orders. Same rules the old monitor used: only a change from
 * "not paid" to "paid", or a brand-new order, raises an alert - and the very first run only
 * seeds the known state so nobody gets a burst of notifications for old orders.
 */
class OrderCheckWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val fmt = DecimalFormat("#.##")

    override suspend fun doWork(): Result {
        val store = SessionStore(applicationContext)
        if (!store.isLoggedIn()) return Result.success()
        if (!store.alertsEnabled) return Result.success()

        val token = SupabaseApi.ensureFreshToken(store) ?: return Result.retry()
        val orders = SupabaseApi.fetchPurchases(token).getOrNull() ?: return Result.retry()

        val seen = store.getSeenStatuses()
        val firstSeed = !store.seeded
        var changed = false

        for (o in orders) {
            val sig = "${o.paymentStatus}|${o.orderStatus}"
            val prev = seen[o.purchaseId]
            if (firstSeed) {
                seen[o.purchaseId] = sig
                changed = true
                continue
            }
            if (prev == null) {
                seen[o.purchaseId] = sig
                changed = true
                val amount = fmt.format(o.price)
                if (o.paymentStatus.equals("Paid", ignoreCase = true)) {
                    OrderAlerts.post(
                        applicationContext, o.purchaseId.hashCode(),
                        "Payment Received: \u20B9$amount",
                        "Order #${o.purchaseId} \u00b7 ${o.bookTitle} (${o.customerName})",
                        silent = store.appInForeground
                    )
                } else {
                    OrderAlerts.post(
                        applicationContext, o.purchaseId.hashCode(),
                        "New Order: \u20B9$amount",
                        "Order #${o.purchaseId} \u00b7 ${o.bookTitle} (${o.customerName})"
                    )
                }
            } else if (prev != sig) {
                val wasPaid = prev.startsWith("Paid|", ignoreCase = true)
                val nowPaid = o.paymentStatus.equals("Paid", ignoreCase = true)
                seen[o.purchaseId] = sig
                changed = true
                if (!wasPaid && nowPaid) {
                    val amount = fmt.format(o.price)
                    OrderAlerts.post(
                        applicationContext, o.purchaseId.hashCode() + 7,
                        "Payment Received: \u20B9$amount",
                        "Order #${o.purchaseId} verified \u00B7 ${o.bookTitle} (${o.customerName})",
                        silent = store.appInForeground
                    )
                }
            }
        }

        if (changed) {
            if (seen.size > 300) {
                val keep = orders.map { it.purchaseId }.toSet()
                store.saveSeenStatuses(seen.filterKeys { it in keep })
            } else {
                store.saveSeenStatuses(seen)
            }
        }
        return Result.success()
    }
}
