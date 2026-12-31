// Supabase Edge Function: order-push
// Sends the admin phone a real push notification through Firebase Cloud Messaging (HTTP v1) when a
// new order row appears or an order turns Paid. FCM hands the message to Google Play Services, which
// draws it even when the admin app has been swiped out of recents.
//
// Called by a Supabase Database Webhook on public.purchases (INSERT + UPDATE), not by a browser.
//
// Required Supabase Secrets:
//   FCM_SERVICE_ACCOUNT_JSON = the Firebase service account key (one line JSON)
//   ORDER_PUSH_SECRET        = long random string, also set as the x-order-push-secret header on the webhook
// Automatically provided by Supabase:
//   SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY

import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.4";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") || "";
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") || "";
const CHANNEL = "ce_orders_alerts_v5";

type ServiceAccount = { project_id: string; client_email: string; private_key: string };

function json(data: unknown, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json" } });
}

function b64url(bytes: Uint8Array | string): string {
  const raw = typeof bytes === "string" ? bytes : String.fromCharCode(...bytes);
  return btoa(raw).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** The Firebase key lives in the private app_secrets table, readable only with the service role. */
async function serviceAccount(admin: any): Promise<ServiceAccount | null> {
  let raw = Deno.env.get("FCM_SERVICE_ACCOUNT_JSON") || "";
  if (!raw) {
    const { data } = await admin.from("app_secrets").select("value").eq("name", "fcm_service_account").maybeSingle();
    raw = String(data?.value || "");
  }
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw);
    if (!parsed.project_id || !parsed.client_email || !parsed.private_key) return null;
    return parsed as ServiceAccount;
  } catch {
    return null;
  }
}

/** Short-lived OAuth2 token from the service account (RS256 signed JWT assertion). */
async function accessToken(sa: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const unsigned = `${b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }))}.${b64url(
    JSON.stringify({
      iss: sa.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token",
      iat: now,
      exp: now + 3600,
    })
  )}`;
  const pem = sa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey(
    "pkcs8",
    der,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned)));
  const assertion = `${unsigned}.${b64url(sig)}`;
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }),
  });
  const data = await res.json().catch(() => null);
  if (!res.ok || !data?.access_token) {
    throw new Error(`FCM auth failed (HTTP ${res.status}): ${data?.error_description || data?.error || "no detail"}`);
  }
  return String(data.access_token);
}

async function send(token: string, projectId: string, bearer: string, title: string, body: string, data: Record<string, string>) {
  const res = await fetch(`https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`, {
    method: "POST",
    headers: { Authorization: `Bearer ${bearer}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      message: {
        token,
        notification: { title, body },
        data,
        android: {
          priority: "HIGH",
          ttl: "3600s",
          notification: {
            channel_id: CHANNEL,
            sound: "default",
            default_vibrate_timings: true,
            notification_priority: "PRIORITY_MAX",
            visibility: "PUBLIC",
          },
        },
      },
    }),
  });
  const text = await res.text();
  let parsed: any = null;
  try { parsed = JSON.parse(text); } catch { /* keep raw */ }
  const dead = res.status === 404 || (parsed?.error?.status === "NOT_FOUND") ||
    String(parsed?.error?.details?.[0]?.errorCode || "") === "UNREGISTERED";
  return { ok: res.ok, status: res.status, dead, error: res.ok ? "" : (parsed?.error?.message || text.slice(0, 200)) };
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ ok: false, error: "Method not allowed" }, 405);

  if (!SUPABASE_URL || !SERVICE_KEY) return json({ ok: false, error: "Supabase service credentials missing" }, 500);

  /* Only the database trigger (which carries the project's own service key) may call this. */
  const auth = String(req.headers.get("authorization") || "");
  const bearer = auth.toLowerCase().startsWith("bearer ") ? auth.slice(7).trim() : "";
  if (!bearer || bearer !== SERVICE_KEY) return json({ ok: false, error: "Unauthorized" }, 401);

  const admin = createClient(SUPABASE_URL, SERVICE_KEY);
  const sa = await serviceAccount(admin);
  if (!sa) return json({ ok: false, error: "The Firebase service account is not stored in app_secrets yet" }, 500);

  const body = await req.json().catch(() => ({} as Record<string, unknown>));
  const type = String((body as any).type || "").toUpperCase();
  const record: Record<string, any> = (body as any).record || {};
  const previous: Record<string, any> = (body as any).old_record || {};

  const money = (v: unknown) => {
    const n = Number(v);
    return Number.isFinite(n) ? (Math.round(n * 100) / 100).toString() : "0";
  };
  const purchaseId = String(record.purchase_id || "");
  const book = String(record.book_title || "Ebook");
  const buyer = String(record.customer_name || "Customer");
  const amount = money(record.price);

  let title = "";
  let text = "";
  if (type === "INSERT") {
    title = `New Order: \u20B9${amount}`;
    text = `Order #${purchaseId} \u00B7 ${book} (${buyer})`;
  } else if (type === "UPDATE") {
    const nowPaid = String(record.payment_status || "").toLowerCase() === "paid";
    const wasPaid = String(previous.payment_status || "").toLowerCase() === "paid";
    if (!nowPaid || wasPaid) return json({ ok: true, skipped: "no payment change" });
    title = `Payment Received: \u20B9${amount}`;
    text = `Order #${purchaseId} verified \u00B7 ${book} (${buyer})`;
  } else if (type === "TEST") {
    title = "Test alert";
    text = "Push is wired up. This one arrived through Play Services.";
  } else {
    return json({ ok: true, skipped: `event ${type || "unknown"}` });
  }

  const { data: rows, error: tokenErr } = await admin.from("device_tokens").select("token");
  if (tokenErr) return json({ ok: false, error: `Token table: ${tokenErr.message}` }, 500);
  const tokens = (rows || []).map((r: any) => String(r.token || "")).filter((t: string) => t.length > 20);
  if (!tokens.length) return json({ ok: false, error: "No device tokens registered yet" }, 200);

  const fcmToken = await accessToken(sa);
  const results: any[] = [];
  for (const token of tokens) {
    try {
      const r = await send(token, sa.project_id, fcmToken, title, text, {
        purchase_id: purchaseId,
        kind: type === "INSERT" ? "order" : "payment",
      });
      if (r.dead) await admin.from("device_tokens").delete().eq("token", token);
      results.push({ ok: r.ok, status: r.status, removed: r.dead, error: r.error });
    } catch (e) {
      results.push({ ok: false, error: String(e) });
    }
  }
  return json({ ok: results.some((r) => r.ok), sent: results.length, results });
});
