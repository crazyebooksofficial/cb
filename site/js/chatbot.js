/* =========================================================
   CRAZY E-BOOK - CUSTOM CHATBOT (v3, 2026-11-10)
   Floating "Ask" assistant -> full dark chat screen with
   orange quick-topic chips (Tia-style reference from owner).
   Rule-based bot: answers come from the live site store
   (STORE.books / STORE config) and fixed site info. With the
   on-screen disclosure, the chat transcript is also sent to the
   team's private Telegram channel through our own edge function.

   Owner-tunable settings are at the top:
   - AVATAR_URL: bot image. Drop the chatbot image at this
     path (or change the path). Falls back to AVATAR_EMOJI.
   - BOT_NAME / BUTTON_LABEL: displayed name + button text.
   ========================================================= */
(function () {
  "use strict";

  var CONFIG = {
    botName: "Crazy Bot",
    buttonLabel: "Ask",
    avatarUrl: "uploads/images/chatbot-avatar-pop.webp",
    avatarEmoji: "CE",
    greetingTitle: "Hello there!",
    greetingSub: "Ask me a question or two!",
    disclosure: "This chat is sent to the support team.",
    relayUrl: "https://ikrrdcyoeyzwedebgzbn.supabase.co/functions/v1/send-chat-telegram",
    supportContacts: [
      { label: "Request a call", call: true }
    ]
  };

  /* Recognized buyer (paid order verified by its own access token, name
     returned by the server for that order). Used only as a display label
     for the disclosed support forwarding; never proof of identity. */
  var buyerName = null;
  var lookupState = "idle";
  var lookupCbs = [];
  function afterLookup(cb) { if (lookupState === "done") cb(); else lookupCbs.push(cb); }
  function detectBuyer(done) {
    try {
      if (typeof getStoredPurchaseReferences !== "function" || typeof SUPABASE_URL === "undefined" || typeof SUPABASE_ANON_KEY === "undefined") return done();
      var refs = getStoredPurchaseReferences() || [];
      if (!refs.length) return done();
      var finished = false, pending = refs.length;
      var to = setTimeout(function () { if (!finished) { finished = true; done(); } }, 6000);
      function finish() { if (finished) return; finished = true; clearTimeout(to); done(); }
      refs.forEach(function (ref) {
        fetch(SUPABASE_URL + "/rest/v1/rpc/get_customer_purchase_name", {
          method: "POST",
          headers: { "apikey": SUPABASE_ANON_KEY, "Authorization": "Bearer " + SUPABASE_ANON_KEY, "Content-Type": "application/json" },
          body: JSON.stringify({ p_purchase_id: ref.purchaseId, p_access_token: ref.accessToken })
        }).then(function (r) { return r.ok ? r.json() : []; }).then(function (rows) {
          var row = rows && rows[0];
          if (!finished && row && row.payment_status === "Paid" && row.customer_name) {
            buyerName = String(row.customer_name).replace(/\s+/g, " ").trim().slice(0, 60);
            finish();
          } else if (--pending === 0) finish();
        }).catch(function () { if (--pending === 0) finish(); });
      });
    } catch (e) { done(); }
  }

  /* Start the one lookup early (at chat open) so the name is usually
     resolved before the first message goes out. Callbacks fire in the
     order registered, so relay order stays start -> user -> bot. */
  var lookupStarted = false;
  var startFlushed = false;
  function startLookup() {
    if (lookupStarted) return;
    lookupStarted = true;
    lookupState = "running";
    detectBuyer(function () {
      lookupState = "done";
      var cbs = lookupCbs; lookupCbs = [];
      cbs.forEach(function (cb) { try { cb(); } catch (e) {} });
    });
  }

  /* ---------- tiny helpers ---------- */
  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = text;
    return n;
  }
  function store() {
    try { return (typeof STORE !== "undefined" && STORE) ? STORE : null; } catch (e) { return null; }
  }
  function activeBooks() {
    var st = store();
    var list = st && Array.isArray(st.books) ? st.books : [];
    var hidden = (typeof isHiddenEdition === "function") ? isHiddenEdition : function () { return false; };
    return list.filter(function (b) { return b && b.status !== "inactive" && !hidden(b); });
  }
  function fmtPrice(v) {
    var n = Number(v) || 0;
    if (n === 0) return "Free";
    var r = Math.round((n + Number.EPSILON) * 100) / 100;
    return "\u20B9" + (Number.isInteger(r) ? String(r) : r.toFixed(2));
  }
  function norm(s) { return String(s || "").toLowerCase().replace(/\s+/g, " ").trim(); }

  /* ---------- transcript relay (disclosed to the visitor) ----------
     Full-fidelity within bounds: bot answers are split into ordered
     chunks instead of truncated, failed sends retry a bounded number
     of times, the server deduplicates by event id, and the visitor
     sees a note if forwarding cannot deliver. Chat always keeps
     working locally. */
  var sessionId = (function () {
    try {
      var sid = sessionStorage.getItem("cecbSid");
      if (!sid) {
        sid = "s" + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
        sessionStorage.setItem("cecbSid", sid);
      }
      return sid;
    } catch (e) { return "s" + Date.now().toString(36) + Math.random().toString(36).slice(2, 8); }
  })();
  var relayStarted = false;
  var relaySeq = 0;
  var relayQueue = [];
  var relayBusy = false;
  var relayWarned = false;
  var RELAY_CHUNK = 550;
  var RELAY_MAX_TRIES = 3;

  function relayNote(text) {
    if (relayWarned) return;
    var msgs = document.getElementById("cecbMsgs");
    if (!msgs) return;
    relayWarned = true;
    msgs.appendChild(el("div", "cecb-note", text));
    msgs.scrollTop = msgs.scrollHeight;
  }

  function chunkText(text) {
    var t = String(text || "");
    var parts = [];
    while (t.length > RELAY_CHUNK) {
      var cut = t.lastIndexOf("\n", RELAY_CHUNK);
      if (cut < RELAY_CHUNK / 2) cut = RELAY_CHUNK;
      parts.push(t.slice(0, cut));
      t = t.slice(cut).replace(/^\n+/, "");
    }
    if (t) parts.push(t);
    return parts.length ? parts : [""];
  }

  function relay(kind, text) {
    if (!CONFIG.relayUrl) return;
    var parts = chunkText(text);
    for (var i = 0; i < parts.length; i++) {
      relayQueue.push({
        id: sessionId + "-" + (++relaySeq),
        kind: kind,
        part: i + 1,
        total: parts.length,
        text: parts[i],
        tries: 0
      });
    }
    flushRelay();
  }

  function flushRelay() {
    if (relayBusy || !relayQueue.length) return;
    relayBusy = true;
    var ev = relayQueue[0];
    var headers = { "Content-Type": "application/json" };
    if (typeof SUPABASE_ANON_KEY !== "undefined" && SUPABASE_ANON_KEY) {
      headers["Authorization"] = "Bearer " + SUPABASE_ANON_KEY;
      headers["apikey"] = SUPABASE_ANON_KEY;
    }
    var done = false;
    function finish(ok, dropped) {
      if (done) return;
      done = true;
      if (ok && !dropped) {
        relayQueue.shift();
        relayWarned = false;
      } else if (dropped) {
        relayQueue.shift();
        relayNote("Support forwarding has hit its limit for now, so some messages may not reach the team. Your chat will keep working here.");
      } else {
        ev.tries++;
        if (ev.tries >= RELAY_MAX_TRIES) {
          relayQueue.shift();
          relayNote("Support forwarding is not working right now, so this chat is not reaching the team. Your chat will keep working here.");
        } else {
          relayBusy = false;
          setTimeout(flushRelay, 4000 * ev.tries);
          return;
        }
      }
      relayBusy = false;
      if (relayQueue.length) flushRelay();
    }
    var timer = setTimeout(function () { finish(false); }, 9000);
    try {
      fetch(CONFIG.relayUrl, {
        method: "POST",
        headers: headers,
        body: JSON.stringify({
          event_id: ev.id,
          session_id: sessionId,
          kind: ev.kind,
          part: ev.part,
          total: ev.total,
          text: ev.text,
          customer: buyerName || undefined,
          page: location.pathname,
          ts: new Date().toISOString()
        })
      }).then(function (res) {
        res.json().catch(function () { return {}; }).then(function (data) {
          clearTimeout(timer);
          if (res.ok && data && data.ok) finish(true, !!data.dropped);
          else finish(false);
        });
      }).catch(function () { clearTimeout(timer); finish(false); });
    } catch (e) { clearTimeout(timer); finish(false); }
  }

  /* ---------- styles ---------- */
  var ORANGE = "var(--ne-primary,#22D3EE)";
  var CSS = `
  :root{--ne-base:#070B12;--ne-surface:#0E1622;--ne-elevated:#131D2B;--ne-border:rgba(34,211,238,.18);--ne-border-strong:rgba(34,211,238,.44);--ne-border-subtle:rgba(148,163,184,.18);--ne-text:#E6EDF7;--ne-muted:#94A3B8;--ne-ink:#070B12;--ne-primary:#22D3EE;--ne-primary-dim:rgba(34,211,238,.12);--ne-amber:#F59E0B;--ne-r-sm:8px;--ne-r-md:12px;--ne-r-lg:16px;--ne-r-xl:20px;--ne-r-pill:9999px;--ne-sp-2:8px;--ne-sp-3:12px;--ne-sp-4:16px;--ne-shadow-sm:0 2px 8px rgba(7,11,18,.55),0 0 10px rgba(34,211,238,.10);--ne-shadow-lg:0 14px 30px rgba(7,11,18,.75),0 0 20px rgba(34,211,238,.18);--ne-ring:0 0 0 2px var(--ne-base),0 0 0 4px var(--ne-primary);--ne-tap:44px}
  .cecb-fab{position:fixed !important;left:auto !important;right:12px;bottom:calc(82px + env(safe-area-inset-bottom));z-index:60;display:flex;align-items:center;gap:8px;min-height:var(--ne-tap);padding:6px 14px 6px 8px;border:1px solid var(--ne-border-strong);border-radius:var(--ne-r-pill);cursor:pointer;background:var(--ne-primary);color:var(--ne-ink);font:800 13.5px/1 'Plus Jakarta Sans',Inter,system-ui,sans-serif;box-shadow:var(--ne-shadow-sm);transition:transform .15s ease,box-shadow .15s ease}
  .cecb-fab:focus-visible,.cecb-panel :is(button,input):focus-visible{outline:2px solid var(--ne-primary);outline-offset:2px;box-shadow:var(--ne-ring)}
  .cecb-fab:active{transform:scale(.94)}
  .cecb-fab:hover{transform:translateY(-2px);box-shadow:var(--ne-shadow-lg)}
  .cecb-fab .cecb-fab-ava{width:28px;height:28px;border-radius:50%;background:var(--ne-surface);color:var(--ne-primary);border:1px solid var(--ne-border-strong);display:flex;align-items:center;justify-content:center;font-size:12px;font-weight:800;overflow:hidden;flex:none}
  .cecb-fab .cecb-fab-ava img{width:100%;height:100%;object-fit:cover;border-radius:50%}
  .cecb-fab .cecb-fab-label{letter-spacing:.2px}
  .cecb-panel{position:fixed;inset:0;z-index:65;display:flex;flex-direction:column;background:var(--ne-base);color:var(--ne-text);font-family:'Plus Jakarta Sans',Inter,system-ui,sans-serif;animation:cecb-pop .18s ease}
  .cecb-panel[hidden]{display:none}
  @keyframes cecb-pop{from{opacity:0;transform:translateY(14px)}to{opacity:1;transform:translateY(0)}}
  @media (min-width:1024px){.cecb-panel{inset:auto;right:12px;bottom:24px;width:400px;height:min(78vh,640px);border-radius:var(--ne-r-xl);overflow:hidden;border:1px solid var(--ne-border-strong);box-shadow:var(--ne-shadow-lg)}.cecb-fab{right:12px;bottom:calc(88px + env(safe-area-inset-bottom))}}
  .cecb-head{display:flex;align-items:center;gap:var(--ne-sp-3);padding:14px 14px 12px;background:var(--ne-surface);border-bottom:1px solid var(--ne-border);flex:none;padding-top:calc(14px + env(safe-area-inset-top))}
  .cecb-head .cecb-ava{width:44px;height:44px;border-radius:50%;background:var(--ne-elevated);color:var(--ne-primary);display:flex;align-items:center;justify-content:center;font-size:15px;font-weight:800;overflow:hidden;flex:none;border:1px solid var(--ne-border-strong);box-shadow:var(--ne-shadow-sm)}
  .cecb-head .cecb-ava img{width:100%;height:100%;object-fit:cover;border-radius:50%}
  .cecb-head .cecb-ht{flex:1;min-width:0}
  .cecb-head .cecb-ht b{display:block;font-size:16px;font-weight:800;color:var(--ne-text);letter-spacing:.1px}
  .cecb-head .cecb-ht span{display:block;font-size:12px;color:var(--ne-muted);margin-top:2px}
  .cecb-close{border:1px solid var(--ne-border-strong);background:var(--ne-elevated);color:var(--ne-text);min-width:var(--ne-tap);min-height:var(--ne-tap);width:var(--ne-tap);height:var(--ne-tap);border-radius:50%;cursor:pointer;font-size:15px;font-weight:800;line-height:1;flex:none}
  .cecb-close:active{transform:scale(.9)}
  .cecb-msgs{flex:1;overflow-y:auto;padding:14px 12px 8px;display:flex;flex-direction:column;gap:10px;background:var(--ne-base)}
  .cecb-day{align-self:center;font-size:11.5px;color:var(--ne-muted);margin:2px 0 4px;display:flex;align-items:center;gap:10px}
  .cecb-day::before,.cecb-day::after{content:"";width:56px;height:1px;background:var(--ne-border-subtle)}
  .cecb-row{display:flex;gap:8px;align-items:flex-end;max-width:100%}
  .cecb-row.cecb-user{justify-content:flex-end}
  .cecb-mini{width:28px;height:28px;border-radius:50%;background:var(--ne-elevated);color:var(--ne-primary);border:1px solid var(--ne-border-strong);display:flex;align-items:center;justify-content:center;font-size:11px;font-weight:800;overflow:hidden;flex:none}
  .cecb-mini img{width:100%;height:100%;object-fit:cover}
  .cecb-bub{max-width:82%;padding:10px 13px;border-radius:var(--ne-r-lg);font-size:13.5px;line-height:1.5;color:var(--ne-text);background:var(--ne-elevated);border:1px solid var(--ne-border);border-bottom-left-radius:5px;white-space:pre-line;word-break:break-word;box-shadow:var(--ne-shadow-sm)}
  .cecb-row.cecb-user .cecb-bub{background:var(--ne-primary);border-color:var(--ne-primary);color:var(--ne-ink);font-weight:700;border-bottom-left-radius:var(--ne-r-lg);border-bottom-right-radius:5px}
  .cecb-bub .cecb-act{display:inline-flex;align-items:center;min-height:var(--ne-tap);margin-top:8px;margin-right:6px;padding:0 14px;border:1px solid var(--ne-border-strong);border-radius:var(--ne-r-pill);background:var(--ne-surface);color:var(--ne-primary);font:800 12px 'Plus Jakarta Sans',Inter,system-ui,sans-serif;cursor:pointer}
  .cecb-bub .cecb-act:active{transform:scale(.94)}
  .cecb-typing{display:inline-flex;gap:4px;padding:4px 2px}
  .cecb-typing i{width:6px;height:6px;border-radius:50%;background:var(--ne-muted);animation:cecb-b 1s infinite}
  .cecb-typing i:nth-child(2){animation-delay:.15s}.cecb-typing i:nth-child(3){animation-delay:.3s}
  @keyframes cecb-b{0%,60%,100%{transform:translateY(0);opacity:.5}30%{transform:translateY(-4px);opacity:1}}
  .cecb-chips{display:flex;flex-wrap:wrap;gap:6px;max-height:148px;overflow-y:auto;padding:8px 12px 6px;flex:none;background:var(--ne-surface);border-top:1px solid var(--ne-border)}
  .cecb-chip{flex:1 1 auto;min-height:var(--ne-tap);text-align:center;border:1px solid var(--ne-border-strong);background:var(--ne-elevated);color:var(--ne-text);border-radius:var(--ne-r-md);padding:8px 12px;font:700 12.5px 'Plus Jakarta Sans',Inter,system-ui,sans-serif;cursor:pointer;transition:border-color .15s ease,color .15s ease}
  .cecb-chip:hover{border-color:var(--ne-primary);color:var(--ne-primary)}
  .cecb-chip:active{transform:scale(.94)}
  .cecb-note{align-self:center;max-width:92%;text-align:center;font-size:11px;line-height:1.45;color:var(--ne-muted);background:var(--ne-elevated);border:1px solid var(--ne-border);border-radius:var(--ne-r-md);padding:6px 10px;margin:2px 0 4px}
  .cecb-privacy{flex:none;text-align:center;font-size:10.5px;line-height:1.4;color:var(--ne-muted);background:var(--ne-surface);padding:6px 14px 4px}
  .cecb-input{display:flex;gap:8px;align-items:center;padding:10px 12px calc(12px + env(safe-area-inset-bottom));background:var(--ne-surface);border-top:1px solid var(--ne-border);flex:none}
  .cecb-input input{flex:1;min-width:0;min-height:var(--ne-tap);border:1px solid var(--ne-border-strong);border-radius:var(--ne-r-md);padding:10px 12px;font:500 14px 'Plus Jakarta Sans',Inter,system-ui,sans-serif;background:var(--ne-elevated);color:var(--ne-text);outline:none}
  .cecb-input input::placeholder{color:var(--ne-muted)}
  .cecb-send{border:1px solid var(--ne-primary);background:var(--ne-primary);color:var(--ne-ink);border-radius:var(--ne-r-md);font:800 13px 'Plus Jakarta Sans',Inter,system-ui,sans-serif;cursor:pointer;min-height:var(--ne-tap);padding:0 16px;flex:none}
  .cecb-send:active{transform:scale(.94)}
  @media (prefers-reduced-motion:reduce){.cecb-fab,.cecb-panel,.cecb-typing i,.cecb-chip{animation:none !important;transition-duration:0.01ms !important}}
  `;

  /* ---------- avatar (image with emoji fallback) ---------- */
  function avatarNode(cls) {
    var wrap = el("span", cls);
    var img = new Image();
    img.alt = "";
    img.onerror = function () { img.remove(); wrap.textContent = CONFIG.avatarEmoji; };
    img.src = CONFIG.avatarUrl;
    wrap.appendChild(img);
    return wrap;
  }

  /* ---------- knowledge: answers from the live store + fixed site info ----------
     v201 (Akki): FAQ + policy + Hinglish understanding + recommender + search.
     No outside AI. Never prints Drive/file links; "Free sample" and "Buy" buttons
     reuse the site's own sample link and buy flow. Prices/sale come from STORE and SALE. */
  var ctx = { flow: null, course: "" };
  var CAT_BCA = "BCA & College Subjects";
  function saleInfo() {
    try {
      if (typeof SALE !== "undefined" && SALE && SALE.pct) {
        var mo = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
        var f = function (ms) { var d = new Date(ms + 5.5 * 3600000); return d.getUTCDate() + " " + mo[d.getUTCMonth()]; };
        var last = f(Number(SALE.end) - 1000);
        var now = Date.now();
        return { pct: SALE.pct, from: f(SALE.start), to: last, on: now >= SALE.start && now < SALE.end };
      }
    } catch (e) {}
    return null;
  }
  function saleLine() {
    var s = saleInfo();
    if (!s) return "";
    return s.on ? "Winter Sale: " + s.pct + "% off every book (" + s.from + " to " + s.to + "), applied automatically at checkout."
                : "The Winter Sale runs " + s.from + " to " + s.to + " (" + s.pct + "% off).";
  }
  function canon(s) {
    var t = " " + norm(s).replace(/[^a-z0-9\u20B9&+\s]/g, " ").replace(/\s+/g, " ") + " ";
    [[/\b(kese|kaisey|kesey|kaisay)\b/g, "kaise"], [/\b(kru|krun|karun|karu|krna|karna|krte|karte|karein|krein|kre)\b/g, "kar"],
     [/\b(nhi|nahin|nhin|nai|nahii|nhi)\b/g, "nahi"], [/\b(rhi|rha|rhe|rahi|rahe)\b/g, "raha"], [/\b(khulti|khulta|khulna|khol|kholo|khul)\b/g, "khul"],
     [/\b(sasti|sasta|sastha|saste|sastey)\b/g, "sasta"], [/\b(kimat|keemat|kemat|rate|cost|daam|dam)\b/g, "price"], [/\b(kitne|kitni|kitna|ktna|kitnaa)\b/g, "kitna"],
     [/\b(payement|paymnt|pemnt|paymt|paise|paisa|rupay|rupaye|rupees)\b/g, "payment"], [/\b(kharidna|kharidu|kharide|kharid|khareed|buy)\b/g, "kharid"],
     [/\b(milegi|milega|milenge|aayegi|ayegi|aayega|ayega|aati)\b/g, "milega"], [/\b(kab|kb)\b/g, "kab"], [/\b(kahan|kaha|kahaan|kidhar)\b/g, "kahan"],
     [/\b(hindi|hindhi)\b/g, "hindi"], [/\b(ebook|e book|e-book|kitab|kitaab|books|book)\b/g, "book"], [/\b(wapas|vapas|vapis|wapis)\b/g, "wapas"],
     [/\b(bhejo|bhejna|bhej do|bhejde|send)\b/g, "bhej"], [/\b(dikhao|dikha|dikhado|batao|bata|btao|show)\b/g, "dikhao"]
    ].forEach(function (p) { t = t.replace(p[0], p[1]); });
    return t.replace(/\s+/g, " ").trim();
  }
  function has(q, re) { return re.test(q); }
  function shortTitle(b, n) {
    var t = String(b.editionTitle || b.title || "").replace(/\s*\((English|Hindi)\)\s*$/i, "");
    return t.length > n ? t.slice(0, n - 1).trim() + "..." : t;
  }
  function pricePart(b) {
    var p = Number(b.price) || 0, m = Number(b.mrp) || 0;
    return p === 0 ? "Free" : fmtPrice(p) + (m > p ? " (MRP " + fmtPrice(m) + ")" : "");
  }
  function bookLine(b) {
    var s = shortTitle(b, 60) + " - " + pricePart(b);
    var l = editionLangs(b);
    if (l) s += " [" + l + "]";
    return s;
  }
  function editionLangs(b) {
    var g = String(b.editionGroup || "");
    if (!g) return "";
    var langs = [];
    activeBooks().forEach(function (x) { if (String(x.editionGroup || "") === g && x.editionLang && langs.indexOf(x.editionLang) < 0) langs.push(x.editionLang); });
    return langs.length > 1 ? langs.join(" + ") : "";
  }
  function uniqEditions(list) {
    var seen = {}, out = [];
    list.forEach(function (b) {
      var g = String(b.editionGroup || "");
      if (g) { if (seen[g]) return; seen[g] = 1; }
      out.push(b);
    });
    return out;
  }
  function bookActions(list, withDetails) {
    var acts = [];
    list.forEach(function (b, i) {
      var nm = shortTitle(b, 20);
      if (withDetails) acts.push({ label: "Details", id: b.id });
      if (sampleHref(b)) acts.push({ label: "Free sample" + (list.length > 1 ? ": " + nm : ""), sample: b.id });
      acts.push({ label: "Buy" + (list.length > 1 ? ": " + nm : " now"), buy: b.id });
    });
    return acts;
  }
  function sampleHref(b) {
    try { if (typeof bookSampleHref === "function") return bookSampleHref(b); } catch (e) {}
    return "";
  }
  function supportActions() {
    var st = store() || {};
    var a = [{ label: "Request a WhatsApp chat", wa: true }, { label: "Request a call", call: true }];
    a.push({ label: "Instagram DM", url: "https://ig.me/m/crazyebooks.official" });
    return a;
  }
  function searchBooks(q) {
    var books = activeBooks();
    var stop = ["book", "price", "kitna", "hai", "ka", "ki", "ke", "kaisa", "dikhao", "chahiye", "the", "is", "of", "for", "kya", "me", "mein", "mujhe", "ek", "aur", "kar", "do", "ko", "se", "wali", "wala", "plan", "day", "free", "sample", "buy", "kharid", "link", "bhej", "payment", "i", "want", "need", "a", "to"];
    var words = canon(q).split(" ").filter(function (w) { return w.length > 1 && stop.indexOf(w) < 0; });
    if (!words.length) return [];
    var scored = books.map(function (b) {
      var title = norm(b.title + " " + (b.editionTitle || ""));
      var hay = norm([b.title, b.editionTitle, b.category, (b.subjects || []).join(" "), b.summary].join(" "));
      var score = 0, hit = 0;
      words.forEach(function (w) {
        if (title.indexOf(w) !== -1) { score += 3; hit++; }
        else if (hay.indexOf(w) !== -1) { score += 1; hit++; }
      });
      if (hit === words.length) score += 2;
      return { b: b, s: score, hit: hit };
    }).filter(function (x) { return x.s > 0; });
    scored.sort(function (a, z) { return z.s - a.s || (Number(a.b.price) || 0) - (Number(z.b.price) || 0); });
    var minHit = Math.max(1, Math.ceil(words.length / 2));
    return uniqEditions(scored.filter(function (x) { return x.hit >= minHit; }).map(function (x) { return x.b; })).slice(0, 3);
  }
  function categoriesList() {
    var map = {};
    activeBooks().forEach(function (b) { var c = b.category || "Other"; map[c] = (map[c] || 0) + 1; });
    return Object.keys(map).map(function (c) { return c + " (" + map[c] + ")"; });
  }
  function reply(text, acts) { return { text: text, actions: acts || [] }; }
  function topicActions() {
    return [{ label: "Suggest a book", say: "Suggest a book for me" }, { label: "Under Rs 49", say: "Under 49" }, { label: "Offers", say: "Offers" }];
  }
  function showBooks(head, list, tail, extraActs) {
    var acts = bookActions(list, list.length === 1);
    return reply(head + "\n" + list.map(bookLine).join("\n") + (tail ? "\n\n" + tail : ""), acts.concat(extraActs || []));
  }

  /* ----- fixed FAQ answers ----- */
  function howToBuy() {
    return "Buying is easy:\n1. Open a book and tap Buy Now\n2. Pay by UPI (scan the QR or use the UPI ID)\n3. After you pay, we approve the order\n4. Once approved, the book opens in My Library\n" + saleLine() + "\n\nWhich book do you want to buy? Type its name and I will show the buy button.";
  }
  function whenWhere() {
    return "Your book appears in My Library after the payment is approved (Library in the bottom bar). Tap 'Open Ebook' next to your order there. Approval can take a little time.\n\nIf your Library is empty or the order is Pending, please wait a bit. If it still does not show, send a request.";
  }
  function linkProblem() {
    return "If a link or PDF will not open, try this:\n1. Check in My Library that your order is approved\n2. Tap 'Open Ebook' in the Library\n3. If it does not open on your phone, open it in Chrome or use a PDF viewer app\n\nIf there is still a problem, you can get a replacement. Send a request and we will check and give you a new link.";
  }
  function policyText() {
    return "This is a digital product, so there are no refunds after payment. You can see a Free Sample of every book before you buy. If there is a problem with a book's link or file, a replacement is given.\n\nWould you like to see a free sample?";
  }
  function languageText() {
    var n = {}, both = 0;
    activeBooks().forEach(function (b) { if (b.editionGroup) n[b.editionGroup] = 1; });
    both = Object.keys(n).length;
    return "Many books come in both Hindi and English (" + both + " books have both editions). The book card has a language option, and each language has its own Free Sample.\n\nWhich book do you want in Hindi or English? Type its name.";
  }
  function offersText() {
    var out = [];
    var sl = saleLine();
    if (sl) out.push(sl);
    try {
      if (typeof bookPairs !== "undefined" && Array.isArray(bookPairs) && typeof bookById === "function") {
        var seen = {}, k = 0;
        bookPairs.forEach(function (p) {
          var main = bookById(p.main), bolt = bookById(p.bolt);
          if (main && bolt && !seen[p.bolt] && k < 3 && !(main.editionGroup && main.editionGroup === bolt.editionGroup)) {
            seen[p.bolt] = 1;
            var save = Math.min(Number(p.discount) || 0, Number(bolt.price) || 0);
            if (save > 0) { out.push("Combo: " + shortTitle(main, 44) + " + " + shortTitle(bolt, 44) + " for \u20B9" + save + " off."); k++; }
          }
        });
      }
    } catch (e) {}
    out.push("Refer offer: send a friend to us and you both get \u20B910 off a book. Send a request to claim it.");
    out.push("Pick any 3 books and get 10% off (this offer cannot be combined with other offers).");
    if (!out.length) out.push("There is no separate offer live right now. Books start at \u20B9" + minPrice() + ".");
    return out.join("\n") + "\n\nAll deals are in the Offers section. Type a book name if you want one.";
  }
  function minPrice() {
    var m = Infinity;
    activeBooks().forEach(function (b) { var p = Number(b.price) || 0; if (p > 0 && p < m) m = p; });
    return isFinite(m) ? m : 9;
  }

  /* ----- recommender ----- */
  var NEED_CATS = {
    coding: ["Programming language", "Web and App Development"],
    comics: ["Programming Comic's"],
    self: ["Self Improvement", "Career and Placement"],
    notes: []
  };
  function courseCats(course) {
    var c = course;
    if (/bca|bsc|college|semester|sem|viva|practical/.test(c)) return [CAT_BCA];
    if (/mca|nimcet|entrance/.test(c)) return [CAT_BCA];
    if (/cuet/.test(c)) return ["CUET Preparation"];
    return ["Computer Basics and Office"];
  }
  function recommend(course, need) {
    var cats = need === "notes" ? courseCats(course) : NEED_CATS[need] || [];
    var words = canon(course).split(" ").filter(function (w) { return w.length > 2 && ["bca", "the", "sem", "semester", "course", "mein", "main", "hoon", "hu"].indexOf(w) < 0; });
    var pool = activeBooks().filter(function (b) { return cats.indexOf(b.category) !== -1; });
    pool = pool.map(function (b) {
      var hay = norm(b.title + " " + (b.subjects || []).join(" "));
      var s = 0; words.forEach(function (w) { if (hay.indexOf(w) !== -1) s += 2; });
      if (/english/i.test(b.editionLang || "")) s += 1;
      return { b: b, s: s };
    });
    pool.sort(function (a, z) { return z.s - a.s || (Number(a.b.price) || 0) - (Number(z.b.price) || 0); });
    return uniqEditions(pool.map(function (x) { return x.b; })).slice(0, 3);
  }
  function startRecommend() {
    ctx.flow = { step: "course" };
    return reply("Sure! First tell me, which course or semester are you in?",
      [{ label: "BCA", say: "BCA" }, { label: "MCA / NIMCET", say: "MCA NIMCET" }, { label: "CUET", say: "CUET" }, { label: "Self learning", say: "Self learning" }]);
  }
  function askNeed() {
    ctx.flow = { step: "need" };
    return reply("Okay. What do you need?",
      [{ label: "Notes / exam prep", say: "Notes" }, { label: "Coding", say: "Coding" }, { label: "Comics", say: "Comics" }, { label: "Self improvement", say: "Self improvement" }]);
  }
  function needFrom(q) {
    if (/note|exam|viva|practical|paper|prep|syllabus|semester/.test(q)) return "notes";
    if (/cod|program|python|java|web|app|dev/.test(q)) return "coding";
    if (/comic|story|bolt/.test(q)) return "comics";
    if (/self|improv|motiv|habit|focus|confidence|career/.test(q)) return "self";
    return "";
  }
  function flowStep(q) {
    var f = ctx.flow;
    if (!f) return null;
    if (f.step === "course") {
      if (q.length > 40 || /payment|refund|offer|support|sample|link|kaise/.test(q)) { ctx.flow = null; return null; }
      ctx.course = q;
      var n = needFrom(q);
      if (n && /note|exam|coding|comic|self/.test(q)) return finishRecommend(n);
      return askNeed();
    }
    if (f.step === "need") {
      var nd = needFrom(q);
      if (!nd) { if (/payment|refund|offer|support|link/.test(q)) { ctx.flow = null; return null; } return reply("Just pick one option: notes, coding, comics or self improvement.",
        [{ label: "Notes / exam prep", say: "Notes" }, { label: "Coding", say: "Coding" }, { label: "Comics", say: "Comics" }, { label: "Self improvement", say: "Self improvement" }]); }
      return finishRecommend(nd);
    }
    return null;
  }
  function finishRecommend(need) {
    ctx.flow = null;
    var list = recommend(ctx.course, need);
    if (!list.length) return reply("I could not find a book for that combination. Try another option or send a request.", supportActions());
    return showBooks("These " + list.length + " books should suit you:", list, "Would you like to see a free sample or get the buy link?");
  }

  /* ---------- small talk ---------- */
  function smallTalk(q) {
    var t = q.replace(/\b(please|plz|pls|ji|bhai|yaar|bro|sir|mam|madam)\b/g, " ").replace(/\s+/g, " ").trim();
    var nudge = " Pick a book below or type its name.";
    if (/^(good|great|nice|cool|awesome|wow|super|badhiya|mast|accha|acha|achha|theek|thik|theek hai|thik hai|sahi|perfect|best|fine|shandar|bahut accha|very good|good job|well done|lovely|amazing)$/.test(t)) return reply("Great, glad to hear it! Ask me anything else you want to know." + nudge, topicActions());
    if (/^(ok|okay|okk+|k|kk|hmm+|hm+|ohh?|oh ok|alright|got it|samajh gaya|samjha|samajh gayi|done|ha ok|haan ok)$/.test(t)) return reply("Okay! Tell me if you need any more help." + nudge, topicActions());
    if (/^(yes|yeah|yep|yup|ya|yaa|haan|han|ha|hanji|haa|sure|of course|bilkul|y)$/.test(t)) return reply("Sure! Pick an option below, or type your question.", topicActions());
    if (/^(no|nope|nah|na|nahi|nahi chahiye|no thanks|not now|abhi nahi|mat)$/.test(t)) return reply("No problem! Ask whenever you need." + nudge, topicActions());
    if (/^(bye|goodbye|good bye|byee+|tata|alvida|see you|cya|ok bye|chalo bye|chalta hu|chalta hoon|good night|gn|shubh ratri|take care)$/.test(t)) return reply("Bye! See you again. Happy reading!", []);
    if (/^(good morning|gm|good afternoon|good evening|suprabhat|namaskar|salam|assalamualaikum|ram ram|jai shree ram|sat sri akal|radhe radhe)$/.test(t)) return reply("Hello! I am " + CONFIG.botName + ". Ask me about books, prices, offers or payment.", topicActions());
    if (/(kaise ho|kaisa hai|kaisi ho|how are you|how r u|hows it going|kya haal|kya hal|sab theek|whats up|wassup|kya chal raha)/.test(t)) return reply("I am doing well, thank you! How can I help you?" + nudge, topicActions());
    if (/(what can you do|kya kar sakte|kya kar skte|tum kya kar|aap kya kar|tumse kya|help me|madad|help karo|help chahiye|kya kya)/.test(t) && !/support/.test(t)) return reply("I can suggest books, tell you prices and offers, show free samples, and help with payment and downloads. Ask me anything.", topicActions());
    if (/^(sorry|maaf|my bad|oops|galti)$/.test(t)) return reply("No problem! What do you need?", topicActions());
    if (/^(lol|haha+|hehe+|hihi|lmao|funny|mazak|mazaak)$/.test(t)) return reply("Haha! Shall we find a good book now?", topicActions());
    if (/^(test|testing|check|ping|\?+|\.+|!+)$/.test(t)) return reply("I am here! Pick a topic below or type your question.", topicActions());
    if (/(i love|love you|love it|pyar|like you|you are good|tum acche|tum achhe)/.test(t) && t.split(" ").length <= 4) return reply("Thank you, that is nice to hear! What else can I help with?" + nudge, topicActions());
    return null;
  }

  /* ---------- intent engine ---------- */
  function answer(raw) {
    var q = canon(raw);
    if (!q) return reply("Type something and I will answer.");
    var fl = flowStep(q);
    if (fl) return fl;

    var st = smallTalk(q); if (st) return st;
    if (/\b(print|printout|prints|printed)\b/.test(q)) return reply("Yes, you can print it for your own personal study (as long as that book's terms allow it). Selling, sharing or uploading it is not allowed.", topicActions());
    if (/(phone|mobile|laptop|computer|pc|device|android|iphone|tablet).*(chal|work|khul|support|open|read|padh)/.test(q) && !/nahi/.test(q)) return reply("Yes, the ebooks open in common PDF readers on both phone and computer.", topicActions());
    if (/(file format|kis format|format kya|which format|kaunsa format|kaun sa format|pdf format)/.test(q)) return reply("Ebooks come as PDF files.", topicActions());
    if (/^(hi+|hello+|hey+|namaste|hola|yo|hii+|helo)\b/.test(q))
      return reply("Hello! I am " + CONFIG.botName + ". Ask me about books, prices, offers, payment or downloads. Need help choosing a book?", topicActions());
    if (/thank|shukriya|dhanyavad|thanks|thx/.test(q))
      return reply("No problem! Tell me if you need anything else. Want to see a free sample?", topicActions());
    if (/(kaun ho|who are you|tum kya|what are you|kya ho tum)/.test(q))
      return reply("I am " + CONFIG.botName + ", the Crazy E-Book helper. I help with books, prices, offers and using the site. Shall I suggest a book?", topicActions());

    if (/(refund|wapas|money back|return|cancel|replace|replacement|badal)/.test(q)) return reply(policyText(), [{ label: "Free samples", say: "Show free sample" }].concat(supportActions().slice(0, 1)));
    if (/(link|pdf|file|book|order|library).*(nahi khul|nahi raha khul|khul nahi|not open|error|kharab|corrupt|nahi aa|nahi mil|nahi dikh|download nahi|problem|issue)|(nahi|not|cant|cannot).*(khul|open|download|mil|dikh)|\b(khul)\b.*\bnahi\b/.test(q)) return reply(linkProblem(), supportActions());
    if (/(refer|dost|friend|invite|dosto)/.test(q)) return reply("Refer offer: send a friend to Crazy E-Book. You and your friend both get \u20B910 off a book. To claim it, send a request below and the team will talk to you on WhatsApp and apply the offer. Do not forget to tell us your friend's name.", supportActions().slice(0, 1).concat(topicActions().slice(2)));
    if (/(offer|discount|coupon|code|deal|sale|combo|bundle)/.test(q) && !/bca/.test(q)) return reply(offersText(), topicActions().slice(0, 2));
    if (/(payment|pay|upi|qr|kaise kharid|kharid kaise|order kaise|how to buy|purchase)/.test(q) && !/nahi|failed|fail|deducted|kat/.test(q)) return reply(howToBuy(), topicActions().slice(0, 2));
    if (/(payment|pay).*(nahi|failed|fail|deducted|kat|pending|atka)/.test(q)) return reply("If the order shows Pending after payment, wait for approval. We check and approve it. If the money was deducted and the order does not show, send a request and keep your payment screenshot ready.", supportActions());
    if (/(language|bhasha|hindi|english)/.test(q)) {
      var lf = searchBooks(q.replace(/hindi|english|language|bhasha/g, " "));
      if (lf.length) return showBooks("I found these books:", lf, "You can choose Hindi or English on the book card. Want to see a free sample?");
      return reply(languageText());
    }
    if (/(milega|kab|kahan|delivery|deliver|download|access|library|open ebook|approve|order status|pending|where)/.test(q) && !/sample/.test(q)) return reply(whenWhere(), supportActions().slice(0, 1));
    var um = q.match(/(?:under|below|upto|tak|se kam|kam se kam|within)\s*(?:rs|\u20B9)?\s*(\d{1,4})|(?:rs|\u20B9)\s*(\d{1,4})\s*(?:se kam|tak|ke andar|under)|(\d{1,4})\s*(?:se kam|tak|ke andar|ke neeche)/);
    if (um || /(sasta|cheap|budget|muft|free book)/.test(q)) {
      var lim = um ? Number(um[1] || um[2] || um[3]) : 49;
      var pool = activeBooks().filter(function (b) { var p = Number(b.price) || 0; return p > 0 && p <= lim; });
      if (/(free book|muft)/.test(q)) pool = activeBooks().filter(function (b) { return !(Number(b.price) > 0); });
      if (!pool.length) return reply("I found no book under \u20B9" + lim + ". The cheapest book starts at \u20B9" + minPrice() + ". Which topic do you want?", topicActions());
      var byCat = {}, pick = [];
      pool.sort(function (a, z) { return (Number(a.price) || 0) - (Number(z.price) || 0); });
      uniqEditions(pool).forEach(function (b) { if (pick.length < 3 && !byCat[b.category]) { byCat[b.category] = 1; pick.push(b); } });
      return showBooks(pool.length + " books are under \u20B9" + lim + ". Some examples:", pick, "Type a topic and I will show its cheapest books. Want to see a free sample?");
    }
    if (/(bca|college|semester|sem\b|viva|practical)/.test(q) && !/suggest|recommend/.test(q)) {
      var bca = uniqEditions(activeBooks().filter(function (b) { return b.category === CAT_BCA; })).sort(function (a, z) { return (Number(a.price) || 0) - (Number(z.price) || 0); });
      if (bca.length) return showBooks("There are " + bca.length + " BCA and college books. Here are the first 3:", bca.slice(0, 3), "Which semester or subject do you need? Type its name and I will show the exact book.");
    }
    if (/(suggest|recommend|konsi|kaunsi|which book|kya padh|choose|help me|mujhe book chahiye|book chahiye|guide)/.test(q) && !searchBooks(q).length) return startRecommend();
    if (/(suggest|recommend|konsi|kaunsi|which book|kya padh|choose)/.test(q)) return startRecommend();
    if (/(sample|preview|try)/.test(q)) {
      var sf = searchBooks(q);
      if (sf.length) return showBooks("You can get a free sample of these books:", sf, "Want the buy link?");
      var withSample = activeBooks().filter(function (b) { return sampleHref(b); });
      var top = uniqEditions(withSample).slice(0, 3);
      if (/show|dikhao/.test(q) && top.length) return showBooks("Every book has a Free Sample you can view without buying. Some examples:", top, "Which book's sample do you want? Type its name.");
      return reply("Every book card has a 'Free Sample' button. It lets you view a sample PDF without buying. Which book's sample do you want? Type its name.", [{ label: "Show free sample", say: "Show free sample" }]);
    }
    if (/(support|contact|help|human|team|baat|call|phone|number|whatsapp|complaint|dikkat)/.test(q)) return reply("We are here to help. Send a request below and the team will talk to you on WhatsApp.", supportActions());
    if (/(kitni book|how many|total book|catalog|catalogue)/.test(q))
      return reply(activeBooks().length + " books are live right now. Categories: " + categoriesList().join(", ") + ".\n\nWhich topic do you want a book on?", topicActions());
    if (/(category|categories|kya kya|collection|sab book|all book|saari book|list)/.test(q))
      return reply("These are the categories: " + categoriesList().join(", ") + ".\n\nType a topic such as python or comics and I will show books.", topicActions());
    if (/\bprice\b|kitna/.test(q) && !searchBooks(q).length)
      return reply("Books start at \u20B9" + minPrice() + ", and most 30-day plans are \u20B949. " + saleLine() + "\n\nWhich book's price do you want? Type its name.", topicActions());

    var found = searchBooks(q);
    if (found.length) return showBooks(found.length === 1 ? "I found this book:" : "I found these books:", found, "Would you like to see a free sample or get the buy link?");

    if (q.split(" ").length <= 2 && q.length <= 14) return reply("I did not understand that. Pick a topic below, or type your full question, such as 'python book' or 'how do I pay'.", topicActions());
    return reply("I do not know a sure answer to this, so I will not guess. Tap 'Request a WhatsApp chat' below and the team will talk to you on WhatsApp.", supportActions());
  }

  /* ---------- call request flow ----------
     Third support option: the visitor leaves a 10-digit Indian mobile
     number; the team calls that number back. The number is stored in
     the Supabase call_requests table and, like the rest of the chat,
     relayed to the team's disclosed Telegram channel. */
  var callAwaiting = false;
  var callMode = "call";
  var callSaving = false;
  var lastCallNumber = null;
  var botSay = null; /* assigned inside init(), where addMsg lives */

  function normalizeIndianMobile(raw) {
    var d = String(raw || "").replace(/\D/g, "");
    if (d.length === 12 && d.indexOf("91") === 0) d = d.slice(2);
    else if (d.length === 11 && d.charAt(0) === "0") d = d.slice(1);
    return /^[6-9]\d{9}$/.test(d) ? d : null;
  }

  function saveCallRequest(digits) {
    var payload = {
      phone: "+91 " + digits,
      session_id: sessionId,
      page: location.pathname,
      customer_name: buyerName || null
    };
    if (typeof SUPABASE_URL === "undefined" || typeof SUPABASE_ANON_KEY === "undefined") return Promise.resolve(false);
    return new Promise(function (resolve) {
      var done = false;
      function finish(ok) { if (!done) { done = true; resolve(ok); } }
      var timer = setTimeout(function () { finish(false); }, 8000);
      try {
        fetch(SUPABASE_URL + "/rest/v1/call_requests", {
          method: "POST",
          headers: {
            "apikey": SUPABASE_ANON_KEY,
            "Authorization": "Bearer " + SUPABASE_ANON_KEY,
            "Content-Type": "application/json",
            "Prefer": "return=minimal"
          },
          body: JSON.stringify(payload)
        }).then(function (res) { clearTimeout(timer); finish(res.ok); })
          .catch(function () { clearTimeout(timer); finish(false); });
      } catch (e) { clearTimeout(timer); finish(false); }
    });
  }

  function handleCallNumber(t) {
    if (/^(cancel|band karo|rehne do|rehne\s*do|nahi|nope)$/i.test(t.trim())) {
      callAwaiting = false;
      botSay("Okay, the request is cancelled. I am here if you want to ask anything else.");
      return;
    }
    var digits = normalizeIndianMobile(t);
    if (!digits) {
      botSay("Hmm, that number does not look right. Send a 10-digit mobile number, like 98765 43210. Type 'cancel' to cancel.");
      return;
    }
    if (callSaving) {
      botSay("Your request is being saved. Please wait a moment.");
      return;
    }
    callAwaiting = false;
    if (digits === lastCallNumber) {
      botSay("This number is already saved. The team will " + (callMode === "whatsapp" ? "message you on WhatsApp" : "call you") + " soon on +91 " + digits + ".");
      return;
    }
    callSaving = true;
    saveCallRequest(digits).then(function (saved) {
      callSaving = false;
      if (!saved) {
        callAwaiting = true;
        botSay("The request could not be saved. Please send the number again after a little while, or contact us by Instagram DM.");
        return;
      }
      lastCallNumber = digits;
      relay("user", (callMode === "whatsapp" ? "WHATSAPP CHAT REQUEST: +91 " : "CALL REQUEST: +91 ") + digits);
      botSay("Done! Your number +91 " + digits + " is saved. The team will " + (callMode === "whatsapp" ? "message you on WhatsApp" : "call you") + " soon on this number.\nNeed any other help?");
    });
  }

  /* ---------- UI build ---------- */
  function init() {
    if (document.getElementById("cecbFab")) return;
    var style = el("style"); style.textContent = CSS; document.head.appendChild(style);

    var fab = el("button", "cecb-fab"); fab.id = "cecbFab"; fab.type = "button";
    fab.setAttribute("aria-label", "Ask " + CONFIG.botName + " - open chat");
    fab.appendChild(avatarNode("cecb-fab-ava"));
    fab.appendChild(el("span", "cecb-fab-label", CONFIG.buttonLabel));

    var panel = el("div", "cecb-panel"); panel.id = "cecbPanel"; panel.hidden = true;
    panel.setAttribute("role", "dialog"); panel.setAttribute("aria-label", CONFIG.botName + " chat");

    var head = el("div", "cecb-head");
    head.appendChild(avatarNode("cecb-ava"));
    var ht = el("div", "cecb-ht");
    ht.appendChild(el("b", null, CONFIG.greetingTitle));
    ht.appendChild(el("span", null, CONFIG.greetingSub));
    head.appendChild(ht);
    var closeBtn = el("button", "cecb-close", "\u2715"); closeBtn.type = "button"; closeBtn.setAttribute("aria-label", "Close chat");
    head.appendChild(closeBtn);

    var msgs = el("div", "cecb-msgs"); msgs.id = "cecbMsgs";

    var chips = el("div", "cecb-chips");
    [["Suggest a book", "Suggest a book for me"], ["Under Rs 49", "Under 49"], ["BCA bundle", "Show BCA books"], ["Show free sample", "Show free sample"], ["Payment", "How do I pay?"], ["Offers", "Offers"], ["Refer a friend", "I want to claim the refer offer"], ["Combos", "Show combo offers"], ["Download", "How do I download my book?"], ["Support", "Support"]].forEach(function (c) {
      var chip = el("button", "cecb-chip", c[0]); chip.type = "button";
      chip.addEventListener("click", function () { send(c[1]); });
      chips.appendChild(chip);
    });

    var inputBar = el("form", "cecb-input");
    var input = document.createElement("input");
    input.type = "text"; input.placeholder = "Type your message here!"; input.setAttribute("aria-label", "Type your message"); input.maxLength = 300;
    var sendBtn = el("button", "cecb-send", "Send"); sendBtn.type = "submit"; sendBtn.setAttribute("aria-label", "Send");
    inputBar.appendChild(input); inputBar.appendChild(sendBtn);

    var privacy = el("div", "cecb-privacy", CONFIG.disclosure);
    panel.appendChild(head); panel.appendChild(msgs); panel.appendChild(chips); panel.appendChild(privacy); panel.appendChild(inputBar);
    document.body.appendChild(fab); document.body.appendChild(panel);

    var greeted = false;
    function scrollDown() { msgs.scrollTop = msgs.scrollHeight; }
    function addDayDivider() {
      var d = new Date();
      var label = d.toLocaleDateString("en-US", { month: "short", day: "numeric" }) + ", " + d.toLocaleTimeString("en-US", { hour: "numeric", minute: "2-digit" });
      msgs.appendChild(el("div", "cecb-day", label));
    }
    function addMsg(text, fromUser, actions) {
      var row = el("div", "cecb-row" + (fromUser ? " cecb-user" : ""));
      if (!fromUser) row.appendChild(avatarNode("cecb-mini"));
      var bub = el("div", "cecb-bub", text);
      if (actions && actions.length) {
        actions.forEach(function (a) {
          var btn = el("button", "cecb-act", a.label); btn.type = "button";
          btn.addEventListener("click", function () {
            if (a.url) { window.open(a.url, "_blank", "noopener"); return; }
            if (a.call) { startCallRequest("call"); return; }
            if (a.wa) { startCallRequest("whatsapp"); return; }
            if (a.say) { send(a.say); return; }
            if (a.sample) {
              try { var sb = store().books.find(function (x) { return Number(x.id) === Number(a.sample); }); var sh = sb ? sampleHref(sb) : ""; if (sh) { window.open(sh, "_blank", "noopener"); return; } } catch (e) {}
              return;
            }
            if (a.buy) {
              try { if (typeof buyNow === "function") { buyNow(String(a.buy)); return; } if (typeof openBuyModal === "function") { openBuyModal(String(a.buy)); return; } } catch (e) {}
              return;
            }
            try {
              if (typeof openBookDetails === "function") { openBookDetails(String(a.id)); return; }
            } catch (e) {}
            var b = document.querySelector('[data-details-button="' + String(a.id).replace(/"/g, "") + '"]');
            if (b) b.click();
          });
          bub.appendChild(document.createElement("br"));
          bub.appendChild(btn);
        });
      }
      row.appendChild(bub); msgs.appendChild(row); scrollDown();
    }
    botSay = function (text) {
      addMsg(text, false);
      afterLookup(function () { relay("bot", text); });
    };
    var requestCallButton = document.getElementById("ceRequestCall");
    if (requestCallButton) requestCallButton.addEventListener("click", function () {
      open();
      if (!relayStarted) {
        relayStarted = true;
        afterLookup(function () { relay("start", ""); startFlushed = true; });
      }
      startCallRequest("call");
    });
    function startCallRequest(mode) {
      callMode = mode === "whatsapp" ? "whatsapp" : "call";
      callAwaiting = true;
      botSay(callMode === "whatsapp"
        ? "Sure! Type your 10-digit WhatsApp number here. The team will message you on that number on WhatsApp.\n(Type 'cancel' to cancel.)"
        : "Sure! Type your 10-digit mobile number here and the team will call you back soon on that number.\n(Type 'cancel' to cancel.)");
    }
    function botReply(userText) {
      var row = el("div", "cecb-row");
      row.appendChild(avatarNode("cecb-mini"));
      var bub = el("div", "cecb-bub");
      var dots = el("span", "cecb-typing"); dots.innerHTML = "<i></i><i></i><i></i>";
      bub.appendChild(dots); row.appendChild(bub); msgs.appendChild(row); scrollDown();
      setTimeout(function () {
        var ans = answer(userText);
        row.remove();
        addMsg(ans.text, false, ans.actions);
        afterLookup(function () { relay("bot", ans.text); });
      }, 500 + Math.random() * 400);
    }
    function send(text) {
      var t = String(text || "").trim();
      if (!t) return;
      if (!relayStarted) {
        relayStarted = true;
        startLookup();
        afterLookup(function () { relay("start", ""); relay("user", t); startFlushed = true; });
      } else if (!startFlushed) {
        afterLookup(function () { relay("user", t); });
      } else {
        relay("user", t);
      }
      addMsg(t, true);
      input.value = "";
      if (callAwaiting) { handleCallNumber(t); return; }
      botReply(t);
    }
    inputBar.addEventListener("submit", function (e) { e.preventDefault(); send(input.value); });

    // Back button: opening the chat adds one history entry; Back pops it and just closes the chat.
    var chatEntry = false, skipPop = false;
    function open() {
      if (!panel.hidden) return;
      try {
        if (!chatEntry) { history.pushState(Object.assign({}, history.state || {}, { cecb: 1 }), "", location.href); chatEntry = true; }
      } catch (e) {}
      panel.hidden = false; fab.style.display = "none";
      startLookup();
      if (!greeted) {
        greeted = true;
        addDayDivider();
        addMsg("Hello! My name is " + CONFIG.botName + ", and I'm here to help answer your questions!", false);
        setTimeout(function () { addMsg("What can I help you with? Pick a topic below or type your question.", false); }, 450);
      }
      // Auto-focus only where there is no on-screen keyboard (mouse/trackpad).
      // On touch devices the keyboard opens only when the visitor taps the input.
      if (window.matchMedia && window.matchMedia("(pointer: fine)").matches) {
        setTimeout(function () { input.focus(); }, 220);
      }
    }
    function hidePanel() { panel.hidden = true; fab.style.display = ""; try { fab.focus(); } catch (e) {} }
    function close() {
      hidePanel();
      if (chatEntry) {
        chatEntry = false; skipPop = true;
        try { history.back(); } catch (e) { skipPop = false; }
        setTimeout(function () { skipPop = false; }, 800);
      }
    }
    // Capture phase + stopImmediatePropagation: the site's own back guard (Stay/Exit popup,
    // window switcher) must not react to the chat's history entry.
    window.addEventListener("popstate", function (e) {
      if (chatEntry) { chatEntry = false; hidePanel(); e.stopImmediatePropagation(); }
      else if (skipPop) { skipPop = false; e.stopImmediatePropagation(); }
    }, true);
    window.ceBotAsk = function (text) { open(); setTimeout(function () { send(text); }, 300); };
    fab.addEventListener("click", open);
    closeBtn.addEventListener("click", close);
    document.addEventListener("keydown", function (e) { if (e.key === "Escape" && !panel.hidden) close(); });
  }

  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", init);
  else init();
})();

