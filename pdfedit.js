/* Crazy E-Book page markup: tick, pen, highlight, text, erase, undo.
   Marks are saved on this device only (localStorage). Nothing is uploaded and the book file is never changed. */
(function () {
  "use strict";
  var CE = window.CEEdit = {};
  var COLORS = ["#d93025", "#f57c00", "#fbc02d", "#1e9e4a", "#1a56db", "#7b3fe4", "#e91e8c", "#111111", "#ffffff"];
  var HL = "rgba(255,214,0,.42)";
  var sizeK = 1; try { var _k = parseFloat(localStorage.getItem("ceSizeK")); if (_k >= 0.5 && _k <= 3) sizeK = _k; } catch (e) {}
  var tool = "none", color = COLORS[0], key = "", data = {}, hist = [], pages = [], root = null, bar = null, count = 0;

  function load() { try { data = JSON.parse(localStorage.getItem("ceedit:" + key) || "{}") || {}; } catch (e) { data = {}; } }
  function save() { try { localStorage.setItem("ceedit:" + key, JSON.stringify(data)); } catch (e) {} }
  function items(n) { return data[n] || (data[n] = []); }
  function r3(v) { return Math.round(v * 10000) / 10000; }

  var css = document.createElement("style");
  css.textContent =
    ".ce-pw{position:relative;line-height:0}" +
    ".ce-ov{position:absolute;left:0;top:0;right:0;bottom:0;z-index:3;pointer-events:none}" +
    ".ce-ov.on{pointer-events:auto}" +
    ".ce-cv{position:absolute;left:0;top:0;width:100%;height:100%;pointer-events:none}" +
    ".ce-it{position:absolute;transform:translate(-50%,-50%);line-height:1}" +
    ".ce-tick{width:calc(var(--w,300px)*.05);height:calc(var(--w,300px)*.05)}" +
    ".ce-tick svg{display:block;width:100%;height:100%}" +
    ".ce-tx{transform:none;min-width:2ch;font:600 calc(var(--w,300px)*.026)/1.15 system-ui,sans-serif;white-space:pre-wrap;outline:1px dashed rgba(26,86,219,.55);padding:1px 3px;border-radius:3px;background:rgba(255,255,255,.35)}" +
    ".ce-tx:focus{outline:2px solid #1a56db;background:rgba(255,255,255,.7)}" +
    "#ceEditBar{position:fixed;left:0;right:0;bottom:0;transform:none;max-width:none;width:100%;z-index:60;display:flex;flex-wrap:nowrap;align-items:center;gap:6px;padding:6px 8px;padding-bottom:max(6px,env(safe-area-inset-bottom));border-radius:14px 14px 0 0;background:rgba(16,26,53,.97);border-top:1px solid rgba(255,255,255,.14);box-shadow:0 -6px 20px rgba(0,0,0,.35);line-height:1.2;overflow-x:auto;scrollbar-width:none;touch-action:pan-x}" +
    "#ceEditBar::-webkit-scrollbar{display:none}" +
    "#ceEditBar button{flex:0 0 auto;min-height:30px;min-width:0;padding:0 4px;border-radius:999px;border:1px solid rgba(255,255,255,.2);background:transparent;color:#eaf1ff;font:800 10px system-ui,sans-serif;cursor:pointer;white-space:nowrap}" +
    "#ceEditBar{gap:3px;padding:5px 4px;overflow:visible}#ceEditBar .ce-tools{gap:3px;flex:1 1 auto;min-width:0;justify-content:space-between}" +
    "#ceSwatch{flex:0 0 auto!important;width:30px;padding:0!important;display:flex;align-items:center;justify-content:center;-webkit-touch-callout:none}#ceSwatch i{display:block;width:18px;height:18px;border-radius:50%;background:currentColor;border:2px solid #fff;box-shadow:0 0 0 1px rgba(0,0,0,.35)}" +
    "#cePop{position:fixed;left:0;top:0;max-width:calc(100vw - 16px);display:flex;flex-direction:column;gap:10px;padding:12px 14px;border-radius:14px;background:rgba(16,26,53,.98);border:1px solid rgba(255,255,255,.18);box-shadow:0 8px 24px rgba(0,0,0,.4);color:#eaf1ff;font:700 12px system-ui,sans-serif;z-index:61}#cePop[hidden]{display:none}#cePop .ce-cs{display:flex;flex-wrap:wrap;gap:10px;max-width:210px}#cePop .ce-dot{width:30px!important;min-width:30px!important;height:30px!important;min-height:30px!important;padding:0!important;border-width:0!important;background:currentColor!important;box-shadow:0 0 0 1px rgba(128,128,128,.55);outline:0}#cePop .ce-dot[aria-pressed=true]{outline:3px solid #3aa0ff;outline-offset:2px}#cePop .ce-sz{display:flex;align-items:center;gap:10px}#cePop input{width:140px}" +
    "#ceEditBar button[aria-pressed=true]{background:#8fd3e8;border-color:#8fd3e8;color:#07203a}" +
    "#ceEditBar .ce-dot{min-width:26px;width:26px;height:26px;min-height:26px;padding:0;border-width:3px}" +
    "#ceEditBar .ce-dot[aria-pressed=true]{border-color:#fff;background:currentColor}" +
    "#ceEditBar[data-open=false] .ce-tools{display:none}" +
    "#ceEditBar .ce-tools{display:flex;flex-wrap:nowrap;align-items:center;gap:6px}" +
    "#ceEditBar[data-open=false] #ceEditToggle{background:#8fd3e8;border-color:#8fd3e8;color:#07203a}" +
    "#ceGrip{flex:0 0 auto;display:flex;align-items:center;justify-content:center;width:16px;min-height:36px;color:#9fb0d0;cursor:grab;touch-action:none;user-select:none;-webkit-user-select:none}" +
    "#ceEditBar[data-open=false][data-dock=bottom],#ceEditBar[data-open=false][data-dock=top]{justify-content:center}" +
    "#ceEditBar[data-dock=top]{top:var(--hh,0px);bottom:auto;border-radius:0 0 14px 14px;border-top:0;border-bottom:1px solid rgba(255,255,255,.14);box-shadow:0 6px 20px rgba(0,0,0,.35);padding-bottom:6px}" +
    "#ceEditBar[data-dock=left],#ceEditBar[data-dock=right]{top:var(--hh,0px);bottom:0;width:76px;flex-direction:column;align-items:stretch;overflow-x:hidden;overflow-y:auto;padding:8px 6px;padding-bottom:8px;touch-action:pan-y}" +
    "#ceEditBar[data-dock=right]{left:auto;right:0;border-radius:14px 0 0 14px;border-top:0;border-left:1px solid rgba(255,255,255,.14);box-shadow:-6px 0 20px rgba(0,0,0,.35)}" +
    "#ceEditBar[data-dock=left]{right:auto;left:0;border-radius:0 14px 14px 0;border-top:0;border-right:1px solid rgba(255,255,255,.14);box-shadow:6px 0 20px rgba(0,0,0,.35)}" +
    "#ceEditBar[data-dock=left] .ce-tools,#ceEditBar[data-dock=right] .ce-tools{flex-direction:column;align-items:stretch;width:100%}" +
    "#ceEditBar[data-dock=left] button,#ceEditBar[data-dock=right] button{width:100%;padding:0 4px;font-size:11px}" +
    "#ceEditBar[data-dock=left] .ce-dot,#ceEditBar[data-dock=right] .ce-dot{width:26px;align-self:center;padding:0}" +
    "#ceEditBar[data-dock=left] #ceGrip,#ceEditBar[data-dock=right] #ceGrip{width:100%}" +
    "#ceEditBar[data-open=false][data-dock=left],#ceEditBar[data-open=false][data-dock=right]{top:50%;bottom:auto;height:auto;transform:translateY(-50%);overflow:visible}" +
    "#ceEditBar.ce-drag{left:var(--dx,0px);top:var(--dy,0px);right:auto;bottom:auto;width:auto;height:auto;transform:none;border-radius:14px;opacity:.92;border:1px solid rgba(255,255,255,.3)}" +
    "#ceEditBar button{min-height:24px;padding:0 6px;font-size:9px;font-weight:700;letter-spacing:0}" +
    "#ceEditBar{gap:2px;padding:3px 4px}#ceEditBar .ce-tools{gap:3px;flex:0 1 auto;justify-content:center}" +
    "#ceGrip{width:14px;min-height:22px}" +
    "#ceSwatch{width:26px;min-height:24px}#ceSwatch i{width:14px;height:14px;border-width:2px}" +
    "#ceEditBar[data-dock=bottom],#ceEditBar[data-dock=top]{left:50%;right:auto;width:auto;max-width:calc(100vw - 8px);transform:translateX(-50%);border-radius:12px 12px 0 0;padding-bottom:max(3px,env(safe-area-inset-bottom))}" +
    "#ceEditBar[data-dock=top]{border-radius:0 0 12px 12px;padding-bottom:3px}" +
    "#ceEditBar[data-dock=left],#ceEditBar[data-dock=right]{top:calc(var(--hh,0px) + 6px);bottom:auto;width:46px;max-height:calc(100vh - var(--hh,0px) - 12px);padding:3px;gap:2px;border-radius:0 10px 10px 0}" +
    "#ceEditBar[data-dock=right]{border-radius:10px 0 0 10px}" +
    "#ceEditBar[data-dock=left] .ce-tools,#ceEditBar[data-dock=right] .ce-tools{gap:3px}" +
    "#ceEditBar[data-dock=left] button,#ceEditBar[data-dock=right] button{width:100%;min-height:22px;padding:0 2px;font-size:9px}" +
    "#ceEditBar[data-dock=left] #ceSwatch,#ceEditBar[data-dock=right] #ceSwatch{width:100%}" +
    "#ceEditBar.ce-drag{width:auto;transform:none}";
  document.head.appendChild(css);

  var TICK = function (c) { return '<svg viewBox="0 0 24 24" fill="none" stroke="' + c + '" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"><path d="M3.5 12.8l5.6 5.6L20.5 6.2"/></svg>'; };

  function setVar(p) { p.el.style.setProperty("--w", p.el.clientWidth + "px"); }

  function drawStroke(ctx, s, W, H) {
    var pts = s.p; if (!pts || !pts.length) return;
    ctx.save();
    ctx.lineCap = "round"; ctx.lineJoin = "round";
    if (s.t === "hl") { ctx.strokeStyle = HL; ctx.lineWidth = W * 0.026 * (s.k || 1); ctx.globalCompositeOperation = "multiply"; }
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
        d.innerHTML = TICK(it.c || "#1a8f3c");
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
    pages.forEach(function (p) {
      p.ov.classList.toggle("on", t !== "none");
      p.ov.style.touchAction = "pan-y pinch-zoom";
    });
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
    p.ov.style.touchAction = "pan-y pinch-zoom";

    var cur = null;
    p.ov.addEventListener("pointerdown", function (e) {
      if (tool !== "pen" && tool !== "hl") return;
      e.preventDefault();
      try { p.ov.setPointerCapture(e.pointerId); } catch (x) {}
      cur = { t: tool, c: color, k: sizeK, p: [pos(p, e)] };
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
      items(p.n).push(s); hist.push({ n: p.n, it: s }); save(); redraw(p);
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
        else if (!hit) { var ti = { t: "tick", x: q[0], y: q[1], c: "#1a8f3c" }; list.push(ti); hist.push({ n: p.n, it: ti }); }
        save(); renderDom(p); return;
      }
      if (tool === "text") {
        if (hit) return;
        var tx = { t: "text", x: q[0], y: q[1], s: "", c: color, k: sizeK }; list.push(tx); hist.push({ n: p.n, it: tx });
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
        l.splice(k, 1); save();
        var p = pages.filter(function (x) { return x.n === h.n; })[0];
        if (p) { redraw(p); renderDom(p); }
        return;
      }
    }
  }

  function clearAll() {
    if (!window.confirm("Clear all your marks on this book?")) return;
    data = {}; hist = []; save();
    pages.forEach(function (p) { redraw(p); renderDom(p); });
  }

  function buildBar() {
    bar = document.createElement("div"); bar.id = "ceEditBar"; bar.setAttribute("data-open", "true");
    var h = '<span id="ceGrip" role="button" aria-label="Move toolbar" title="Drag to move"><svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><circle cx="9" cy="6" r="1.8"/><circle cx="15" cy="6" r="1.8"/><circle cx="9" cy="12" r="1.8"/><circle cx="15" cy="12" r="1.8"/><circle cx="9" cy="18" r="1.8"/><circle cx="15" cy="18" r="1.8"/></svg></span><div class="ce-tools">' +
      '<button type="button" data-tool="none" aria-pressed="true">Scroll</button>' +
      '<button type="button" data-tool="tick" aria-pressed="false">Tick</button>' +
      '<button type="button" data-tool="pen" aria-pressed="false">Pen</button>' +
      '<button type="button" data-tool="hl" aria-pressed="false">Highlight</button>' +
      '<button type="button" data-tool="text" aria-pressed="false">Text</button>' +
      '<button type="button" data-tool="erase" aria-pressed="false">Erase</button>';
    h += '<button type="button" id="ceSwatch" aria-label="Colour and size (hold to change)" style="color:' + color + '"><i></i></button>';
    h += '<button type="button" id="ceUndo">Undo</button><button type="button" id="ceClear">Clear</button></div><div id="cePop" hidden><div class="ce-cs"></div><label class="ce-sz">Size<input type="range" id="ceSize" min="0.5" max="3" step="0.1"></label></div>';
    bar.innerHTML = h;
    document.body.appendChild(bar);
    (function () {
      var sw = bar.querySelector("#ceSwatch"), pop = bar.querySelector("#cePop"), cs = pop.querySelector(".ce-cs"), rg = pop.querySelector("#ceSize"), lp = 0, shown = false;
      rg.value = sizeK;
      COLORS.forEach(function (c, i) { var b = document.createElement("button"); b.type = "button"; b.className = "ce-dot"; b.setAttribute("data-color", c); b.setAttribute("aria-label", "Colour " + (i + 1)); b.setAttribute("aria-pressed", i === 0 ? "true" : "false"); b.style.color = c; b.style.borderColor = c; cs.appendChild(b); });
      function hide() { pop.hidden = true; shown = false; }
      function place() {
        var r = sw.getBoundingClientRect(), W = window.innerWidth, H = window.innerHeight, dock = bar.getAttribute("data-dock");
        pop.style.left = "0px"; pop.style.top = "0px"; pop.style.right = "auto"; pop.style.bottom = "auto";
        var pw = pop.offsetWidth, ph = pop.offsetHeight, x, y;
        if (dock === "left") { x = r.right + 10; y = r.top + r.height / 2 - ph / 2; }
        else if (dock === "right") { x = r.left - pw - 10; y = r.top + r.height / 2 - ph / 2; }
        else if (dock === "top") { x = r.left + r.width / 2 - pw / 2; y = r.bottom + 10; }
        else { x = r.left + r.width / 2 - pw / 2; y = r.top - ph - 10; }
        x = Math.max(8, Math.min(W - pw - 8, x)); y = Math.max(8, Math.min(H - ph - 8, y));
        pop.style.left = x + "px"; pop.style.top = y + "px";
      }
      function show() { pop.hidden = false; shown = true; place(); }
      sw.addEventListener("pointerdown", function (e) { shown = shown; lp = setTimeout(function () { lp = 0; pop.hidden ? show() : hide(); sw.__lp = 1; }, 450); });
      function cancel() { if (lp) { clearTimeout(lp); lp = 0; } }
      sw.addEventListener("pointerup", cancel); sw.addEventListener("pointerleave", cancel); sw.addEventListener("pointercancel", cancel);
      sw.addEventListener("contextmenu", function (e) { e.preventDefault(); });
      sw.addEventListener("click", function (e) { e.stopPropagation(); if (sw.__lp) { sw.__lp = 0; return; } if (!pop.hidden) hide(); });
      rg.addEventListener("input", function () { sizeK = parseFloat(rg.value) || 1; try { localStorage.setItem("ceSizeK", sizeK); } catch (e) {} });
      pop.addEventListener("click", function (e) { var b = e.target.closest("[data-color]"); if (b) { sw.style.color = b.dataset.color; } });
      document.addEventListener("pointerdown", function (e) { if (!pop.hidden && !pop.contains(e.target) && e.target !== sw && !sw.contains(e.target)) hide(); }, true);
    })();
    bar.addEventListener("click", function (e) {
      var b = e.target.closest("button"); if (!b) return;
      if (b.id === "ceEditToggle") {
        var open = bar.getAttribute("data-open") !== "true";
        bar.setAttribute("data-open", open ? "true" : "false"); b.setAttribute("aria-expanded", open ? "true" : "false");
        b.textContent = open ? "Done" : "Mark up"; setTimeout(function () { bar.scrollLeft = 0; bar.scrollTop = 0; }, 0);
        if (!open) setTool("none");
        return;
      }
      if (b.dataset.tool) { setTool(b.dataset.tool); return; }
      if (b.dataset.color) { color = b.dataset.color; [].forEach.call(bar.querySelectorAll("[data-color]"), function (x) { x.setAttribute("aria-pressed", x === b ? "true" : "false"); }); return; }
      if (b.id === "ceUndo") undo();
      if (b.id === "ceClear") clearAll();
    });
    var KEY_D = "ceBarDock", saved = null;
    try { saved = localStorage.getItem(KEY_D); } catch (e) {}
    if (!/^(left|right|top|bottom)$/.test(saved || "")) saved = null;
    function defDock() { return window.innerWidth > window.innerHeight ? "right" : "bottom"; }
    function setDock(d) {
      bar.setAttribute("data-dock", d);
      var hd = document.querySelector("header"); bar.style.setProperty("--hh", (hd ? hd.offsetHeight : 0) + "px");
      var rt = document.querySelector("main");
      if (rt) { rt.style.paddingBottom = d === "bottom" ? "40px" : "28px"; rt.style.paddingTop = d === "top" ? "36px" : "0"; rt.style.paddingLeft = d === "left" ? "52px" : "0"; rt.style.paddingRight = d === "right" ? "52px" : "0"; }
    }
    setDock(saved || defDock());
    try {
      var tip = document.createElement("div"); tip.id = "ceTip"; tip.textContent = "Tip: markup toolbar is open. One finger draws, two fingers scroll or zoom.";
      tip.style.cssText = "position:fixed;left:50%;top:calc(var(--hh,56px) + 8px);transform:translateX(-50%);max-width:80vw;padding:6px 10px;border-radius:10px;background:rgba(16,26,53,.92);color:#eaf1ff;font:600 11px/1.3 system-ui,sans-serif;z-index:70;pointer-events:none;opacity:0;transition:opacity .4s;text-align:center;box-shadow:0 4px 14px rgba(0,0,0,.3)";
      document.body.appendChild(tip);
      setTimeout(function () { tip.style.opacity = "1"; }, 600);
      setTimeout(function () { tip.style.opacity = "0"; }, 5600);
      setTimeout(function () { tip.remove(); }, 6200);
    } catch (e) {}
    window.addEventListener("resize", function () { if (!saved) setDock(defDock()); });
    var grip = document.getElementById("ceGrip"), drag = null;
    grip.addEventListener("pointerdown", function (e) {
      var r = bar.getBoundingClientRect(); drag = { ox: e.clientX - r.left, oy: e.clientY - r.top };
      try { grip.setPointerCapture(e.pointerId); } catch (x) {}
      bar.classList.add("ce-drag"); bar.style.setProperty("--dx", r.left + "px"); bar.style.setProperty("--dy", r.top + "px"); e.preventDefault();
    });
    grip.addEventListener("pointermove", function (e) {
      if (!drag) return;
      bar.style.setProperty("--dx", Math.max(0, Math.min(window.innerWidth - 40, e.clientX - drag.ox)) + "px");
      bar.style.setProperty("--dy", Math.max(0, Math.min(window.innerHeight - 40, e.clientY - drag.oy)) + "px");
    });
    function endDrag(e) {
      if (!drag) return; drag = null;
      var W = window.innerWidth, H = window.innerHeight, x = e.clientX, y = e.clientY;
      var dist = { left: x / W, right: (W - x) / W, top: y / H, bottom: (H - y) / H }, best = "bottom";
      Object.keys(dist).forEach(function (k) { if (dist[k] < dist[best]) best = k; });
      bar.classList.remove("ce-drag"); bar.style.removeProperty("--dx"); bar.style.removeProperty("--dy");
      saved = best; try { localStorage.setItem(KEY_D, best); } catch (x2) {}
      setDock(best);
    }
    grip.addEventListener("pointerup", endDrag); grip.addEventListener("pointercancel", endDrag);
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
