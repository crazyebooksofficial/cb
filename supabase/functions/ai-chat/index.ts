// Supabase Edge Function: ai-chat
// Dynamic Gemini AI assistant for Crazy E-Books.
// Queries live active books from public.storefront_public (id = 1) on every request
// so the chatbot always knows the exact current catalog (Class 10/11/12, 2026-27, prices, samples).
//
// Required Supabase Edge Function Secret (NEVER hardcode in GitHub or client JS):
//   GEMINI_API_KEY = <your Gemini API key>
// Automatically provided by Supabase:
//   SUPABASE_URL
//   SUPABASE_ANON_KEY (or SUPABASE_SERVICE_ROLE_KEY)

import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.4";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") || "";
const SUPABASE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") || Deno.env.get("SUPABASE_ANON_KEY") || "";
const GEMINI_API_KEY = (Deno.env.get("GEMINI_API_KEY") || "").trim();

const ALLOWED_ORIGINS = new Set([
  "https://crazyebooksofficial.github.io",
  "http://127.0.0.1:8765",
  "http://localhost:8765",
  "http://localhost:3000",
]);

function corsHeaders(origin: string | null) {
  const allow = origin && ALLOWED_ORIGINS.has(origin) ? origin : "https://crazyebooksofficial.github.io";
  return {
    "Access-Control-Allow-Origin": allow,
    "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
    "Access-Control-Allow-Methods": "POST, OPTIONS",
    "Content-Type": "application/json",
  };
}

function json(data: unknown, status: number, origin: string | null) {
  return new Response(JSON.stringify(data), { status, headers: corsHeaders(origin) });
}

interface StoreBook {
  id?: string;
  title?: string;
  editionTitle?: string;
  category?: string;
  price?: number;
  mrp?: number;
  summary?: string;
  status?: string;
  comingSoon?: boolean;
  sampleLink?: string;
  editionLang?: string;
  subjects?: string[];
}

function fmtPrice(v: unknown): string {
  const n = Number(v) || 0;
  if (n <= 0) return "Free";
  return `₹${Number.isInteger(n) ? n : n.toFixed(2)}`;
}