/* v602 - collapse the chat after a message is sent, with a triangle toggle to expand/collapse.
   Self-contained: adds a style block, a triangle button in the header and a one-line preview
   of the latest reply while collapsed. Does not touch the chat's own logic, chips or send box. */
(function () {
  var CSS = [
    '.cecb-collapse{border:1px solid var(--ne-border-strong);background:var(--ne-elevated);color:var(--ne-text);width:var(--ne-tap);height:var(--ne-tap);min-width:var(--ne-tap);min-height:var(--ne-tap);border-radius:50%;cursor:pointer;flex:none;display:flex;align-items:center;justify-content:center;padding:0}',
    '.cecb-collapse:active{transform:scale(.9)}',
    '.cecb-collapse .cecb-tri{display:block;width:0;height:0;border-left:7px solid transparent;border-right:7px solid transparent;border-top:9px solid var(--ne-primary);transition:transform .18s ease}',
    '.cecb-panel.cecb-collapsed .cecb-tri{transform:rotate(180deg)}',
    '.cecb-peek{display:none}',
    '.cecb-panel.cecb-collapsed .cecb-msgs,.cecb-panel.cecb-collapsed .cecb-chips,.cecb-panel.cecb-collapsed .cecb-privacy,.cecb-panel.cecb-collapsed .cecb-input{display:none}',
    '.cecb-panel.cecb-collapsed .cecb-head{padding-top:14px}',
    '.cecb-panel.cecb-collapsed .cecb-peek{display:block;padding:0 14px 12px;background:var(--ne-surface);border-bottom:1px solid var(--ne-border);font-size:12.5px;line-height:1.5;color:var(--ne-muted);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;cursor:pointer}',
    '@media (min-width:1024px){.cecb-panel.cecb-collapsed{height:auto}}',
    '@media (max-width:1023px){.cecb-panel.cecb-collapsed{inset:auto;left:10px;right:10px;bottom:calc(84px + env(safe-area-inset-bottom));height:auto;border:1px solid var(--ne-border-strong);border-radius:var(--ne-r-xl);overflow:hidden;box-shadow:var(--ne-shadow-lg)}}'
  ].join('');
  function boot() {
    var panel = document.getElementById('cecbPanel');
    if (!panel || panel.getAttribute('data-cbfix') === '1') return;
    var head = panel.querySelector('.cecb-head');
    var msgs = panel.querySelector('.cecb-msgs');
    var form = panel.querySelector('.cecb-input');
    if (!head || !msgs || !form) return;
    panel.setAttribute('data-cbfix', '1');
    var style = document.createElement('style'); style.id = 'cecbFixCss'; style.textContent = CSS;
    document.head.appendChild(style);
    var closeBtn = panel.querySelector('.cecb-close');
    var btn = document.createElement('button');
    btn.type = 'button'; btn.className = 'cecb-collapse';
    btn.setAttribute('aria-label', 'Collapse chat'); btn.setAttribute('aria-expanded', 'true');
    var tri = document.createElement('span'); tri.className = 'cecb-tri'; btn.appendChild(tri);
    if (closeBtn) head.insertBefore(btn, closeBtn); else head.appendChild(btn);
    var peek = document.createElement('div'); peek.className = 'cecb-peek'; peek.id = 'cecbPeek';
    panel.insertBefore(peek, msgs);
    function isC() { return panel.classList.contains('cecb-collapsed'); }
    function setC(v) {
      panel.classList.toggle('cecb-collapsed', !!v);
      btn.setAttribute('aria-expanded', v ? 'false' : 'true');
      btn.setAttribute('aria-label', v ? 'Expand chat' : 'Collapse chat');
      if (!v) setTimeout(function () { msgs.scrollTop = msgs.scrollHeight; }, 0);
    }
    btn.addEventListener('click', function (e) { e.stopPropagation(); setC(!isC()); });
    peek.addEventListener('click', function () { setC(false); });
    form.addEventListener('submit', function () { setTimeout(function () { setC(true); }, 30); });
    panel.addEventListener('click', function (e) {
      var t = e.target;
      if (t && t.closest && t.closest('.cecb-chip')) setTimeout(function () { setC(true); }, 30);
    });
    var fab = document.getElementById('cecbFab');
    if (fab) fab.addEventListener('click', function () { setC(false); });
    if (window.MutationObserver) {
      new MutationObserver(function () {
        var rows = msgs.querySelectorAll('.cecb-row:not(.cecb-user) .cecb-bub');
        if (!rows.length) return;
        var t = (rows[rows.length - 1].textContent || '').replace(/\s+/g, ' ').trim();
        if (t) peek.textContent = t.slice(0, 120);
      }).observe(msgs, { childList: true, subtree: true });
    }
    window.ceChatSetCollapsed = setC;
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot); else boot();
  setTimeout(boot, 1500);
})();

