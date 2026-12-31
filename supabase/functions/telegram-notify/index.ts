// Supabase Edge Function: telegram-notify
// One plain Telegram message for an order event, sent by the database trigger.
// Telegram reaches the phone with the app closed, so this is the alert path that does not
// depend on Firebase at all.
//
// Secrets (already set on this project):
//   CrazyEbookPurchaseBot     - the bot token
//   crazyebook-purchase-history - the channel/chat that receives every order
//   TELEGRAM_ADMIN_IDS        - comma separated admin chat ids (the owner's DM)

type Body = { text?: string; type?: string; record?: Record<string, any>; old_record?: Record<string, any> };

const CANDIDATES = [Deno.env.get("TELEGRAM_BOT_TOKEN") || "", Deno.env.get("CrazyEbookPurchaseBot") || ""].filter(Boolean);
let token = CANDIDATES[0] || "";
const channel = Deno.env.get("crazyebook-purchase-history") || "";
const admins = (Deno.env.get("TELEGRAM_ADMIN_IDS") || "").split(",").map((s) => s.trim()).filter(Boolean);

function money(v: unknown): string {
  const n = Number(v);
  return Number.isFinite(n) ? String(Math.round(n * 100) / 100) : "0";
}

function build(body: Body): string {
  const rec = body.record || {};
  const prev = body.old_record || {};
  const id = String(rec.purchase_id || "");
  const book = String(rec.book_title || "Ebook");
  const who = String(rec.customer_name || "Customer");
  const amount = money(rec.price);
  const wa = String(rec.whatsapp || "").trim();
  const type = String(body.type || "").toUpperCase();

  if (body.text) return body.text;

  if (type === "INSERT") {
    return [
      "\u{1F6D2} NEW ORDER  \u20B9" + amount,
      "",
      "Order: " + id,
      "Book: " + book,
      "Customer: " + who + (wa ? "  \u00B7  " + wa : ""),
      "Payment: " + String(rec.payment_status || "Pending"),
      "",
      "Open the console to verify or deliver.",
    ].join("\n");
  }

  const paidNow = String(rec.payment_status || "").toLowerCase() === "paid";
  const paidBefore = String(prev.payment_status || "").toLowerCase() === "paid";
  if (type === "UPDATE" && paidNow && !paidBefore) {
    return [
      "\u2705 PAYMENT APPROVED  \u20B9" + amount,
      "",
      "Order: " + id,
      "Book: " + book,
      "Customer: " + who + (wa ? "  \u00B7  " + wa : ""),
    ].join("\n");
  }
  return "";
}

async function send(chatId: string, text: string) {
  const res = await fetch(`https://api.telegram.org/bot${token}/sendMessage`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ chat_id: chatId, text, disable_web_page_preview: true }),
  });
  const data = await res.json().catch(() => null);
  return { ok: res.ok && !!data?.ok, status: res.status, message_id: data?.result?.message_id ?? null, error: data?.description || "" };
}

async function pickToken(): Promise<string> {
  for (const t of CANDIDATES) {
    try {
      const r = await fetch(`https://api.telegram.org/bot${t}/getMe`);
      const d = await r.json().catch(() => null);
      if (r.ok && d?.ok) return t;
    } catch { /* try the next one */ }
  }
  return "";
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return new Response(JSON.stringify({ ok: false, error: "POST only" }), { status: 405 });
  token = await pickToken();
  if (!token) return new Response(JSON.stringify({ ok: false, error: "no working bot token among " + CANDIDATES.length + " candidates" }), { status: 500 });

  const body = await req.json().catch(() => ({} as Body));
  const text = build(body);
  if (!text) return new Response(JSON.stringify({ ok: true, skipped: "no message for this event" }), { status: 200 });

  const targets = Array.from(new Set([channel, ...admins].filter(Boolean)));
  if (!targets.length) return new Response(JSON.stringify({ ok: false, error: "no chat to send to" }), { status: 500 });

  const results = [];
  for (const t of targets) results.push({ chat: t, ...(await send(t, text)) });
  const ok = results.some((r) => r.ok);
  return new Response(JSON.stringify({ ok, sent: results.length, results }), { status: 200, headers: { "Content-Type": "application/json" } });
});
