package com.crazyebooks.admin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

/**
 * The feed: two header rows (operations card, KPI strip) owned by MainActivity, then the order cards.
 * The header views are inflated once and handed in, so the search box keeps its text and focus.
 */
class OrdersAdapter(
    private val onAction: (PurchaseOrder, String) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<PurchaseOrder> = emptyList()
    private var headers: List<View> = emptyList()

    /** Privacy blur is on: mask the buyer's WhatsApp digits. */
    var privacyOn: Boolean = false

    fun setHeaders(views: List<View>) {
        headers = views
        notifyDataSetChanged()
    }

    fun submit(list: List<PurchaseOrder>) {
        /* Only the order rows are announced: the header rows are never rebound, so the search
           box keeps its text and its cursor while the list filters under it. */
        val before = items.size
        items = list
        val after = items.size
        try {
            if (before == after) {
                if (after > 0) notifyItemRangeChanged(headers.size, after)
            } else {
                if (before > 0) notifyItemRangeRemoved(headers.size, before)
                if (after > 0) notifyItemRangeInserted(headers.size, after)
            }
        } catch (t: Throwable) {
            notifyDataSetChanged()
        }
    }

    class HeaderVH(v: View) : RecyclerView.ViewHolder(v)

    class OrderVH(v: View) : RecyclerView.ViewHolder(v) {
        val tvOrderId: TextView = v.findViewById(R.id.tvOrderId)
        val tvAmount: TextView = v.findViewById(R.id.tvAmount)
        val tvBookTitle: TextView = v.findViewById(R.id.tvBookTitle)
        val tvCustomer: TextView = v.findViewById(R.id.tvCustomer)
        val tvStatus: TextView = v.findViewById(R.id.tvStatus)
        val tvDate: TextView = v.findViewById(R.id.tvDate)
        val rowPrimary: View = v.findViewById(R.id.rowPrimaryActions)
        val btnApprove: MaterialButton = v.findViewById(R.id.btnApprove)
        val btnReject: MaterialButton = v.findViewById(R.id.btnReject)
        val btnDeliver: MaterialButton = v.findViewById(R.id.btnDeliver)
        val tvDeliveryDone: TextView = v.findViewById(R.id.tvDeliveryDone)
        val btnCopyLink: MaterialButton = v.findViewById(R.id.btnCopyLink)
        val btnCopyId: MaterialButton = v.findViewById(R.id.btnCopyId)
        val btnContact: MaterialButton = v.findViewById(R.id.btnContact)
        val btnDelete: MaterialButton = v.findViewById(R.id.btnDelete)
    }

    override fun getItemCount(): Int = headers.size + items.size

    override fun getItemViewType(position: Int): Int =
        if (position < headers.size) position else ORDER_TYPE

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return if (viewType < headers.size) {
            HeaderVH(headers[viewType])
        } else {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_order, parent, false)
            OrderVH(v)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder !is OrderVH) return
        val index = position - headers.size
        if (index !in items.indices) return
        /* One bad row must never take the console down: a row that cannot be bound stays blank
           and the rest of the list keeps working. */
        try {
            bindOrder(holder, items[index])
        } catch (t: Throwable) {
            android.util.Log.e("CEBAdmin", "order row failed to bind", t)
        }
    }

    private fun bindOrder(h: OrderVH, o: PurchaseOrder) {
        val ctx = h.itemView.context
        val density = ctx.resources.displayMetrics.density

        h.tvOrderId.text = if (o.bookId.isBlank()) o.purchaseId else "${o.purchaseId} \u00B7 ${o.bookId}"
        h.tvAmount.text = Ui.rupees(o.price)
        h.tvBookTitle.text = o.bookTitle.ifBlank { "Untitled book" }

        val pending = o.paymentStatus.equals("Pending", true)
        val paid = o.paymentStatus.equals("Paid", true)
        val delivered = o.orderStatus.equals("Delivered", true)
        val rejected = o.paymentStatus.equals("Rejected", true) || o.orderStatus.equals("Rejected", true)
        val created = Ui.parseCreatedAt(o.createdAt)
        val expired = Ui.isExpired(created, pending, System.currentTimeMillis())

        /* Colours come from the theme tokens, so the badges stay readable in light and dark. */
        val label: String
        val fg: Int
        val bg: Int
        val stroke: Int
        when {
            expired -> {
                label = "EXPIRED"
                fg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_warn_text)
                bg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_warn_surface)
                stroke = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_warn_border)
            }
            delivered || paid -> {
                label = if (delivered) "DELIVERED" else "PAID"
                fg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_ok_text)
                bg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_ok_surface)
                stroke = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_ok_border)
            }
            rejected -> {
                label = "REJECTED"
                fg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_bad_text)
                bg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_bad_surface)
                stroke = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_bad_border)
            }
            else -> {
                label = "PENDING"
                fg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_warn_text)
                bg = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_warn_surface)
                stroke = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_warn_border)
            }
        }
        h.tvDeliveryDone.visibility = if (delivered) View.VISIBLE else View.GONE
        /* The delivery link is useful once money is in: paid or delivered. */
        h.btnCopyLink.visibility = if (paid || delivered) View.VISIBLE else View.GONE
        h.tvStatus.text = label
        h.tvStatus.setTextColor(fg)
        h.tvStatus.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(bg)
            setStroke((1f * density).toInt().coerceAtLeast(1), stroke)
        }

        val name = o.customerName.ifBlank { "No name" }
        val contact = when {
            o.whatsapp.isNotBlank() -> if (privacyOn) Ui.maskWa(o.whatsapp) else "WA: " + o.whatsapp
            o.telegram.isNotBlank() -> "TG: " + o.telegram
            else -> ""
        }
        h.tvCustomer.text = if (contact.isBlank()) name else "$name \u00B7 $contact"
        h.tvDate.text = if (created > 0L) Ui.dayAndTime(created) else o.createdAt.take(16).replace("T", " ")

        /* Row 4: pending gets Approve + Reject; a paid order gets Mark Delivered. */
        h.btnApprove.visibility = if (pending) View.VISIBLE else View.GONE
        h.btnReject.visibility = if (pending) View.VISIBLE else View.GONE
        h.btnDeliver.visibility = if (paid && !delivered) View.VISIBLE else View.GONE
        h.rowPrimary.visibility = if (pending || (paid && !delivered)) View.VISIBLE else View.GONE

        h.btnApprove.setOnClickListener { onAction(o, "approve") }
        h.btnReject.setOnClickListener { onAction(o, "reject") }
        h.btnDeliver.setOnClickListener { onAction(o, "deliver") }
        h.btnDelete.setOnClickListener { onAction(o, "delete") }

        h.btnCopyLink.setOnClickListener {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Delivery message", Ui.deliveryMessage(o)))
            Toast.makeText(ctx, "Delivery message copied", Toast.LENGTH_SHORT).show()
        }
        h.btnCopyId.setOnClickListener {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Order ID", o.purchaseId))
            Toast.makeText(ctx, "Copied ${o.purchaseId}", Toast.LENGTH_SHORT).show()
        }
        h.btnContact.setOnClickListener {
            val uri = when {
                o.whatsapp.isNotBlank() -> Uri.parse(Ui.chatUrl(o))
                o.telegram.isNotBlank() -> Uri.parse("https://t.me/" + o.telegram.removePrefix("@"))
                else -> null
            }
            if (uri == null) {
                Toast.makeText(ctx, "No WhatsApp or Telegram number on this order", Toast.LENGTH_SHORT).show()
            } else {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: Exception) {
                    Toast.makeText(ctx, "No app available to open chat", Toast.LENGTH_SHORT).show()
                }
            }
        }

        /* Keep the tint lists in step with the theme (a recycled button must not keep old colours). */
        val soft = androidx.core.content.ContextCompat.getColor(ctx, R.color.ce_input_bg)
        h.btnCopyId.backgroundTintList = ColorStateList.valueOf(soft)
        h.btnContact.backgroundTintList = ColorStateList.valueOf(soft)
    }

    companion object {
        private const val ORDER_TYPE = 1000
    }
}