async function fetchLiveCatalog(): Promise<{ books: StoreBook[]; upiNote: string; totalCount: number }> {
  if (!SUPABASE_URL || !SUPABASE_KEY) return { books: [], upiNote: "", totalCount: 0 };
  const client = createClient(SUPABASE_URL, SUPABASE_KEY, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  const { data } = await client
    .from("storefront_public")
    .select("data")
    .eq("id", 1)
    .maybeSingle();

  const rawBooks: StoreBook[] = Array.isArray(data?.data?.books) ? data.data.books : [];
  const active = rawBooks.filter((b) => b && b.status !== "inactive");

  let upiNote = "Instant Automated UPI Verification (FamPay QR / UPI App). E-books unlock automatically in My Library within seconds.";
  try {
    const { data: ps } = await client
      .from("payment_settings")
      .select("active_gateway")
      .eq("id", 1)
      .maybeSingle();
    if (ps?.active_gateway === "navi") {
      upiNote = "UPI payment via Navi UPI QR/App. Check My Library after payment.";
    }
  } catch {
    // ignore optional lookup
  }

  return { books: active, upiNote, totalCount: active.length };
}

function buildCatalogText(books: StoreBook[]): string {
  if (!books.length) return "(No live books loaded right now.)";
  return books.map((b, i) => {
    const title = String(b.editionTitle || b.title || "Untitled").trim();
    const cat = String(b.category || "General").trim();
    const price = fmtPrice(b.price);
    const mrp = Number(b.mrp) > Number(b.price) ? ` (MRP ${fmtPrice(b.mrp)})` : "";
    const status = b.comingSoon ? " [Coming Soon]" : "";
    const lang = b.editionLang ? ` [${b.editionLang}]` : "";
    const hasSample = b.sampleLink ? " | Free sample available" : "";
    const summary = String(b.summary || "").replace(/\s+/g, " ").trim().slice(0, 160);
    return `${i + 1}. [id:${b.id || ""}] ${title}${lang}${status} — ${price}${mrp} | Category: ${cat}${hasSample}${summary ? ` | ${summary}` : ""}`;
  }).join("\n");
}

function extractInteractionText(payload: Record<string, unknown>): string {
  if (typeof payload.output_text === "string" && payload.output_text.trim()) {
    return payload.output_text.trim();
  }
  const steps = Array.isArray(payload.steps) ? payload.steps : [];
  const chunks: string[] = [];
  for (let i = steps.length - 1; i >= 0; i--) {
    const step = steps[i] as Record<string, unknown>;
    if (step?.type !== "model_output") continue;
    const content = Array.isArray(step.content) ? step.content : [];
    for (const item of content) {
      const it = item as Record<string, unknown>;
      if (it?.type === "text" && typeof it.text === "string" && it.text.trim()) {
        chunks.push(it.text.trim());
      }
    }
    if (chunks.length) break;
  }
  if (chunks.length) return chunks.join("\n").trim();

  // Fallback for generateContent shape
  const cands = Array.isArray(payload.candidates) ? payload.candidates : [];
  const first = cands[0] as Record<string, unknown> | undefined;
  const parts = (first?.content as Record<string, unknown> | undefined)?.parts;
  if (Array.isArray(parts)) {
    const text = parts.map((p) => String((p as Record<string, unknown>)?.text || "")).join("").trim();
    if (text) return text;
  }
  return "";
}

async function callGemini(systemInstruction: string, prompt: string): Promise<{ text: string; model: string }> {
  // Put gemini-3.5-flash-lite first (fast ~1-2s chat responses, verified working with user's key)
  const models = ["gemini-3.5-flash-lite", "gemini-helium"];
  let lastErr = "";

  for (const model of models) {
    try {
      const resp = await fetch("https://generativelanguage.googleapis.com/v1/interactions", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": GEMINI_API_KEY,
        },
        signal: AbortSignal.timeout(12000),
        body: JSON.stringify({
          model,
          system_instruction: systemInstruction,
          input: prompt,
          store: false,
          generation_config: {
            max_output_tokens: 450,
            temperature: 0.45,
          },
        }),
      });
      if (resp.ok) {
        const data = await resp.json() as Record<string, unknown>;
        const text = extractInteractionText(data);
        if (text) return { text, model };
        lastErr = `Empty output from ${model}`;
      } else {
        const errBody = await resp.text().catch(() => "");
        lastErr = `${model} HTTP ${resp.status}: ${errBody.slice(0, 180)}`;
      }
    } catch (e) {
      lastErr = `${model}: ${String(e)}`;
    }
  }

  throw new Error(lastErr || "Gemini request failed");
}

function findRecommendedIds(replyText: string, userMessage: string, books: StoreBook[]): string[] {
  const hay = `${replyText} ${userMessage}`.toLowerCase();
  const matches: { id: string; score: number }[] = [];

  for (const b of books) {
    const id = String(b.id || "").trim();
    if (!id) continue;
    const title = String(b.editionTitle || b.title || "").toLowerCase();
    const titleCore = title.replace(/\(.*?\)|—.*/g, "").trim();
    let score = 0;
    if (titleCore.length >= 4 && replyText.toLowerCase().includes(titleCore)) score += 10;
    else if (title.length >= 4 && hay.includes(title)) score += 6;
    if (score === 0 && id.length >= 3 && replyText.toLowerCase().includes(`[id:${id.toLowerCase()}]`)) score += 12;
    if (score > 0) matches.push({ id, score });
  }
  matches.sort((a, b) => b.score - a.score);
  return matches.slice(0, 3).map((m) => m.id);
}

