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
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import java.text.DecimalFormat

class OrdersAdapter(
    private val onAction: (PurchaseOrder, String) -> Unit
) : RecyclerView.Adapter<OrdersAdapter.VH>() {

    private var items: List<PurchaseOrder> = emptyList()
    private val fmt = DecimalFormat("0.00")

    fun submit(list: List<PurchaseOrder>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvOrderId: TextView = v.findViewById(R.id.tvOrderId)
        val tvAmount: TextView = v.findViewById(R.id.tvAmount)
        val tvBookTitle: TextView = v.findViewById(R.id.tvBookTitle)
        val tvCustomer: TextView = v.findViewById(R.id.tvCustomer)
        val tvStatus: TextView = v.findViewById(R.id.tvStatus)
        val tvDate: TextView = v.findViewById(R.id.tvDate)
        val rowPrimary: View = v.findViewById(R.id.rowPrimaryActions)
        val btnApprove: Button = v.findViewById(R.id.btnApprove)
        val btnReject: Button = v.findViewById(R.id.btnReject)
        val btnDeliver: Button = v.findViewById(R.id.btnDeliver)
        val btnCopyId: Button = v.findViewById(R.id.btnCopyId)
        val btnContact: Button = v.findViewById(R.id.btnContact)
        val btnDelete: Button = v.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_order, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val o = items[position]
        h.tvOrderId.text = if (o.bookId.isBlank()) o.purchaseId else "${o.purchaseId} · ${o.bookId}"
        h.tvAmount.text = "\u20B9${fmt.format(o.price)}"
        h.tvBookTitle.text = o.bookTitle
        val contact = listOfNotNull(
            o.whatsapp.takeIf { it.isNotBlank() }?.let { "WA: $it" },
            o.telegram.takeIf { it.isNotBlank() }?.let { "TG: $it" }
        ).joinToString(" · ")
        h.tvCustomer.text = "${o.customerName}${if (contact.isNotBlank()) " · $contact" else ""}"

        val statusLabel = if (o.paymentStatus.equals(o.orderStatus, ignoreCase = true)) {
            o.paymentStatus
        } else {
            "${o.paymentStatus} · ${o.orderStatus}"
        }
        h.tvStatus.text = statusLabel
        h.tvDate.text = o.createdAt.take(16).replace("T", " ")

        val (fgColor, bgColor, strokeColor) = when {
            o.orderStatus.equals("Delivered", true) -> Triple(0xFF10B981.toInt(), 0x2610B981, 0x6610B981)
            o.paymentStatus.equals("Paid", true) -> Triple(0xFF06B6D4.toInt(), 0x2606B6D4, 0x6606B6D4)
            o.paymentStatus.equals("Rejected", true) -> Triple(0xFFF43F5E.toInt(), 0x26F43F5E, 0x66F43F5E)
            else -> Triple(0xFFF59E0B.toInt(), 0x26F59E0B, 0x66F59E0B)
        }
        h.tvStatus.setTextColor(fgColor)
        val density = h.itemView.resources.displayMetrics.density
        h.tvStatus.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(bgColor)
            setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
        }

        val isPending = o.paymentStatus.equals("Pending", true)
        val isPaid = o.paymentStatus.equals("Paid", true) && !o.orderStatus.equals("Delivered", true)
        h.btnApprove.visibility = if (isPending) View.VISIBLE else View.GONE
        h.btnReject.visibility = if (isPending) View.VISIBLE else View.GONE
        h.btnDeliver.visibility = if (isPaid) View.VISIBLE else View.GONE
        h.rowPrimary.visibility = if (isPending || isPaid) View.VISIBLE else View.GONE
        h.btnContact.visibility = if (o.whatsapp.isNotBlank() || o.telegram.isNotBlank()) View.VISIBLE else View.GONE

        h.btnApprove.setOnClickListener { onAction(o, "approve") }
        h.btnReject.setOnClickListener { onAction(o, "reject") }
        h.btnDeliver.setOnClickListener { onAction(o, "deliver") }
        h.btnDelete.setOnClickListener { onAction(o, "delete") }
        h.btnCopyId.setOnClickListener {
            val ctx = h.itemView.context
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Order ID", o.purchaseId))
            Toast.makeText(ctx, "Copied ${o.purchaseId}", Toast.LENGTH_SHORT).show()
        }
        h.btnContact.setOnClickListener {
            val ctx = h.itemView.context
            val uri = if (o.whatsapp.isNotBlank()) {
                val digits = o.whatsapp.filter { it.isDigit() }
                Uri.parse("https://wa.me/$digits")
            } else {
                val tg = o.telegram.removePrefix("@")
                Uri.parse("https://t.me/$tg")
            }
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: Exception) {
                Toast.makeText(ctx, "No app available to open chat", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