/* v603 - the collapse triangle lives in its own always-visible bar at the bottom of the panel,
   not in the header (the header keeps only the close X). Keeps collapse-after-send. */
(function () {
  var CSS = '.cecb-togglebar{display:flex;justify-content:center;align-items:center;flex:none;'
    + 'padding:7px 0 calc(7px + env(safe-area-inset-bottom));background:var(--ne-surface);'
    + 'border-top:1px solid var(--ne-border)}'
    + '.cecb-togglebar .cecb-collapse{width:96px;height:30px;min-width:96px;min-height:30px;border-radius:9999px;'
    + 'border:1px solid var(--ne-border-strong);background:var(--ne-elevated);display:flex;align-items:center;'
    + 'justify-content:center;padding:0;flex:0 0 auto}'
    + '.cecb-togglebar .cecb-collapse .cecb-tri{border-left:8px solid transparent;border-right:8px solid transparent;'
    + 'border-top:10px solid var(--ne-primary)}'
    + '.cecb-panel.cecb-collapsed .cecb-tri{transform:rotate(180deg)}';
  function boot() {
    var panel = document.getElementById('cecbPanel');
    if (!panel || panel.getAttribute('data-cbfix2') === '1') return;
    var tri = panel.querySelector('.cecb-collapse');
    if (!tri) return;
    panel.setAttribute('data-cbfix2', '1');
    var st = document.createElement('style'); st.textContent = CSS; document.head.appendChild(st);
    var bar = document.createElement('div'); bar.className = 'cecb-togglebar';
    bar.setAttribute('role', 'group');
    panel.appendChild(bar);
    bar.appendChild(tri);
    tri.setAttribute('aria-label', panel.classList.contains('cecb-collapsed') ? 'Expand chat' : 'Collapse chat');
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot); else boot();
  setTimeout(boot, 1500);
})();