Deno.serve(async (req) => {
  const origin = req.headers.get("origin");
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders(origin) });
  if (req.method !== "POST") return json({ ok: false, error: "Method not allowed" }, 405, origin);

  if (!GEMINI_API_KEY) {
    return json({ ok: false, fallback: true, error: "GEMINI_API_KEY secret not configured in Supabase" }, 503, origin);
  }

  let body: Record<string, unknown> = {};
  try {
    body = await req.json();
  } catch {
    return json({ ok: false, error: "Invalid JSON" }, 400, origin);
  }

  const message = String(body.message || "").trim().slice(0, 800);
  if (!message) return json({ ok: false, error: "Empty message" }, 400, origin);

  const buyerName = String(body.buyer_name || "").trim().slice(0, 40);
  const rawHistory = Array.isArray(body.history) ? body.history.slice(-6) : [];
  const historyLines = rawHistory
    .map((m) => {
      const mm = m as Record<string, unknown>;
      const role = mm.role === "user" ? "Student" : "Crazy Bot";
      const txt = String(mm.text || "").replace(/\s+/g, " ").trim().slice(0, 300);
      return txt ? `${role}: ${txt}` : "";
    })
    .filter(Boolean)
    .join("\n");

  const { books, upiNote, totalCount } = await fetchLiveCatalog();
  const catalogText = buildCatalogText(books);

  const todayIst = new Date(Date.now() + 5.5 * 3600000).toISOString().slice(0, 10);
  const winterSaleOn = todayIst >= "2026-12-01" && todayIst <= "2027-02-28";

  const systemInstruction = `You are "Crazy Bot", the friendly, smart AI assistant for Crazy E-Books (student e-book store).
Language rule: Reply naturally in the same language the user uses — Hinglish (Roman Hindi+English), Hindi, or English. Keep replies concise, crisp, helpful (max 4-6 short lines), no raw markdown tables, no internal IDs like [id:...].

STRICT CATALOG RULE:
- ONLY recommend or mention books from the LIVE CATALOG below (${totalCount} active books right now).
- NEVER invent, guess, or mention old/deleted books that are NOT in this live catalog.
- Pay close attention to Class 10, Class 11, Class 12, and Session 2026-27 books when present.
- NEVER print raw Google Drive URLs or internal admin book codes (0001/0002/SG0001). Tell the user to tap the Free Sample or Buy button below the message.
- You can also quickly answer short student study questions (maths, physics, coding, study tips) and suggest a matching book if helpful.

STORE POLICIES:
- Payment: ${upiNote}
- NEVER mention manual payment verification, sending screenshots on WhatsApp/Instagram, waiting for admin approval, or entering UTR manually.
- ${winterSaleOn ? "Winter Sale is LIVE: 20% off every book (1 Dec to 28 Feb), applied automatically at checkout." : "Prices are listed in INR; Winter Sale runs 1 Dec to 28 Feb."}
- Refunds: Digital PDFs are non-refundable, but every book has a Free Sample PDF inside our built-in PDF Reader before buying. If a file has any issue, we provide a replacement.
- After payment succeeds, the e-book unlocks immediately inside "Library" (bottom taskbar) where users can click "Open" (in-site reader) or "Download" (save PDF directly).
${buyerName ? `- The user is a verified buyer named ${buyerName}.` : ""}

LIVE CATALOG (${totalCount} active books):
${catalogText}`;

  const prompt = historyLines
    ? `Recent conversation:\n${historyLines}\n\nStudent: ${message}\nCrazy Bot:`
    : `Student: ${message}\nCrazy Bot:`;

  try {
    const { text, model } = await callGemini(systemInstruction, prompt);
    const cleaned = text.replace(/\[id:[^\]]+\]/gi, "").replace(/\*\*/g, "").trim();
    const bookIds = findRecommendedIds(text, message, books);
    return json({ ok: true, reply: cleaned, book_ids: bookIds, model, catalog_count: totalCount }, 200, origin);
  } catch (err) {
    return json({ ok: false, fallback: true, error: String(err) }, 502, origin);
  }
});
