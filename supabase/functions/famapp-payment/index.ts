// Supabase Edge Function: famapp-payment
// Proxies Crazy E-Book checkout to FamApp UPI Payment Gateway without exposing FAMAPP_API_KEY
// to the public frontend, and automatically marks verified Supabase purchases as Paid/Approved
// so private delivery links unlock immediately.
//
// Required Supabase Secrets:
//   FAMAPP_GATEWAY_URL = https://famapp-gateway-46f4.onrender.com
//   FAMAPP_API_KEY     = <your gateway API_KEY>
// Automatically provided by Supabase:
//   SUPABASE_URL
//   SUPABASE_SERVICE_ROLE_KEY

import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.4";

const GATEWAY_URL = (Deno.env.get("FAMAPP_GATEWAY_URL") || "https://famapp-gateway-46f4.onrender.com").replace(/\/+$/, "");
const GATEWAY_API_KEY = Deno.env.get("FAMAPP_API_KEY") || "";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") || "";
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") || "";

/* 2026-12-31: money is compared in whole paise, never as a float window.
   A payment must be the exact order total or that total plus the unique-paise marking
   (0 to 99 paise). One paisa short is a mismatch, never a guess. */
function paidCoversOrder(paid: unknown, total: unknown): boolean {
  const p = Math.round(Number(paid) * 100);
  const t = Math.round(Number(total) * 100);
  if (!Number.isFinite(p) || !Number.isFinite(t) || t <= 0) return false;
  return p >= t && p <= t + 99;
}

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

