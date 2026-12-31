package com.crazyebooks.admin

import android.content.Context
import android.content.Intent
import java.text.DecimalFormat

/**
 * The one place the "has anything happened?" rules live, so the foreground service,
 * Doze-safe alarm receiver, and scheduled worker can never disagree.
 *
 * Rules:
 *  - a brand-new order rings once (a buyer reached the payment page);
 *  - an order turning Paid rings once (a payment completed);
 *  - the first run after a fresh install only seeds what is already there;
 *  - what has been seen is stored, not held in memory, so a refresh cannot re-ring anything.
 */
object OrderWatch {

    const val ACTION_ORDERS_CHANGED = "com.crazyebooks.admin.ACTION_ORDERS_CHANGED"
    const val EXTRA_RING = "extra_ring"
    private val fmt = DecimalFormat("#.##")

    /** Returns true when something new was seen. */
    fun check(context: Context, store: SessionStore, orders: List<PurchaseOrder>): Boolean {
        val seen = store.getSeenStatuses()
        val firstSeed = !store.seeded || seen.isEmpty()
        var changed = false
        var shouldRing = false
        /* 1.6.7: a stale on-screen flag must not silence a real alert (see SessionStore). */
        val silenceNotif = store.isAppForegroundNow() || !store.sirenEnabled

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
                shouldRing = true
                val amount = fmt.format(o.price)
                if (o.paymentStatus.equals("Paid", ignoreCase = true)) {
                    OrderAlerts.post(
                        context, o.purchaseId.hashCode(),
                        "Payment Received: \u20B9$amount",
                        "Order #${o.purchaseId} \u00b7 ${o.bookTitle} (${o.customerName})",
                        silent = silenceNotif
                    )
                } else {
                    OrderAlerts.post(
                        context, o.purchaseId.hashCode(),
                        "New Order: \u20B9$amount",
                        "Order #${o.purchaseId} \u00b7 ${o.bookTitle} (${o.customerName})",
                        silent = silenceNotif
                    )
                }
            } else if (prev != sig) {
                val wasPaid = prev.startsWith("Paid|", ignoreCase = true)
                val nowPaid = o.paymentStatus.equals("Paid", ignoreCase = true)
                seen[o.purchaseId] = sig
                changed = true
                if (!wasPaid && nowPaid) {
                    shouldRing = true
                    val amount = fmt.format(o.price)
                    OrderAlerts.post(
                        context, o.purchaseId.hashCode() + 7,
                        "Payment Received: \u20B9$amount",
                        "Order #${o.purchaseId} verified \u00b7 ${o.bookTitle} (${o.customerName})",
                        silent = silenceNotif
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
            if (!firstSeed) {
                try {
                    context.sendBroadcast(
                        Intent(ACTION_ORDERS_CHANGED)
                            .setPackage(context.packageName)
                            .putExtra(EXTRA_RING, shouldRing)
                    )
                } catch (_: Exception) {
                }
            }
        }
        return changed
    }
}
