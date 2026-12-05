/* Crazy E-Book page markup: tick, pen, highlight, text, erase, undo.
   Marks are saved on this device only (localStorage). Nothing is uploaded and the book file is never changed. */
(function () {
  "use strict";
  var CE = window.CEEdit = {};
  var COLORS = ["#d93025", "#1a56db", "#111111"];
  var HL = "rgba(255,214,0,.42)";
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
    "#ceEditBar{position:fixed;left:50%;transform:translateX(-50%);bottom:max(14px,env(safe-area-inset-bottom));z-index:60;display:flex;flex-wrap:wrap;justify-content:center;gap:6px;max-width:94vw;padding:8px;border-radius:20px;background:rgba(16,26,53,.96);border:1px solid rgba(255,255,255,.14);box-shadow:0 10px 30px rgba(0,0,0,.4);line-height:1.2}" +
    "#ceEditBar button{min-height:40px;min-width:40px;padding:0 12px;border-radius:999px;border:1px solid rgba(255,255,255,.2);background:transparent;color:#eaf1ff;font:800 13px system-ui,sans-serif;cursor:pointer}" +
    "#ceEditBar button[aria-pressed=true]{background:#8fd3e8;border-color:#8fd3e8;color:#07203a}" +
    "#ceEditBar .ce-dot{min-width:30px;width:30px;height:30px;min-height:30px;padding:0;border-width:3px}" +
    "#ceEditBar .ce-dot[aria-pressed=true]{border-color:#fff;background:currentColor}" +
    "#ceEditBar[data-open=false] .ce-tools{display:none}" +
    "#ceEditBar .ce-tools{display:flex;flex-wrap:wrap;justify-content:center;gap:6px}" +
    "#ceEditBar[data-open=false]{padding:6px}" +
    "#ceEditBar[data-open=false] #ceEditToggle{background:#8fd3e8;border-color:#8fd3e8;color:#07203a}";
  document.head.appendChild(css);

  var TICK = function (c) { return '<svg viewBox="0 0 24 24" fill="none" stroke="' + c + '" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"><path d="M3.5 12.8l5.6 5.6L20.5 6.2"/></svg>'; };

  function setVar(p) { p.el.style.setProperty("--w", p.el.clientWidth + "px"); }

  function drawStroke(ctx, s, W, H) {
    var pts = s.p; if (!pts || !pts.length) return;
    ctx.save();
    ctx.lineCap = "round"; ctx.lineJoin = "round";
    if (s.t === "hl") { ctx.strokeStyle = HL; ctx.lineWidth = W * 0.026; ctx.globalCompositeOperation = "multiply"; }
    else { ctx.strokeStyle = s.c; ctx.lineWidth = Math.max(1.5, W * 0.0042); }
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
    d.style.left = it.x * 100 + "%"; d.style.top = it.y * 100 + "%"; d.style.color = it.c || "#111";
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
      p.ov.style.touchAction = (t === "pen" || t === "hl") ? "none" : "pan-y pinch-zoom";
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
      cur = { t: tool, c: color, p: [pos(p, e)] };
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
    p.ov.addEventListener("pointercancel", end);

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
        var tx = { t: "text", x: q[0], y: q[1], s: "", c: color }; list.push(tx); hist.push({ n: p.n, it: tx });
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
    bar = document.createElement("div"); bar.id = "ceEditBar"; bar.setAttribute("data-open", "false");
    var h = '<button type="button" id="ceEditToggle" aria-expanded="false">Mark up</button><div class="ce-tools">' +
      '<button type="button" data-tool="none" aria-pressed="true">Scroll</button>' +
      '<button type="button" data-tool="tick" aria-pressed="false">Tick</button>' +
      '<button type="button" data-tool="pen" aria-pressed="false">Pen</button>' +
      '<button type="button" data-tool="hl" aria-pressed="false">Highlight</button>' +
      '<button type="button" data-tool="text" aria-pressed="false">Text</button>' +
      '<button type="button" data-tool="erase" aria-pressed="false">Erase</button>';
    COLORS.forEach(function (c, i) { h += '<button type="button" class="ce-dot" data-color="' + c + '" aria-label="Colour ' + (i + 1) + '" aria-pressed="' + (i === 0 ? "true" : "false") + '" style="color:' + c + ';border-color:' + c + '"></button>'; });
    h += '<button type="button" id="ceUndo">Undo</button><button type="button" id="ceClear">Clear all</button></div>';
    bar.innerHTML = h;
    document.body.appendChild(bar);
    bar.addEventListener("click", function (e) {
      var b = e.target.closest("button"); if (!b) return;
      if (b.id === "ceEditToggle") {
        var open = bar.getAttribute("data-open") !== "true";
        bar.setAttribute("data-open", open ? "true" : "false"); b.setAttribute("aria-expanded", open ? "true" : "false");
        b.textContent = open ? "Done" : "Mark up";
        if (!open) setTool("none");
        return;
      }
      if (b.dataset.tool) { setTool(b.dataset.tool); return; }
      if (b.dataset.color) { color = b.dataset.color; [].forEach.call(bar.querySelectorAll("[data-color]"), function (x) { x.setAttribute("aria-pressed", x === b ? "true" : "false"); }); return; }
      if (b.id === "ceUndo") undo();
      if (b.id === "ceClear") clearAll();
    });
    var rootEl = document.querySelector("main"); if (rootEl) rootEl.style.paddingBottom = "90px";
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