function timingSafeEqual(a: string, b: string): boolean {
  if (!a || !b || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

Deno.serve(async (req) => {
  const origin = req.headers.get("origin");
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders(origin) });
  }
  if (req.method !== "POST") {
    return json({ ok: false, error: "Method not allowed" }, 405, origin);
  }
  if (!SUPABASE_URL || !SUPABASE_SERVICE_ROLE_KEY) {
    return json({ ok: false, error: "Supabase service credentials not configured" }, 500, origin);
  }

  let body: Record<string, unknown> = {};
  try {
    body = await req.json();
  } catch {
    return json({ ok: false, error: "Invalid JSON body" }, 400, origin);
  }

  const action = String(body.action || "").toLowerCase();
  const purchaseId = String(body.purchase_id || "").trim();
  const accessToken = String(body.access_token || "").trim();
  const gatewayOrderId = String(body.gateway_order_id || "").trim().toUpperCase();
  const deviceId = String(body.device_id || "").trim().slice(0, 80) || null;
  const forceNew = Boolean(body.force_new);

  const supabaseAdmin = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  // Server-to-server webhook pushed directly from Render famapp-gateway the instant Gmail matches!
  // Unlocks the order even if the customer closed their browser or switched tabs.
  if (action === "gateway_webhook") {
    const providedKey = String(req.headers.get("x-gateway-key") || "").trim();
    if (!GATEWAY_API_KEY || !timingSafeEqual(providedKey, GATEWAY_API_KEY)) {
      return json({ ok: false, error: "Unauthorized webhook" }, 401, origin);
    }
    if (!/^CEB-[0-9]{8}-[A-F0-9]{16}$/.test(purchaseId) || !/^FAM_[A-F0-9]{8}$/.test(gatewayOrderId)) {
      return json({ ok: false, error: "Invalid webhook order reference" }, 400, origin);
    }

    const { data: parentRow, error: rowErr } = await supabaseAdmin
      .from("purchases")
      .select("price, payment_status, order_status")
      .eq("purchase_id", purchaseId)
      .maybeSingle();

    if (rowErr || !parentRow) {
      return json({ ok: false, error: "Purchase not found" }, 404, origin);
    }
    if (parentRow.payment_status === "Paid" && ["Approved", "Paid", "Delivered"].includes(String(parentRow.order_status || ""))) {
      return json({ ok: true, alreadyPaid: true, approved: false }, 200, origin);
    }

    const dbPrice = Number(parentRow.price ?? 0);
    const gwAmount = Number(body.base_amount ?? body.amount ?? 0);
    if (!paidCoversOrder(gwAmount, dbPrice)) {
      return json({ ok: false, error: "Amount mismatch" }, 400, origin);
    }

    const { error: updErr } = await supabaseAdmin
      .from("purchases")
      .update({ payment_status: "Paid", order_status: "Approved" })
      .eq("purchase_id", purchaseId)
      .eq("payment_status", "Pending");

    if (updErr) {
      return json({ ok: false, error: `DB unlock failed: ${updErr.message}` }, 500, origin);
    }
    return json({ ok: true, approved: true, purchase_id: purchaseId, gateway_order_id: gatewayOrderId }, 200, origin);
  }

  // Cancel does not require unlocking DB rows — just validates format and forwards to gateway
  if (action === "cancel") {
    if (!/^FAM_[A-F0-9]{8}$/.test(gatewayOrderId)) {
      return json({ ok: false, error: "Invalid gateway_order_id" }, 400, origin);
    }
    const resp = await fetch(`${GATEWAY_URL}/api/orders/${encodeURIComponent(gatewayOrderId)}/cancel`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
    });
    const data = await resp.json().catch(() => ({ ok: false, error: "Gateway cancel failed" }));
    return json(data, resp.status, origin);
  }

  // Create & Status require valid purchase_id + access_token verified by existing Supabase RPC
  if (!/^CEB-[0-9]{8}-[A-F0-9]{16}$/.test(purchaseId) || !/^[a-f0-9]{64}$/.test(accessToken)) {
    return json({ ok: false, error: "Invalid purchase reference" }, 400, origin);
  }

  const { data: items, error: rpcErr } = await supabaseAdmin.rpc("get_customer_purchase_items", {
    p_purchase_id: purchaseId,
    p_access_token: accessToken,
  });
  if (rpcErr || !Array.isArray(items) || !items.length) {
    return json({ ok: false, error: "Purchase not found or token invalid" }, 404, origin);
  }

  // Compute authoritative total from the database purchase row (never trust client amount)
  const { data: parentRow } = await supabaseAdmin
    .from("purchases")
    .select("price, payment_status, order_status")
    .eq("purchase_id", purchaseId)
    .maybeSingle();

  const dbPrice = Number(parentRow?.price ?? (items.length === 1 ? items[0].price : items.reduce((s, i) => s + Number(i.price || 0), 0)));
  const alreadyApproved =
    parentRow?.payment_status === "Paid" &&
    ["Approved", "Paid", "Delivered"].includes(String(parentRow?.order_status || ""));

  if (action === "create") {
    if (alreadyApproved) {
      return json({ ok: true, alreadyPaid: true, status: "PAID" }, 200, origin);
    }
    if (!Number.isFinite(dbPrice) || dbPrice <= 0) {
      return json({ ok: false, error: "Order has no payable amount" }, 400, origin);
    }
    if (!GATEWAY_API_KEY) {
      return json({ ok: false, error: "FAMAPP_API_KEY secret is not configured in Supabase" }, 500, origin);
    }

    const gwResp = await fetch(`${GATEWAY_URL}/api/orders`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-api-key": GATEWAY_API_KEY,
      },
      body: JSON.stringify({
        amount: Math.round(dbPrice * 100) / 100,
        uniquePaise: true,
        deviceId: deviceId || purchaseId,
        forceNew,
        metadata: { purchaseId },
      }),
    });

    const gwData = await gwResp.json().catch(() => null);
    if (!gwResp.ok || !gwData?.ok || !gwData?.order?.orderId) {
      return json(
        { ok: false, error: gwData?.error || `Gateway returned HTTP ${gwResp.status}` },
        gwResp.status >= 400 ? gwResp.status : 502,
        origin
      );
    }

    return json({ ok: true, order: gwData.order, serverTime: gwData.serverTime || new Date().toISOString() }, 201, origin);
  }

  if (action === "status") {
    if (alreadyApproved) {
      return json({ ok: true, status: "PAID", paid: true, approved: true }, 200, origin);
    }
    if (!/^FAM_[A-F0-9]{8}$/.test(gatewayOrderId)) {
      return json({ ok: false, error: "Invalid gateway_order_id" }, 400, origin);
    }

    const gwResp = await fetch(`${GATEWAY_URL}/api/orders/${encodeURIComponent(gatewayOrderId)}`);
    const gwData = await gwResp.json().catch(() => null);
    if (!gwResp.ok || !gwData?.ok) {
      return json(
        { ok: false, error: gwData?.error || `Gateway status returned HTTP ${gwResp.status}` },
        gwResp.status >= 400 ? gwResp.status : 502,
        origin
      );
    }

    let approved = false;
    if (gwData.paid === true || gwData.status === "PAID") {
      // Verify paid amount covers the database order total (allowing +.00 to +.99 unique paise)
      const gwAmount = Number(gwData.baseAmount ?? gwData.amount ?? 0);
      const exactEnough = paidCoversOrder(gwAmount, dbPrice);
      if (!exactEnough) {
        return json({ ok: false, error: "Paid amount mismatch with order total", status: gwData.status }, 400, origin);
      }

      const { error: updErr } = await supabaseAdmin
        .from("purchases")
        .update({ payment_status: "Paid", order_status: "Approved" })
        .eq("purchase_id", purchaseId)
        .eq("payment_status", "Pending");

      if (!updErr) {
        approved = true;
      } else {
        return json({ ok: false, error: `Could not unlock purchase: ${updErr.message}` }, 500, origin);
      }
    }

    return json({ ...gwData, approved, serverTime: gwData.serverTime || new Date().toISOString() }, 200, origin);
  }

  return json({ ok: false, error: "Unknown action" }, 400, origin);
});
