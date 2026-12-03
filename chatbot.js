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
    avatarUrl: "img/chatbot-avatar-pop.webp",
    avatarEmoji: "CE",
    greetingTitle: "Hello there!",
    greetingSub: "Ask me a question or two!",
    disclosure: "Ye chat support team ko bheji jaati hai.",
    relayUrl: "https://ikrrdcyoeyzwedebgzbn.supabase.co/functions/v1/send-chat-telegram",
    supportContacts: [
      { label: "Call request karein", call: true }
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
        relayNote("Support forwarding abhi limit ho gayi hai, isliye kuch messages team tak nahi pahunch payenge. Aapki chat yahin chalti rahegi.");
      } else {
        ev.tries++;
        if (ev.tries >= RELAY_MAX_TRIES) {
          relayQueue.shift();
          relayNote("Support forwarding abhi kaam nahi kar rahi, isliye ye chat team tak nahi pahunch rahi. Aapki chat yahin chalti rahegi.");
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
  var ORANGE = "var(--ac,#1FA5B3)";
  var CSS = `
  .cecb-fab{position:fixed;right:14px;bottom:calc(82px + env(safe-area-inset-bottom));z-index:60;display:flex;align-items:center;gap:7px;padding:7px 16px 7px 8px;border:0;border-radius:9999px;cursor:pointer;background:linear-gradient(135deg,#4FC3D8 0%,#7FD3E0 55%,#A8E6EF 100%);color:#06262B;font:800 14px/1 Inter,system-ui,sans-serif;box-shadow:0 10px 26px rgba(31,165,179,.45),inset 0 1px 0 rgba(255,255,255,.35);transition:transform .15s ease,box-shadow .15s ease}
  .cecb-fab:active{transform:scale(.94)}
  .cecb-fab:hover{transform:translateY(-2px);box-shadow:0 14px 30px rgba(31,165,179,.55),inset 0 1px 0 rgba(255,255,255,.35)}
  .cecb-fab .cecb-fab-ava{width:30px;height:30px;border-radius:50%;background:rgba(255,255,255,.16);display:flex;align-items:center;justify-content:center;font-size:17px;overflow:hidden;flex:none}
  .cecb-fab .cecb-fab-ava img{width:100%;height:100%;object-fit:cover;border-radius:50%}
  .cecb-fab .cecb-fab-label{letter-spacing:.2px}
  .cecb-panel{position:fixed;inset:0;z-index:65;display:flex;flex-direction:column;background:#000;color:#e5e7eb;font-family:Inter,system-ui,sans-serif;animation:cecb-pop .18s ease}
  .cecb-panel[hidden]{display:none}
  @keyframes cecb-pop{from{opacity:0;transform:translateY(14px)}to{opacity:1;transform:translateY(0)}}
  @media (min-width:1024px){.cecb-panel{inset:auto;right:24px;bottom:24px;width:400px;height:min(78vh,640px);border-radius:22px;box-shadow:0 24px 60px rgba(0,0,0,.6),0 0 0 1px rgba(255,255,255,.1)}.cecb-fab{right:24px;bottom:calc(88px + env(safe-area-inset-bottom))}}
  .cecb-head{display:flex;align-items:center;gap:12px;padding:14px 14px 12px;background:#000;border-bottom:1px solid rgba(255,255,255,.08);flex:none;padding-top:calc(14px + env(safe-area-inset-top))}
  .cecb-head .cecb-ava{width:46px;height:46px;border-radius:50%;background:#111;display:flex;align-items:center;justify-content:center;font-size:24px;overflow:hidden;flex:none;border:2.5px solid #fff;box-shadow:0 2px 10px rgba(0,0,0,.5)}
  .cecb-head .cecb-ava img{width:100%;height:100%;object-fit:cover;border-radius:50%}
  .cecb-head .cecb-ht{flex:1;min-width:0}
  .cecb-head .cecb-ht b{display:block;font-size:16.5px;font-weight:800;color:#fff;letter-spacing:.2px}
  .cecb-head .cecb-ht span{display:block;font-size:12.5px;color:#9ca3af;margin-top:2px}
  .cecb-close{border:0;background:rgba(255,255,255,.1);color:#fff;width:32px;height:32px;border-radius:50%;cursor:pointer;font-size:15px;font-weight:800;line-height:1;flex:none}
  .cecb-close:active{transform:scale(.9)}
  .cecb-msgs{flex:1;overflow-y:auto;padding:14px 12px 8px;display:flex;flex-direction:column;gap:10px;background:#000}
  .cecb-day{align-self:center;font-size:11.5px;color:#6b7280;margin:2px 0 4px;display:flex;align-items:center;gap:10px}
  .cecb-day::before,.cecb-day::after{content:"";width:56px;height:1px;background:rgba(255,255,255,.14)}
  .cecb-row{display:flex;gap:8px;align-items:flex-end;max-width:100%}
  .cecb-row.cecb-user{justify-content:flex-end}
  .cecb-mini{width:26px;height:26px;border-radius:50%;background:#111;border:1.5px solid #fff;display:flex;align-items:center;justify-content:center;font-size:13px;overflow:hidden;flex:none}
  .cecb-mini img{width:100%;height:100%;object-fit:cover}
  .cecb-bub{max-width:80%;padding:10px 13px;border-radius:16px;font-size:13.5px;line-height:1.5;color:#111;background:#fff;border-bottom-left-radius:5px;white-space:pre-line;word-break:break-word;box-shadow:0 1px 4px rgba(0,0,0,.35)}
  .cecb-row.cecb-user .cecb-bub{background:${ORANGE};color:#06262b;font-weight:600;border-bottom-left-radius:16px;border-bottom-right-radius:5px}
  .cecb-bub .cecb-act{display:inline-block;margin-top:7px;margin-right:6px;padding:5px 12px;border:0;border-radius:9999px;background:#111;color:#fff;font:800 11.5px Inter,system-ui,sans-serif;cursor:pointer}
  .cecb-bub .cecb-act:active{transform:scale(.94)}
  .cecb-typing{display:inline-flex;gap:4px;padding:4px 2px}
  .cecb-typing i{width:6px;height:6px;border-radius:50%;background:#9ca3af;animation:cecb-b 1s infinite}
  .cecb-typing i:nth-child(2){animation-delay:.15s}.cecb-typing i:nth-child(3){animation-delay:.3s}
  @keyframes cecb-b{0%,60%,100%{transform:translateY(0);opacity:.5}30%{transform:translateY(-4px);opacity:1}}
  .cecb-chips{display:flex;flex-wrap:wrap;gap:6px;max-height:132px;overflow-y:auto;padding:8px 12px 6px;flex:none;background:#000;border-top:1px solid rgba(255,255,255,.08)}
  .cecb-chip{flex:1 1 auto;text-align:center;border:0;background:${ORANGE};color:#06262b;border-radius:14px;padding:7px 12px;font:700 12.5px Inter,system-ui,sans-serif;cursor:pointer}
  .cecb-chip:active{transform:scale(.94)}
  .cecb-note{align-self:center;max-width:92%;text-align:center;font-size:11px;line-height:1.45;color:#9ca3af;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.12);border-radius:10px;padding:6px 10px;margin:2px 0 4px}
  .cecb-privacy{flex:none;text-align:center;font-size:10.5px;line-height:1.4;color:#6b7280;background:#000;padding:6px 14px 4px}
  .cecb-input{display:flex;gap:10px;align-items:center;padding:10px 12px calc(12px + env(safe-area-inset-bottom));background:#fff;flex:none}
  .cecb-input input{flex:1;min-width:0;border:0;border-radius:10px;padding:10px 4px;font:500 14px Inter,system-ui,sans-serif;background:#fff;color:#111;outline:none}
  .cecb-input input::placeholder{color:#9ca3af}
  .cecb-send{border:0;background:none;color:#4b5563;font:800 14px Inter,system-ui,sans-serif;cursor:pointer;padding:8px 4px;flex:none}
  .cecb-send:active{transform:scale(.94)}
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
    return s.on ? "Winter Sale: har book par " + s.pct + "% off (" + s.from + " se " + s.to + " tak), checkout par apne aap lagta hai."
                : "Winter Sale " + s.from + " se " + s.to + " tak hai (" + s.pct + "% off).";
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
    var a = [{ label: "Request a WhatsApp chat", wa: true }, { label: "Call request karein", call: true }];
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
    return [{ label: "Suggest a book", say: "Mere liye book suggest karo" }, { label: "Under Rs 49", say: "Under 49" }, { label: "Offers", say: "Offers" }];
  }
  function showBooks(head, list, tail, extraActs) {
    var acts = bookActions(list, list.length === 1);
    return reply(head + "\n" + list.map(bookLine).join("\n") + (tail ? "\n\n" + tail : ""), acts.concat(extraActs || []));
  }

  /* ----- fixed FAQ answers ----- */
  function howToBuy() {
    return "Kharidna easy hai:\n1. Book kholo aur Buy Now dabao\n2. UPI se payment karo (QR scan ya UPI ID)\n3. Payment ke baad hum order approve karte hain\n4. Approve hote hi book My Library mein khul jaati hai\n" + saleLine() + "\n\nKaunsi book kharidni hai? Naam likho, main buy button de dunga.";
  }
  function whenWhere() {
    return "Book payment approve hone ke baad My Library mein milti hai (neeche bottom bar mein Library). Wahan order ke paas 'Open Ebook' dabao. Approval mein thoda time lag sakta hai.\n\nLibrary khaali ho ya order Pending ho to thoda wait karo. Phir bhi na dikhe to request bhej do.";
  }
  function linkProblem() {
    return "Link ya PDF na khule to ye try karo:\n1. Order approve hua ya nahi, My Library mein check karo\n2. Library mein 'Open Ebook' dabao\n3. Phone mein na khule to Chrome mein kholo ya PDF viewer app use karo\n\nPhir bhi problem ho to replacement mil jaata hai. Request bhej do, hum check karke naya link denge.";
  }
  function policyText() {
    return "Ye digital product hai, isliye payment ke baad refund nahi hota. Kharidne se pehle har book ka Free Sample dekh sakte ho. Agar book ke link ya file mein koi problem ho to replacement diya jaata hai.\n\nFree sample dekhna hai?";
  }
  function languageText() {
    var n = {}, both = 0;
    activeBooks().forEach(function (b) { if (b.editionGroup) n[b.editionGroup] = 1; });
    both = Object.keys(n).length;
    return "Kai books Hindi aur English dono mein hain (" + both + " books ke dono editions). Book card par language chunne ka option aata hai, aur har language ka alag Free Sample hota hai.\n\nKis book ka Hindi ya English chahiye? Naam likho.";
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
            if (save > 0) { out.push("Combo: " + shortTitle(main, 44) + " + " + shortTitle(bolt, 44) + " par \u20B9" + save + " off."); k++; }
          }
        });
      }
    } catch (e) {}
    out.push("Refer offer: dost ko bhejo, dono ko ek book par \u20B910 off. Claim ke liye request bhejo.");
    out.push("Kisi bhi 3 books chuno to 10% off milta hai (ye offer doosre offers ke saath nahi judta).");
    if (!out.length) out.push("Abhi koi alag offer live nahi hai. Books \u20B9" + minPrice() + " se shuru hoti hain.");
    return out.join("\n") + "\n\nSabhi deals Offers section mein dikhte hain. Koi book chahiye to naam likho.";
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
    return reply("Zaroor! Pehle bata do, aap kis course ya semester mein ho?",
      [{ label: "BCA", say: "BCA" }, { label: "MCA / NIMCET", say: "MCA NIMCET" }, { label: "CUET", say: "CUET" }, { label: "Self learning", say: "Self learning" }]);
  }
  function askNeed() {
    ctx.flow = { step: "need" };
    return reply("Theek hai. Aapko kya chahiye?",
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
      if (!nd) { if (/payment|refund|offer|support|link/.test(q)) { ctx.flow = null; return null; } return reply("Bas ek option chun lo: notes, coding, comics ya self improvement.",
        [{ label: "Notes / exam prep", say: "Notes" }, { label: "Coding", say: "Coding" }, { label: "Comics", say: "Comics" }, { label: "Self improvement", say: "Self improvement" }]); }
      return finishRecommend(nd);
    }
    return null;
  }
  function finishRecommend(need) {
    ctx.flow = null;
    var list = recommend(ctx.course, need);
    if (!list.length) return reply("Is combination ki book mujhe abhi nahi mili. Doosra option try karo ya request bhej do.", supportActions());
    return showBooks("Aapke liye ye " + list.length + " books sahi rahengi:", list, "Free sample dekhna hai ya buy link bhejun?");
  }

  /* ---------- small talk ---------- */
  function smallTalk(q) {
    var t = q.replace(/\b(please|plz|pls|ji|bhai|yaar|bro|sir|mam|madam)\b/g, " ").replace(/\s+/g, " ").trim();
    var nudge = " Book chahiye to neeche se chuno ya naam likho.";
    if (/^(good|great|nice|cool|awesome|wow|super|badhiya|mast|accha|acha|achha|theek|thik|theek hai|thik hai|sahi|perfect|best|fine|shandar|bahut accha|very good|good job|well done|lovely|amazing)$/.test(t)) return reply("Great, khushi hui! Kuch aur jaanna ho to bol do." + nudge, topicActions());
    if (/^(ok|okay|okk+|k|kk|hmm+|hm+|ohh?|oh ok|alright|got it|samajh gaya|samjha|samajh gayi|done|ha ok|haan ok)$/.test(t)) return reply("Theek hai! Aur kuch madad chahiye to bataiye." + nudge, topicActions());
    if (/^(yes|yeah|yep|yup|ya|yaa|haan|han|ha|hanji|haa|sure|of course|bilkul|y)$/.test(t)) return reply("Zaroor! Neeche se ek option chuno, ya apna sawaal likh do.", topicActions());
    if (/^(no|nope|nah|na|nahi|nahi chahiye|no thanks|not now|abhi nahi|mat)$/.test(t)) return reply("Koi baat nahi! Jab zaroorat ho tab pooch lena." + nudge, topicActions());
    if (/^(bye|goodbye|good bye|byee+|tata|alvida|see you|cya|ok bye|chalo bye|chalta hu|chalta hoon|good night|gn|shubh ratri|take care)$/.test(t)) return reply("Bye! Phir milte hain. Happy reading!", []);
    if (/^(good morning|gm|good afternoon|good evening|suprabhat|namaskar|salam|assalamualaikum|ram ram|jai shree ram|sat sri akal|radhe radhe)$/.test(t)) return reply("Namaste! Main " + CONFIG.botName + " hoon. Books, price, offers ya payment, kuch bhi pooch lo.", topicActions());
    if (/(kaise ho|kaisa hai|kaisi ho|how are you|how r u|hows it going|kya haal|kya hal|sab theek|whats up|wassup|kya chal raha)/.test(t)) return reply("Main badhiya hoon, shukriya! Aap bataiye, kaise help karun?" + nudge, topicActions());
    if (/(what can you do|kya kar sakte|kya kar skte|tum kya kar|aap kya kar|tumse kya|help me|madad|help karo|help chahiye|kya kya)/.test(t) && !/support/.test(t)) return reply("Main books suggest karta hoon, price aur offers batata hoon, free sample dikhata hoon, payment aur download mein help karta hoon. Kuch bhi pooch lo.", topicActions());
    if (/^(sorry|maaf|my bad|oops|galti)$/.test(t)) return reply("Koi baat nahi! Bataiye, kya chahiye?", topicActions());
    if (/^(lol|haha+|hehe+|hihi|lmao|funny|mazak|mazaak)$/.test(t)) return reply("Haha! Chalo, ab koi achhi book dhundte hain?", topicActions());
    if (/^(test|testing|check|ping|\?+|\.+|!+)$/.test(t)) return reply("Main yahin hoon! Neeche se topic chuno ya sawaal likho.", topicActions());
    if (/(i love|love you|love it|pyar|like you|you are good|tum acche|tum achhe)/.test(t) && t.split(" ").length <= 4) return reply("Shukriya, ye sunke accha laga! Aur kya madad karun?" + nudge, topicActions());
    return null;
  }

  /* ---------- intent engine ---------- */
  function answer(raw) {
    var q = canon(raw);
    if (!q) return reply("Kuch likho to sahi, phir batata hoon.");
    var fl = flowStep(q);
    if (fl) return fl;

    var st = smallTalk(q); if (st) return st;
    if (/\b(print|printout|prints|printed)\b/.test(q)) return reply("Haan, apni personal padhai ke liye print kar sakte ho (jab tak us book ke terms allow karein). Bechna, share karna ya upload karna allowed nahi hai.", topicActions());
    if (/(phone|mobile|laptop|computer|pc|device|android|iphone|tablet).*(chal|work|khul|support|open|read|padh)/.test(q) && !/nahi/.test(q)) return reply("Haan, ebooks aam PDF readers par phone aur computer dono mein khulte hain.", topicActions());
    if (/(file format|kis format|format kya|which format|kaunsa format|kaun sa format|pdf format)/.test(q)) return reply("Ebooks PDF file ke roop mein milte hain.", topicActions());
    if (/^(hi+|hello+|hey+|namaste|hola|yo|hii+|helo)\b/.test(q))
      return reply("Hello! Main " + CONFIG.botName + " hoon. Books, price, offers, payment ya download, kuch bhi pooch lo. Book chunne mein help chahiye?", topicActions());
    if (/thank|shukriya|dhanyavad|thanks|thx/.test(q))
      return reply("Koi baat nahi! Kuch aur chahiye to bol do. Free sample dekhna hai?", topicActions());
    if (/(kaun ho|who are you|tum kya|what are you|kya ho tum)/.test(q))
      return reply("Main " + CONFIG.botName + " hoon, Crazy E-Book ka helper. Books, price, offers aur site use karne mein help karta hoon. Book suggest karun?", topicActions());

    if (/(refund|wapas|money back|return|cancel|replace|replacement|badal)/.test(q)) return reply(policyText(), [{ label: "Free samples", say: "Show free sample" }].concat(supportActions().slice(0, 1)));
    if (/(link|pdf|file|book|order|library).*(nahi khul|nahi raha khul|khul nahi|not open|error|kharab|corrupt|nahi aa|nahi mil|nahi dikh|download nahi|problem|issue)|(nahi|not|cant|cannot).*(khul|open|download|mil|dikh)|\b(khul)\b.*\bnahi\b/.test(q)) return reply(linkProblem(), supportActions());
    if (/(refer|dost|friend|invite|dosto)/.test(q)) return reply("Refer offer: apne dost ko Crazy E-Book bhejo. Aapko aur dost ko, dono ko ek book par \u20B910 off milta hai. Claim ke liye neeche request bhejo, team aapse WhatsApp par baat karke offer laga degi. Dost ka naam batana mat bhoolna.", supportActions().slice(0, 1).concat(topicActions().slice(2)));
    if (/(offer|discount|coupon|code|deal|sale|combo|bundle)/.test(q) && !/bca/.test(q)) return reply(offersText(), topicActions().slice(0, 2));
    if (/(payment|pay|upi|qr|kaise kharid|kharid kaise|order kaise|how to buy|purchase)/.test(q) && !/nahi|failed|fail|deducted|kat/.test(q)) return reply(howToBuy(), topicActions().slice(0, 2));
    if (/(payment|pay).*(nahi|failed|fail|deducted|kat|pending|atka)/.test(q)) return reply("Payment ke baad order Pending dikhe to approval ka wait karo, hum check karke approve karte hain. Paise kat gaye ho aur order na dikhe to request bhej do, saath mein payment ka screenshot ready rakho.", supportActions());
    if (/(language|bhasha|hindi|english)/.test(q)) {
      var lf = searchBooks(q.replace(/hindi|english|language|bhasha/g, " "));
      if (lf.length) return showBooks("Ye books mili:", lf, "Hindi ya English, book card par language chun sakte ho. Free sample dekhna hai?");
      return reply(languageText());
    }
    if (/(milega|kab|kahan|delivery|deliver|download|access|library|open ebook|approve|order status|pending|where)/.test(q) && !/sample/.test(q)) return reply(whenWhere(), supportActions().slice(0, 1));
    var um = q.match(/(?:under|below|upto|tak|se kam|kam se kam|within)\s*(?:rs|\u20B9)?\s*(\d{1,4})|(?:rs|\u20B9)\s*(\d{1,4})\s*(?:se kam|tak|ke andar|under)|(\d{1,4})\s*(?:se kam|tak|ke andar|ke neeche)/);
    if (um || /(sasta|cheap|budget|muft|free book)/.test(q)) {
      var lim = um ? Number(um[1] || um[2] || um[3]) : 49;
      var pool = activeBooks().filter(function (b) { var p = Number(b.price) || 0; return p > 0 && p <= lim; });
      if (/(free book|muft)/.test(q)) pool = activeBooks().filter(function (b) { return !(Number(b.price) > 0); });
      if (!pool.length) return reply("\u20B9" + lim + " ke andar koi book nahi mili. Sabse sasti book \u20B9" + minPrice() + " se shuru hoti hai. Kis topic ki chahiye?", topicActions());
      var byCat = {}, pick = [];
      pool.sort(function (a, z) { return (Number(a.price) || 0) - (Number(z.price) || 0); });
      uniqEditions(pool).forEach(function (b) { if (pick.length < 3 && !byCat[b.category]) { byCat[b.category] = 1; pick.push(b); } });
      return showBooks(pool.length + " books \u20B9" + lim + " ke andar hain. Kuch examples:", pick, "Kisi topic ka naam likho, main uski sasti books dikha dunga. Free sample dekhna hai?");
    }
    if (/(bca|college|semester|sem\b|viva|practical)/.test(q) && !/suggest|recommend/.test(q)) {
      var bca = uniqEditions(activeBooks().filter(function (b) { return b.category === CAT_BCA; })).sort(function (a, z) { return (Number(a.price) || 0) - (Number(z.price) || 0); });
      if (bca.length) return showBooks("BCA aur college ki " + bca.length + " books hain. Ye 3 sabse pehle:", bca.slice(0, 3), "Kaunsa semester ya subject chahiye? Naam likho, main exact book dikha dunga.");
    }
    if (/(suggest|recommend|konsi|kaunsi|which book|kya padh|choose|help me|mujhe book chahiye|book chahiye|guide)/.test(q) && !searchBooks(q).length) return startRecommend();
    if (/(suggest|recommend|konsi|kaunsi|which book|kya padh|choose)/.test(q)) return startRecommend();
    if (/(sample|preview|try)/.test(q)) {
      var sf = searchBooks(q);
      if (sf.length) return showBooks("Ye books ka free sample mil jayega:", sf, "Buy link bhejun?");
      var withSample = activeBooks().filter(function (b) { return sampleHref(b); });
      var top = uniqEditions(withSample).slice(0, 3);
      if (/show|dikhao/.test(q) && top.length) return showBooks("Har book ka Free Sample hota hai, bina kharide dekh sakte ho. Kuch examples:", top, "Kaunsi book ka sample chahiye? Naam likho.");
      return reply("Har book ke card par 'Free Sample' button hai. Usse sample PDF bina kharide dekh sakte ho. Kaunsi book ka sample chahiye? Naam likho.", [{ label: "Show free sample", say: "Show free sample" }]);
    }
    if (/(support|contact|help|human|team|baat|call|phone|number|whatsapp|complaint|dikkat)/.test(q)) return reply("Hum yahin hain help ke liye. Neeche se request bhej do, team aapse WhatsApp par baat karegi.", supportActions());
    if (/(kitni book|how many|total book|catalog|catalogue)/.test(q))
      return reply("Abhi " + activeBooks().length + " books live hain. Categories: " + categoriesList().join(", ") + ".\n\nKis topic ki book chahiye?", topicActions());
    if (/(category|categories|kya kya|collection|sab book|all book|saari book|list)/.test(q))
      return reply("Ye categories hain: " + categoriesList().join(", ") + ".\n\nKisi topic ka naam likho, jaise python ya comics, main books dikha dunga.", topicActions());
    if (/\bprice\b|kitna/.test(q) && !searchBooks(q).length)
      return reply("Books \u20B9" + minPrice() + " se shuru hoti hain, zyada tar 30-day plans \u20B949 mein hain. " + saleLine() + "\n\nKis book ka price chahiye? Naam likho.", topicActions());

    var found = searchBooks(q);
    if (found.length) return showBooks(found.length === 1 ? "Ye book mili:" : "Ye books mili:", found, "Free sample dekhna hai ya buy link bhejun?");

    if (q.split(" ").length <= 2 && q.length <= 14) return reply("Main samajh nahi paya. Neeche se ek topic chuno, ya poora sawaal likho, jaise 'python book' ya 'payment kaise karein'.", topicActions());
    return reply("Is sawaal ka mujhe pakka jawab nahi pata, isliye andaza nahi lagaunga. Neeche 'Request a WhatsApp chat' dabao, team aapse WhatsApp par baat karegi.", supportActions());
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
      botSay("Theek hai, request cancel kar di. Kuch aur poochna ho to main yahin hoon.");
      return;
    }
    var digits = normalizeIndianMobile(t);
    if (!digits) {
      botSay("Hmm, ye number sahi nahi lag raha. 10-digit mobile number bhejo, jaise 98765 43210. Cancel karna ho to 'cancel' likh do.");
      return;
    }
    if (callSaving) {
      botSay("Request save ho rahi hai. Kripya thoda rukiye.");
      return;
    }
    callAwaiting = false;
    if (digits === lastCallNumber) {
      botSay("Ye number to already save hai. Team jald hi +91 " + digits + " par " + (callMode === "whatsapp" ? "WhatsApp message" : "call") + " karegi.");
      return;
    }
    callSaving = true;
    saveCallRequest(digits).then(function (saved) {
      callSaving = false;
      if (!saved) {
        callAwaiting = true;
        botSay("Request save nahi ho paayi. Kripya thodi der baad number dobara bhejein, ya Instagram DM se sampark karein.");
        return;
      }
      lastCallNumber = digits;
      relay("user", (callMode === "whatsapp" ? "WHATSAPP CHAT REQUEST: +91 " : "CALL REQUEST: +91 ") + digits);
      botSay("Ho gaya! Aapka number +91 " + digits + " save ho gaya hai. Team jald hi aapko isi number par " + (callMode === "whatsapp" ? "WhatsApp par message karegi." : "call karegi.") + "\nKuch aur help chahiye?");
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
    [["Suggest a book", "Mere liye book suggest karo"], ["Under Rs 49", "Under 49"], ["BCA bundle", "BCA books dikhao"], ["Show free sample", "Show free sample"], ["Payment", "Payment kaise karein?"], ["Offers", "Offers"], ["Refer a friend", "Refer offer claim karna hai"], ["Combos", "Combo offers dikhao"], ["Download", "Download kaise karein?"], ["Support", "Support"]].forEach(function (c) {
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
        ? "Bilkul! Apna 10-digit WhatsApp number yahan type karke bhej do. Team usi number par WhatsApp message karegi.\n(Cancel karna ho to 'cancel' likh do.)"
        : "Bilkul! Apna 10-digit mobile number yahan type karke bhej do - team ussi number par aapko jald call karegi.\n(Cancel karna ho to 'cancel' likh do.)");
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
        setTimeout(function () { addMsg("What can I help you with? Pick a topic below or type your question. Hinglish bhi chalegi.", false); }, 450);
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
