package com.crazyebooks.admin

import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Small formatting helpers shared by the console screens. */
object Ui {

    private val money = DecimalFormat("0.00")

    fun rupees(v: Double): String = "\u20B9" + money.format(v)

    /** crazyebooks.official@gmail.com -> c***@gmail.com */
    fun maskEmail(email: String): String {
        val at = email.indexOf('@')
        if (at <= 0) return "\u2022\u2022\u2022\u2022\u2022\u2022"
        val first = email.substring(0, 1)
        val domain = email.substring(at + 1)
        return "$first***@$domain"
    }

    /** +91 95329 04512 -> WA: ••••••4512 */
    fun maskWa(number: String): String {
        val digits = number.filter { it.isDigit() }
        if (digits.isEmpty()) return "WA: \u2022\u2022\u2022\u2022\u2022\u2022"
        return "WA: \u2022\u2022\u2022\u2022\u2022\u2022" + digits.takeLast(4)
    }

    /** Supabase created_at is an ISO timestamp; 0 means "could not read it". */
    fun parseCreatedAt(raw: String): Long {
        val s = raw.trim()
        if (s.isEmpty()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (p in patterns) {
            try {
                val f = SimpleDateFormat(p, Locale.US)
                f.timeZone = TimeZone.getTimeZone("UTC")
                val d = f.parse(s) ?: continue
                return d.time
            } catch (_: Exception) {
                /* try the next shape */
            }
        }
        return 0L
    }

    /** A pending order older than 15 minutes is flagged Expired. Nothing is deleted. */
    fun isExpired(createdAtMs: Long, pending: Boolean, now: Long): Boolean =
        pending && createdAtMs > 0L && now - createdAtMs > 15 * 60 * 1000L

    fun shortAge(ms: Long): String = when {
        ms < 0L -> "0s"
        ms < 60_000L -> "${ms / 1000}s"
        ms < 3_600_000L -> "${ms / 60_000L}m"
        else -> "${ms / 3_600_000L}h"
    }

    fun clock(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))

    fun dayAndTime(ms: Long): String = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(ms))

    /** Test rows are flagged by the TEST coupon; they stay out of the revenue tile and the cap meter. */
    fun isTestOrder(o: PurchaseOrder): Boolean =
        o.couponCode.equals("TEST", true) || o.customerName.trim().equals("test", true)


    /** Where a buyer opens their books. There is no per-order page on the site, so the message
     *  carries the order id and the book instead of inventing a link. */
    const val STORE_URL = "https://crazyebooksofficial.github.io/cb/new.html"

    fun deliveryMessage(o: PurchaseOrder): String =
        "Crazy E-Books \u00b7 Order " + o.purchaseId + "\n" + o.bookTitle + "\nOpen: " + STORE_URL

    /** WhatsApp chat with the buyer, with the order and the book already written in the message. */
    fun chatUrl(o: PurchaseOrder): String? {
        val digits = o.whatsapp.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        val text = "Namaste " + o.customerName + "! Your Crazy E-Books order " + o.purchaseId +
            " for \"" + o.bookTitle + "\" is ready.\nOpen: " + STORE_URL
        return "https://wa.me/" + digits + "?text=" + android.net.Uri.encode(text)
    }

    fun startOfToday(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun resetClock(): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, 1)
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(c.timeInMillis))
    }
}
