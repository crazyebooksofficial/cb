package com.crazyebooks.admin

import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.DecimalFormat

class OrdersAdapter(
    private val onAction: (PurchaseOrder, String) -> Unit
) : RecyclerView.Adapter<OrdersAdapter.VH>() {

    private var items: List<PurchaseOrder> = emptyList()
    private val fmt = DecimalFormat("#.##")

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
        val btnApprove: Button = v.findViewById(R.id.btnApprove)
        val btnReject: Button = v.findViewById(R.id.btnReject)
        val btnDeliver: Button = v.findViewById(R.id.btnDeliver)
        val btnDecline: Button = v.findViewById(R.id.btnDecline)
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
        h.tvOrderId.text = if (o.bookId.isBlank()) o.purchaseId else "${o.purchaseId}  ·  Book ${o.bookId}"
        h.tvAmount.text = "₹${fmt.format(o.price)}"
        h.tvBookTitle.text = o.bookTitle
        val contact = listOfNotNull(
            o.whatsapp.takeIf { it.isNotBlank() }?.let { "WA: $it" },
            o.telegram.takeIf { it.isNotBlank() }?.let { "TG: $it" }
        ).joinToString(" · ")
        h.tvCustomer.text = "${o.customerName}${if (contact.isNotBlank()) " · $contact" else ""}"
        /* One badge, not "Pending · Pending": when both halves say the same thing, say it once. */
        h.tvStatus.text = if (o.paymentStatus.equals(o.orderStatus, ignoreCase = true)) {
            o.paymentStatus
        } else {
            "${o.paymentStatus} · ${o.orderStatus}"
        }
        h.tvDate.text = o.createdAt.take(16).replace("T", " ")

        val statusColor = when {
            o.orderStatus.equals("Delivered", true) -> 0xFF10B981.toInt()
            o.paymentStatus.equals("Paid", true) -> 0xFF22D3EE.toInt()
            o.paymentStatus.equals("Rejected", true) -> 0xFFF43F5E.toInt()
            else -> 0xFFF59E0B.toInt()
        }
        h.tvStatus.setTextColor(statusColor)

        val isPending = o.paymentStatus.equals("Pending", true)
        val isPaid = o.paymentStatus.equals("Paid", true) && !o.orderStatus.equals("Delivered", true)
        h.btnApprove.visibility = if (isPending) View.VISIBLE else View.GONE
        h.btnReject.visibility = if (isPending) View.VISIBLE else View.GONE
        h.btnDeliver.visibility = if (isPaid) View.VISIBLE else View.GONE
        h.btnDecline.visibility = if (isPending) View.VISIBLE else View.GONE
        h.btnContact.visibility = if (o.whatsapp.isNotBlank() || o.telegram.isNotBlank()) View.VISIBLE else View.GONE

        /* Delete is on every order, whatever its status: it is how a bad row gets removed. */
        h.btnDelete.visibility = View.VISIBLE
        h.btnDelete.setOnClickListener { onAction(o, "delete") }
        h.btnApprove.setOnClickListener { onAction(o, "approve") }
        h.btnReject.setOnClickListener { onAction(o, "reject") }
        h.btnDeliver.setOnClickListener { onAction(o, "deliver") }
        h.btnDecline.setOnClickListener { onAction(o, "decline") }
        h.btnContact.setOnClickListener {
            val ctx = h.itemView.context
            val uri = if (o.whatsapp.isNotBlank()) {
                val digits = o.whatsapp.filter { it.isDigit() }
                Uri.parse("https://wa.me/$digits")
            } else {
                val tg = o.telegram.removePrefix("@")
                Uri.parse("https://t.me/$tg")
            }
            ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }
}