/* v604 - the triangle moves to the right edge of the quick-action chips and collapses ONLY the chips.
   The chat itself never collapses: no control closes the whole panel. */
(function () {
  var CSS = [
    '.cecb-togglebar{display:none!important}',
    '.cecb-peek{display:none!important}',
    '.cecb-panel{display:flex!important;flex-direction:column!important}',
    '.cecb-msgs{flex:1 1 auto!important;min-height:0!important}',
    '.cecb-chipwrap{display:flex;align-items:center;flex:0 0 auto;background:var(--ne-surface);border-top:1px solid var(--ne-border)}',
    '.cecb-chipwrap .cecb-chips{flex:1 1 auto;max-height:148px;overflow-y:auto;overflow-x:hidden;padding:8px 4px 6px 12px;background:transparent;border-top:0;transition:max-height .22s ease,padding .22s ease,opacity .16s ease}',
    '.cecb-panel.cecb-chips-hidden .cecb-chipwrap .cecb-chips{max-height:0!important;padding-top:0!important;padding-bottom:0!important;opacity:0}',
    '.cecb-chipwrap .cecb-chips>*{max-width:calc(50% - 6px);min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.cecb-chiptoggle{flex:0 0 auto;width:30px;height:30px;min-width:30px;margin:0 8px 0 2px;border-radius:50%;border:1px solid var(--ne-border-strong);background:var(--ne-elevated);color:var(--ne-text);display:flex;align-items:center;justify-content:center;padding:0;cursor:pointer}',
    '.cecb-chiptoggle .cecb-tri{display:block;width:0;height:0;border-left:7px solid transparent;border-right:7px solid transparent;border-top:9px solid var(--ne-primary);transition:transform .18s ease}',
    '.cecb-panel.cecb-chips-hidden .cecb-chiptoggle .cecb-tri{transform:rotate(180deg)}'
  ].join('');
  var style = document.createElement('style'); style.id = 'cecbChipsToggleCss'; style.textContent = CSS;
  document.head.appendChild(style);
  function boot() {
    var panel = document.querySelector('.cecb-panel');
    if (!panel) return setTimeout(boot, 400);
    if (panel.querySelector('.cecb-chiptoggle')) return;
    var chips = panel.querySelector('.cecb-chips');
    if (!chips) return setTimeout(boot, 400);
    var wrap = document.createElement('div'); wrap.className = 'cecb-chipwrap';
    chips.parentNode.insertBefore(wrap, chips); wrap.appendChild(chips);
    var btn = document.createElement('button'); btn.type = 'button'; btn.className = 'cecb-chiptoggle';
    btn.setAttribute('aria-label', 'Hide quick options'); btn.setAttribute('aria-expanded', 'true');
    var tri = document.createElement('span'); tri.className = 'cecb-tri'; btn.appendChild(tri);
    wrap.appendChild(btn);
    btn.addEventListener('click', function (e) {
      e.preventDefault(); e.stopPropagation();
      var hidden = panel.classList.toggle('cecb-chips-hidden');
      btn.setAttribute('aria-expanded', hidden ? 'false' : 'true');
      btn.setAttribute('aria-label', hidden ? 'Show quick options' : 'Hide quick options');
      var msgs = panel.querySelector('.cecb-msgs');
      if (!hidden && msgs) setTimeout(function () { msgs.scrollTop = msgs.scrollHeight; }, 240);
    });
    new MutationObserver(function () {
      if (panel.classList.contains('cecb-collapsed')) panel.classList.remove('cecb-collapsed');
    }).observe(panel, { attributes: true, attributeFilter: ['class'] });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot); else boot();
  setTimeout(boot, 1200);
})();
