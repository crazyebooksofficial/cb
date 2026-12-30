/* Crazy E-Book page markup: tick, pen, highlight, text, erase, undo.
   Marks are saved on this device only (localStorage). Nothing is uploaded and the book file is never changed. */
(function () {
  "use strict";
  var CE = window.CEEdit = {};
  var COLORS = ["#d93025", "#f57c00", "#fbc02d", "#1e9e4a", "#1a56db", "#7b3fe4", "#e91e8c", "#111111", "#ffffff"];
  var HL = "rgba(255,214,0,.42)";
  var sizeK = 1; try { var _k = parseFloat(localStorage.getItem("ceSizeK")); if (_k >= 0.5 && _k <= 3) sizeK = _k; } catch (e) {}
  var tool = "none", color = COLORS[0], TS = {pen:{c:COLORS[0],k:1},hl:{c:COLORS[2],k:1},text:{c:"#111111",k:1},tick:{c:"#1a8f3c",k:1}}, redoS = [], key = "", data = {}, hist = [], pages = [], root = null, bar = null, count = 0;

  function load() { try { data = JSON.parse(localStorage.getItem("ceedit:" + key) || "{}") || {}; } catch (e) { data = {}; } }
  function save() { try { localStorage.setItem("ceedit:" + key, JSON.stringify(data)); } catch (e) {} }
  function items(n) { return data[n] || (data[n] = []); }
  function r3(v) { return Math.round(v * 10000) / 10000; }

  var css = document.createElement("style");
  css.textContent =
    ":root{--ne-base:#070B12;--ne-surface:#0E1622;--ne-elevated:#131D2B;--ne-border:rgba(34,211,238,.18);--ne-border-strong:rgba(34,211,238,.44);--ne-border-subtle:rgba(148,163,184,.18);--ne-text:#E6EDF7;--ne-muted:#94A3B8;--ne-ink:#070B12;--ne-paper:#FFFFFF;--ne-primary:#22D3EE;--ne-amber:#F59E0B;--ne-success:#34D399;--ne-danger:#F87171;--ne-r-sm:8px;--ne-r-md:12px;--ne-r-lg:16px;--ne-r-xl:20px;--ne-r-pill:9999px;--ne-sp-1:4px;--ne-sp-2:8px;--ne-sp-3:12px;--ne-sp-4:16px;--ne-shadow-sm:0 2px 8px rgba(7,11,18,.55),0 0 10px rgba(34,211,238,.08);--ne-shadow-md:0 8px 22px rgba(7,11,18,.65),0 0 16px rgba(34,211,238,.14);--ne-ring:0 0 0 2px var(--ne-base),0 0 0 4px var(--ne-primary);--ne-tap:44px}" +
    ".ce-pw{position:relative;line-height:0}" +
    ".ce-ov{position:absolute;left:0;top:0;right:0;bottom:0;z-index:3;pointer-events:none}" +
    ".ce-ov.on{pointer-events:auto}" +
    ".ce-cv{position:absolute;left:0;top:0;width:100%;height:100%;pointer-events:none}" +
    ".ce-it{position:absolute;transform:translate(-50%,-50%);line-height:1}" +
    ".ce-tick{width:calc(var(--w,300px)*.05);height:calc(var(--w,300px)*.05)}" +
    ".ce-tick svg{display:block;width:100%;height:100%}" +
    ".ce-tx{transform:none;min-width:2ch;font:600 calc(var(--w,300px)*.026)/1.15 system-ui,sans-serif;white-space:pre-wrap;outline:1px dashed var(--ne-primary);padding:1px 3px;border-radius:3px;background:rgba(255,255,255,.35)}" +
    ".ce-tx:focus{outline:2px solid var(--ne-primary);background:rgba(255,255,255,.7)}" +
    "#ceEditBar{position:fixed;left:50%;bottom:max(8px,env(safe-area-inset-bottom));transform:translateX(-50%);width:calc(100vw - 16px);max-width:460px;box-sizing:border-box;z-index:60;display:flex;align-items:center;justify-content:space-between;gap:2px;padding:var(--ne-sp-1) var(--ne-sp-2);border-radius:var(--ne-r-xl);background:rgba(14,22,34,.55);-webkit-backdrop-filter:blur(20px) saturate(180%);backdrop-filter:blur(20px) saturate(180%);border:1px solid rgba(255,255,255,.16);box-shadow:0 10px 34px rgba(0,0,0,.34),inset 0 1px 0 rgba(255,255,255,.22);line-height:1;touch-action:manipulation}" +
    "#ceEditBar button{position:relative;flex:1 1 0;min-width:0;min-height:var(--ne-tap);height:var(--ne-tap);padding:0;border:1px solid transparent;border-radius:var(--ne-r-md);background:transparent;color:var(--ne-text);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:2px;cursor:pointer;-webkit-touch-callout:none}" +
    "#ceEditBar button:focus-visible{outline:2px solid var(--ne-primary);outline-offset:2px;box-shadow:var(--ne-ring)}" +
    "#ceEditBar button svg{width:20px;height:20px;display:block;fill:none;stroke:var(--ic,currentColor);stroke-width:1.9;stroke-linecap:round;stroke-linejoin:round}" +
    "#ceEditBar .ce-sep{flex:0 0 1px}" +
    "#ceEditBar svg{overflow:visible}" +
    "#ceEditBar button .ce-cb{display:block;width:16px;height:3px;border-radius:2px;background:currentColor}" +
    "#ceEditBar button[aria-pressed=true]{background:var(--ne-elevated);border-color:var(--ne-border-strong)}" +
    "html.ce-draw-on,html.ce-draw-on body{touch-action:none}" +
    "html.ce-draw-on #ceEditBar,html.ce-draw-on #ceEditBar *{touch-action:auto}" +
    "html[data-theme] #ceEditBar button[aria-pressed=true]:not(.zz){background:var(--ne-elevated);box-shadow:inset 0 0 0 2px var(--ic),0 0 0 3px rgba(34,211,238,.16);color:inherit}" +

    "html[data-theme=light] #ceEditBar{background:rgba(255,255,255,.55);border-color:rgba(15,23,42,.12);box-shadow:0 10px 34px rgba(15,23,42,.16),inset 0 1px 0 rgba(255,255,255,.7)}#ceEditBar [data-ic=none]{--ic:var(--ne-muted)}#ceEditBar [data-ic=pen]{--ic:var(--ne-danger)}#ceEditBar [data-ic=hl]{--ic:var(--ne-amber)}#ceEditBar [data-ic=erase]{--ic:var(--ne-primary)}#ceEditBar [data-ic=text]{--ic:var(--ne-primary)}#ceEditBar [data-ic=tick]{--ic:var(--ne-success)}#ceEditBar [data-ic=undo],#ceEditBar [data-ic=redo]{--ic:var(--ne-primary)}#ceEditBar [data-ic=clear]{--ic:var(--ne-danger)}#ceEditBar [data-ic=eye]{--ic:var(--ne-text)}" +
    "html[data-theme=light] #ceEditBar [data-ic=none]{--ic:#475569}html[data-theme=light] #ceEditBar [data-ic=pen]{--ic:#e11d48}html[data-theme=light] #ceEditBar [data-ic=hl]{--ic:#d97706}html[data-theme=light] #ceEditBar [data-ic=erase]{--ic:#c026d3}html[data-theme=light] #ceEditBar [data-ic=text]{--ic:#2563eb}html[data-theme=light] #ceEditBar [data-ic=tick]{--ic:#16a34a}html[data-theme=light] #ceEditBar [data-ic=undo],html[data-theme=light] #ceEditBar [data-ic=redo]{--ic:#0d9488}html[data-theme=light] #ceEditBar [data-ic=clear]{--ic:#dc2626}html[data-theme=light] #ceEditBar [data-ic=eye]{--ic:#4f46e5}" +
    "#ceEditBar [data-ic=pen] svg path:first-child,#ceEditBar [data-ic=hl] svg path:first-child,#ceEditBar [data-ic=erase] svg path,#ceEditBar [data-ic=tick] svg rect,#ceEditBar [data-ic=clear] svg path:last-child,#ceEditBar [data-ic=eye] svg circle{fill:var(--ic);fill-opacity:.28}" +
    "html[data-theme] #ceEditBar button[aria-pressed=true]:not(.zz){background:var(--ne-elevated);box-shadow:inset 0 0 0 1.5px var(--ic);color:inherit}" +
    "html[data-theme] #ceEditBar button:not(.zz):active{transform:scale(.92)}" +
    "#ceEditBar[data-hidden=true] .ce-hidable{display:none}" +
    "#ceEditBar .ce-sep{width:1px;height:20px;background:var(--ne-border);margin:0 2px}" +
    "#cePop{position:fixed;left:0;top:0;max-width:calc(100vw - 16px);display:flex;flex-direction:column;gap:var(--ne-sp-3);padding:var(--ne-sp-3) var(--ne-sp-4);border-radius:var(--ne-r-lg);background:var(--ne-surface);border:1px solid var(--ne-border-strong);box-shadow:var(--ne-shadow-md);color:var(--ne-text);font:700 12px system-ui,sans-serif;z-index:61}#cePop[hidden]{display:none}" +
    "#cePop .ce-cs{display:flex;flex-wrap:wrap;gap:10px;max-width:260px;align-items:center}" +
    "#cePop .ce-dot{width:44px;height:44px;padding:0;border:2px solid var(--ne-border);border-radius:50%;background:currentColor;box-shadow:var(--ne-shadow-sm);cursor:pointer;position:relative;flex:0 0 auto}#cePop .ce-dot[aria-pressed=true]{outline:2px solid var(--ne-primary);outline-offset:2px}" +
    "#cePop .ce-plus{width:44px;height:44px;border-radius:50%;border:2px solid var(--ne-border-strong);background:var(--ne-elevated);color:var(--ne-text);font:700 20px/1 system-ui;display:flex;align-items:center;justify-content:center;padding:0;cursor:pointer;position:relative;overflow:hidden}#cePop .ce-plus input{position:absolute;inset:0;opacity:0;width:100%;height:100%;cursor:pointer}" +
    "#cePop .ce-sz{display:flex;align-items:center;gap:10px}#cePop input[type=range]{width:170px}#cePop .ce-sv{min-width:26px;text-align:right}" +
    "@media (prefers-reduced-motion:reduce){#ceEditBar *,#cePop *,#ceTip{transition-duration:0.01ms !important;animation:none !important}}";
  document.head.appendChild(css);

  var TICK = function (c) { return '<svg viewBox="0 0 24 24" fill="none" stroke="' + c + '" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"><path d="M3.5 12.8l5.6 5.6L20.5 6.2"/></svg>'; };

  function setVar(p) { p.el.style.setProperty("--w", p.el.clientWidth + "px"); }

  function drawStroke(ctx, s, W, H) {
    var pts = s.p; if (!pts || !pts.length) return;
    ctx.save();
    ctx.lineCap = "round"; ctx.lineJoin = "round";
    if (s.t === "hl") { ctx.globalAlpha = 0.42; ctx.strokeStyle = s.c || "#ffd600"; ctx.lineWidth = W * 0.026 * (s.k || 1); ctx.globalCompositeOperation = "multiply"; }
    else { ctx.strokeStyle = s.c; ctx.lineWidth = Math.max(1.5, W * 0.0042 * (s.k || 1)); }
    ctx.beginPath();
    ctx.moveTo(pts[0][0] * W, pts[0][1] * H);
    if (pts.length === 1) ctx.lineTo(pts[0][0] * W + 0.1, pts[0][1] * H + 0.1);
    for (var i = 1; i < pts.length; i++) ctx.lineTo(pts[i][0] * W, pts[i][1] * H);
    ctx.stroke();
    ctx.restore();
  }

  function redraw(p, live) {
    var el = p.el, W = el.clientWidth, H = el.clientHeight; if (!W || !H) return;
    var dpr = Math.min(window.devicePixelRatio || 1, 2);
    var cw = Math.round(W * dpr), ch = Math.round(H * dpr);
    if (p.cv.width !== cw || p.cv.height !== ch) { p.cv.width = cw; p.cv.height = ch; }
    var ctx = p.cv.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, W, H);
    var list = data[p.n] || [];
    for (var i = 0; i < list.length; i++) if (list[i].t === "pen" || list[i].t === "hl") drawStroke(ctx, list[i], W, H);
    if (live) drawStroke(ctx, live, W, H);
  }

  function renderDom(p) {
    var focusEl = p.ov.querySelector(".ce-tx:focus");
    if (focusEl) return;
    [].slice.call(p.ov.querySelectorAll(".ce-it")).forEach(function (n) { n.remove(); });
    var list = data[p.n] || [];
    list.forEach(function (it, idx) {
      if (it.t === "tick") {
        var d = document.createElement("div");
        d.className = "ce-it ce-tick"; d.dataset.i = idx;
        d.style.left = it.x * 100 + "%"; d.style.top = it.y * 100 + "%";
        d.innerHTML = TICK(it.c || "#1a8f3c"); if (it.k) d.style.width = d.style.height = "calc(var(--w,300px)*.05*" + it.k + ")";
        p.ov.appendChild(d);
      } else if (it.t === "text") {
        p.ov.appendChild(textNode(p, it, idx));
      }
    });
  }

  function textNode(p, it, idx) {
    var d = document.createElement("div");
    d.className = "ce-it ce-tx"; d.dataset.i = idx; d.contentEditable = "true"; d.spellcheck = false;
    d.style.left = it.x * 100 + "%"; d.style.top = it.y * 100 + "%"; d.style.color = it.c || "#111"; if (it.k) d.style.fontSize = "calc(var(--w,300px)*.026*" + it.k + ")";
    d.textContent = it.s || "";
    d.addEventListener("input", function () { it.s = d.textContent; save(); });
    d.addEventListener("blur", function () {
      if (!d.textContent.trim()) { var l = items(p.n), k = l.indexOf(it); if (k >= 0) l.splice(k, 1); save(); }
      renderDom(p);
    });
    d.addEventListener("pointerdown", function (e) { e.stopPropagation(); });
    d.addEventListener("click", function (e) { e.stopPropagation(); });
    return d;
  }

  function pos(p, e) {
    var r = p.el.getBoundingClientRect();
    return [r3((e.clientX - r.left) / r.width), r3((e.clientY - r.top) / r.height)];
  }

  function setTool(t) {
    tool = t;
    var active = t !== "none";
    pages.forEach(function (p) {
      p.ov.classList.toggle("on", active);
      /* A tool on means the page must not move under the finger: the overlay takes the gesture. */
      p.ov.style.touchAction = active ? "none" : "pan-y pinch-zoom";
    });
    try { document.documentElement.classList.toggle("ce-draw-on", active); } catch (e) {}
    if (bar) [].forEach.call(bar.querySelectorAll("[data-tool]"), function (b) { b.setAttribute("aria-pressed", b.dataset.tool === t ? "true" : "false"); });
  }

  function attach(el) {
    if (el.__ce) return;
    var host = el;
    if (el.tagName === "IMG" || el.tagName === "CANVAS") {
      var w = document.createElement("div"); w.className = "ce-pw";
      el.parentNode.insertBefore(w, el); w.appendChild(el); host = w;
    } else { if (getComputedStyle(el).position === "static") el.style.position = "relative"; }
    var p = { n: ++count, el: host };
    el.__ce = true;
    p.ov = document.createElement("div"); p.ov.className = "ce-ov";
    p.cv = document.createElement("canvas"); p.cv.className = "ce-cv";
    p.ov.appendChild(p.cv); host.appendChild(p.ov);
    pages.push(p);
    setVar(p); redraw(p); renderDom(p);
    if (window.ResizeObserver) new ResizeObserver(function () { setVar(p); redraw(p); }).observe(host);
    p.ov.classList.toggle("on", tool !== "none");
    p.ov.style.touchAction = (tool !== "none") ? "none" : "pan-y pinch-zoom";

    var cur = null;
    p.ov.addEventListener("pointerdown", function (e) {
      if (tool !== "pen" && tool !== "hl") return;
      e.preventDefault();
      try { p.ov.setPointerCapture(e.pointerId); } catch (x) {}
      cur = { t: tool, c: TS[tool].c, k: TS[tool].k, p: [pos(p, e)] };
    });
    p.ov.addEventListener("pointermove", function (e) {
      if (!cur) return;
      e.preventDefault();
      var q = pos(p, e), last = cur.p[cur.p.length - 1];
      if (Math.abs(q[0] - last[0]) + Math.abs(q[1] - last[1]) < 0.0015) return;
      cur.p.push(q); redraw(p, cur);
    });
    function end() {
      if (!cur) return;
      var s = cur; cur = null;
      items(p.n).push(s); hist.push({ n: p.n, it: s }); redoS.length = 0; save(); redraw(p);
    }
    p.ov.addEventListener("pointerup", end);
    p.ov.addEventListener("pointercancel", function () { if (cur) { cur = null; redraw(p); } });
    p.ov.addEventListener("touchstart", function (e) { if (e.touches.length > 1 && cur) { cur = null; redraw(p); } }, { passive: true });
    p.ov.addEventListener("touchmove", function (e) { if (cur && e.touches.length === 1 && e.cancelable) e.preventDefault(); }, { passive: false });

    p.ov.addEventListener("click", function (e) {
      if (tool === "pen" || tool === "hl" || tool === "none") return;
      var q = pos(p, e), list = items(p.n);
      var hit = e.target.closest ? e.target.closest(".ce-it") : null;
      if (tool === "erase") {
        if (hit) { var it = list[+hit.dataset.i]; var k = list.indexOf(it); if (k >= 0) list.splice(k, 1); }
        else {
          for (var i = list.length - 1; i >= 0; i--) {
            var s = list[i]; if (s.t !== "pen" && s.t !== "hl") continue;
            var near = s.p.some(function (pt) { return Math.abs(pt[0] - q[0]) < 0.03 && Math.abs(pt[1] - q[1]) < 0.03 * (p.el.clientWidth / p.el.clientHeight); });
            if (near) { list.splice(i, 1); break; }
          }
        }
        save(); redraw(p); renderDom(p); return;
      }
      if (tool === "tick") {
        if (hit && hit.classList.contains("ce-tick")) { var t2 = list[+hit.dataset.i]; var k2 = list.indexOf(t2); if (k2 >= 0) list.splice(k2, 1); }
        else if (!hit) { var ti = { t: "tick", x: q[0], y: q[1], c: TS.tick.c, k: TS.tick.k }; list.push(ti); hist.push({ n: p.n, it: ti }); }
        save(); renderDom(p); return;
      }
      if (tool === "text") {
        if (hit) return;
        var tx = { t: "text", x: q[0], y: q[1], s: "", c: TS.text.c, k: TS.text.k }; list.push(tx); hist.push({ n: p.n, it: tx });
        renderDom(p);
        var nodes = p.ov.querySelectorAll(".ce-tx"), node = nodes[nodes.length - 1];
        if (node) setTimeout(function () { node.focus(); }, 0);
      }
    });
  }

  function undo() {
    while (hist.length) {
      var h = hist.pop(), l = data[h.n] || [], k = l.indexOf(h.it);
      if (k >= 0) {
        l.splice(k, 1); redoS.push(h); save();
        var pg = pages.filter(function (x) { return x.n === h.n; })[0];
        if (pg) { redraw(pg); renderDom(pg); }
        return;
      }
    }
  }
  function redo() {
    var h = redoS.pop(); if (!h) return;
    (data[h.n] = data[h.n] || []).push(h.it); hist.push(h); save();
    var pg = pages.filter(function (x) { return x.n === h.n; })[0];
    if (pg) { redraw(pg); renderDom(pg); }
  }

  function clearAll() {
    if (!window.confirm("Clear all your marks on this book?")) return;
    data = {}; hist = []; save();
    pages.forEach(function (p) { redraw(p); renderDom(p); });
  }

  var IC = {
    none: '<svg viewBox="0 0 24 24"><path d="M12 3v18M8 7l4-4 4 4M8 17l4 4 4-4"/></svg>',
    pen: '<svg viewBox="0 0 24 24"><path d="M4 20l1-4L16.5 4.5a2.1 2.1 0 013 3L8 19z"/><path d="M14.5 6.5l3 3"/></svg>',
    hl: '<svg viewBox="0 0 24 24"><path d="M9 15l7-7 3 3-7 7H9z"/><path d="M14 10l3 3M5 21h9"/></svg>',
    erase: '<svg viewBox="0 0 24 24"><path d="M20 20H10M6 15l8-8a2 2 0 012.8 0l2.2 2.2a2 2 0 010 2.8L13 18H9z"/></svg>',
    text: '<svg viewBox="0 0 24 24"><path d="M5 20L12 4l7 16M8 14h8"/></svg>',
    tick: '<svg viewBox="0 0 24 24"><rect x="4" y="4" width="16" height="16" rx="3"/><path d="M8 12.5l3 3 5-6"/></svg>',
    undo: '<svg viewBox="0 0 24 24"><path d="M9 7L4 12l5 5"/><path d="M4 12h10a6 6 0 010 8h-3"/></svg>',
    redo: '<svg viewBox="0 0 24 24"><path d="M15 7l5 5-5 5"/><path d="M20 12H10a6 6 0 000 8h3"/></svg>',
    clear: '<svg viewBox="0 0 24 24"><path d="M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13"/></svg>',
    eye: '<svg viewBox="0 0 24 24"><path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/></svg>',
    eyeoff: '<svg viewBox="0 0 24 24"><path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/><path d="M4 4l16 16"/></svg>'
  };
  var LBL = { none: "Scroll", pen: "Pen", hl: "Highlighter", erase: "Eraser", text: "Text", tick: "Tick" };
  function buildBar() {
    bar = document.createElement("div"); bar.id = "ceEditBar"; bar.setAttribute("data-open", "true"); bar.setAttribute("data-hidden", "false");
    var h = "";
    ["pen", "hl", "erase", "text", "tick"].forEach(function (t, i) {
      var cb = TS[t] ? '<i class="ce-cb" style="background:' + TS[t].c + '"></i>' : "";
      h += '<button type="button" class="ce-hidable" data-ic="' + t + '" data-tool="' + t + '" aria-label="' + LBL[t] + '" aria-pressed="false">' + IC[t] + cb + '</button>';
    });
    h += '<span class="ce-sep ce-hidable"></span>';
    h += '<button type="button" class="ce-hidable" data-ic="undo" id="ceUndo" aria-label="Undo">' + IC.undo + '</button><button type="button" class="ce-hidable" data-ic="redo" id="ceRedo" aria-label="Redo">' + IC.redo + '</button><button type="button" class="ce-hidable" data-ic="clear" id="ceClear" aria-label="Clear all">' + IC.clear + '</button>';
    h += '<button type="button" data-ic="eye" id="ceEye" aria-label="Hide toolbar">' + IC.eye + '</button>';
    h += '<div id="cePop" hidden><div class="ce-cs"></div><label class="ce-sz"><span>Size</span><input type="range" id="ceSize" min="0.5" max="3" step="0.1"><span class="ce-sv"></span></label></div>';
    bar.innerHTML = h;
    document.body.appendChild(bar);
    var pop = bar.querySelector("#cePop"); document.body.appendChild(pop); var cs = pop.querySelector(".ce-cs"), rg = pop.querySelector("#ceSize"), sv = pop.querySelector(".ce-sv"), ptool = "pen", lp = 0, lpHit = 0;
    COLORS.forEach(function (c, i) { var b = document.createElement("button"); b.type = "button"; b.className = "ce-dot"; b.setAttribute("data-color", c); b.setAttribute("aria-label", "Colour " + (i + 1)); b.style.color = c; cs.appendChild(b); });
    var plus = document.createElement("label"); plus.className = "ce-plus"; plus.setAttribute("aria-label", "More colours"); plus.innerHTML = '+<input type="color" value="#ff5722">'; cs.appendChild(plus);
    function paint() {
      var cur = TS[ptool]; rg.value = cur.k; sv.textContent = (+cur.k).toFixed(1);
      [].forEach.call(cs.querySelectorAll("[data-color]"), function (x) { x.setAttribute("aria-pressed", x.dataset.color === cur.c ? "true" : "false"); });
      var cb = bar.querySelector('[data-tool="' + ptool + '"] .ce-cb'); if (cb) cb.style.background = cur.c;
    }
    function hide() { pop.hidden = true; }
    function show(t, btn) {
      ptool = t; setTool(t); pop.hidden = false; paint();
      pop.style.left = "0px"; pop.style.top = "0px";
      var r = btn.getBoundingClientRect(), W = window.innerWidth, H = window.innerHeight, pw = pop.offsetWidth, ph = pop.offsetHeight;
      var br = bar.getBoundingClientRect();
      var x = Math.max(8, Math.min(W - pw - 8, r.left + r.width / 2 - pw / 2)), y = Math.max(8, br.top - ph - 10);
      pop.style.left = x + "px"; pop.style.top = y + "px";
    }
    bar.addEventListener("pointerdown", function (e) {
      var b = e.target.closest("[data-tool]"); if (!b || !TS[b.dataset.tool]) return;
      lpHit = 0; lp = setTimeout(function () { lp = 0; lpHit = 1; show(b.dataset.tool, b); }, 450);
    });
    function cancel() { if (lp) { clearTimeout(lp); lp = 0; } }
    bar.addEventListener("pointerup", cancel); bar.addEventListener("pointerleave", cancel); bar.addEventListener("pointercancel", cancel);
    bar.addEventListener("contextmenu", function (e) { e.preventDefault(); });
    rg.addEventListener("input", function () { TS[ptool].k = parseFloat(rg.value) || 1; sv.textContent = (+TS[ptool].k).toFixed(1); });
    plus.querySelector("input").addEventListener("input", function (e) { TS[ptool].c = e.target.value; paint(); });
    pop.addEventListener("click", function (e) { var b = e.target.closest("[data-color]"); if (b) { TS[ptool].c = b.dataset.color; paint(); } });
    document.addEventListener("pointerdown", function (e) { if (!pop.hidden && !pop.contains(e.target) && !(e.target.closest && e.target.closest("[data-tool]") && lp)) { if (!bar.contains(e.target) || !e.target.closest("[data-tool]")) hide(); } }, true);
    bar.addEventListener("click", function (e) {
      var b = e.target.closest("button"); if (!b) return;
      if (b.dataset.tool) { if (lpHit) { lpHit = 0; return; } hide(); setTool(tool === b.dataset.tool ? "none" : b.dataset.tool); return; }
      if (b.id === "ceUndo") undo();
      if (b.id === "ceRedo") redo();
      if (b.id === "ceClear") clearAll();
      if (b.id === "ceEye") {
        var hid = bar.getAttribute("data-hidden") !== "true"; hide();
        bar.setAttribute("data-hidden", hid ? "true" : "false"); b.innerHTML = hid ? IC.eyeoff : IC.eye; b.setAttribute("aria-label", hid ? "Show toolbar" : "Hide toolbar");
        if (hid) setTool("none");
      }
    });
    var rt = document.querySelector("main"); if (rt) { rt.style.paddingBottom = "calc(120px + env(safe-area-inset-bottom))"; }
    try {
      var tip = document.createElement("div"); tip.id = "ceTip"; tip.textContent = "Tip: tap a tool to draw - the page stays put while it is on. Tap the same tool again to scroll the book. Hold a tool for colour and size.";
      tip.style.cssText = "position:fixed;left:50%;bottom:calc(68px + env(safe-area-inset-bottom));transform:translateX(-50%);max-width:min(360px,90vw);padding:8px 12px;border-radius:var(--ne-r-md);background:var(--ne-elevated);color:var(--ne-text);border:1px solid var(--ne-border-strong);font:600 11.5px/1.35 system-ui,sans-serif;z-index:70;pointer-events:none;opacity:0;transition:opacity .35s;text-align:center;box-shadow:var(--ne-shadow-md)";
      document.body.appendChild(tip);
      setTimeout(function () { tip.style.opacity = "1"; }, 600);
      setTimeout(function () { tip.style.opacity = "0"; }, 5600);
      setTimeout(function () { tip.remove(); }, 6200);
    } catch (e) {}
  }

  CE.init = function (opts) {
    root = opts.root; key = String(opts.key || "doc").slice(0, 80);
    load(); buildBar();
    [].forEach.call(root.querySelectorAll(".pg"), attach);
    new MutationObserver(function (muts) {
      muts.forEach(function (m) { [].forEach.call(m.addedNodes, function (n) { if (n.nodeType === 1 && n.classList && n.classList.contains("pg")) attach(n); }); });
    }).observe(root, { childList: true });
  };
  CE.attach = attach;
})();
