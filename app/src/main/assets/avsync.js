(() => {
  if (window.__avSyncFixV2) return; // يمنع التحميل مرتين
  window.__avSyncFixV2 = true;

  // قيمة موجبة = تأخير الصوت | قيمة سالبة = تأخير الصورة
  let value = 0;

  /* ---------------- تأخير الصوت ---------------- */
  let ctx = null;
  const audioNodes = new WeakMap();

  function getCtx() {
    if (!ctx) ctx = new (window.AudioContext || window.webkitAudioContext)();
    return ctx;
  }

  function hookAudio(video) {
    if (audioNodes.has(video)) return audioNodes.get(video);
    try {
      const c = getCtx();
      const src = c.createMediaElementSource(video);
      const delay = c.createDelay(10);
      src.connect(delay);
      delay.connect(c.destination);
      audioNodes.set(video, delay);
      return delay;
    } catch (e) {
      console.warn("[AV Sync Fix] تعذر ربط الصوت:", e);
      return null;
    }
  }

  function resumeCtx() {
    if (ctx && ctx.state === "suspended") ctx.resume().catch(() => {});
  }

  /* ---------------- تأخير الصورة ---------------- */
  const vctl = new Map();
  const BUDGET = 120 * 1024 * 1024; // ميزانية ذاكرة تقريبية لتخزين الفريمات

  // كل ما التأخير يزيد، بنقلل الجودة وعدد الفريمات في الثانية عشان الذاكرة متخلصش
  function plan(delayMs, aspect) {
    const secs = Math.max(delayMs / 1000, 0.1);
    for (const fps of [30, 24, 20, 15, 12]) {
      const w = Math.sqrt(BUDGET / (4 * secs * fps) / aspect);
      if (w >= 480 || fps === 12) {
        return { fps, width: Math.max(240, Math.min(720, Math.floor(w))) };
      }
    }
  }

  function enableVideoDelay(video, ms) {
    let c = vctl.get(video);
    if (c) { c.delay = ms; return; }
    if (!video.parentNode) return;

    const canvas = document.createElement("canvas");
    canvas.style.cssText = "position:absolute;pointer-events:none;";
    video.after(canvas);

    c = {
      canvas, ctx2d: canvas.getContext("2d"),
      buf: [], delay: ms, alive: true, busy: false, lastDrawn: null,
      lastMt: -1, plan: null, planKey: "",
      prevOpacity: video.style.getPropertyValue("opacity"),
      prevPriority: video.style.getPropertyPriority("opacity"),
      onSeek: null,
    };
    vctl.set(video, c);

    // mt = وقت الفريم داخل الفيديو (media time) عشان الإيقاف والتقديم يشتغلوا صح
    function grab(mt) {
      if (!c.alive || c.busy || video.readyState < 2 || !video.videoWidth) return;
      if (mt === undefined) mt = video.currentTime;
      const aspect = video.videoHeight / video.videoWidth;
      const key = c.delay + ":" + aspect.toFixed(3);
      if (c.planKey !== key) { c.plan = plan(c.delay, aspect); c.planKey = key; }
      const d = mt - c.lastMt;
      if (d >= 0 && d < 1 / c.plan.fps - 0.004) return; // تخطّي لتقليل عدد الفريمات
      c.busy = true;
      c.lastMt = mt;
      createImageBitmap(video, { resizeWidth: c.plan.width, resizeQuality: "low" })
        .then((bmp) => {
          c.busy = false;
          if (!c.alive) { bmp.close(); return; }
          c.buf.push({ mt, b: bmp });
          while (c.buf.length > 800) c.buf.shift().b.close();
        })
        .catch(() => { c.busy = false; });
    }

    function schedule() {
      if (!c.alive) return;
      if (video.requestVideoFrameCallback) {
        video.requestVideoFrameCallback((now, meta) => {
          grab(meta && meta.mediaTime);
          schedule();
        });
      } else {
        requestAnimationFrame(() => { grab(); schedule(); });
      }
    }

    function draw() {
      if (!c.alive) return;
      if (!video.isConnected) { disableVideoDelay(video); return; }

      const fs = document.fullscreenElement === video;
      canvas.style.display = fs ? "none" : "";
      video.style.setProperty("opacity", fs ? "1" : "0", "important");

      const target = video.currentTime - c.delay / 1000;
      let idx = -1;
      for (let i = 0; i < c.buf.length; i++) {
        if (c.buf[i].mt <= target) idx = i; else break;
      }
      if (idx > 0) {
        for (let k = 0; k < idx; k++) c.buf[k].b.close();
        c.buf.splice(0, idx);
        idx = 0;
      }
      const frame = idx >= 0 ? c.buf[0] : (c.lastDrawn ? null : c.buf[0]);
      if (frame && frame !== c.lastDrawn) {
        if (canvas.width !== frame.b.width || canvas.height !== frame.b.height) {
          canvas.width = frame.b.width;
          canvas.height = frame.b.height;
        }
        c.ctx2d.drawImage(frame.b, 0, 0);
        c.lastDrawn = frame;
      }

      canvas.style.left = video.offsetLeft + "px";
      canvas.style.top = video.offsetTop + "px";
      canvas.style.width = video.offsetWidth + "px";
      canvas.style.height = video.offsetHeight + "px";
      canvas.style.objectFit = getComputedStyle(video).objectFit || "contain";
      requestAnimationFrame(draw);
    }

    c.onSeek = () => {
      c.buf.forEach((f) => f.b.close());
      c.buf = [];
      c.lastDrawn = null;
      c.lastMt = -1;
    };
    video.addEventListener("seeking", c.onSeek);

    grab();
    schedule();
    requestAnimationFrame(draw);
  }

  function disableVideoDelay(video) {
    const c = vctl.get(video);
    if (!c) return;
    c.alive = false;
    video.removeEventListener("seeking", c.onSeek);
    c.buf.forEach((f) => f.b.close());
    c.buf = [];
    c.canvas.remove();
    if (c.prevOpacity) video.style.setProperty("opacity", c.prevOpacity, c.prevPriority);
    else video.style.removeProperty("opacity");
    vctl.delete(video);
  }

  /* ---------------- التطبيق ---------------- */
  function applyTo(video) {
    // صفحة التشغيل المنفصل (صورة + صوت) بتزامن الصوت بنفسها
    if (document.documentElement.hasAttribute("data-avsync-split")) return;
    if (value > 0) {
      const node = hookAudio(video);
      if (node) node.delayTime.value = value / 1000;
    } else {
      const node = audioNodes.get(video);
      if (node) node.delayTime.value = 0;
    }
    if (value < 0) enableVideoDelay(video, -value);
    else disableVideoDelay(video);
  }

  function applyAll() {
    document.querySelectorAll("video").forEach(applyTo);
    if (value > 0) resumeCtx();
  }

  function onPlay(e) {
    if (e.target instanceof HTMLVideoElement) {
      applyTo(e.target);
      if (value > 0) resumeCtx();
    }
  }
  document.addEventListener("play", onPlay, true);
  document.addEventListener("playing", onPlay, true);
  ["click", "keydown", "touchstart"].forEach((ev) =>
    document.addEventListener(ev, resumeCtx, true)
  );

  // فيسبوك بيضيف فيديوهات جديدة مع السكرول (مع throttle عشان الأداء)
  let timer = null;
  const mo = new MutationObserver(() => {
    if (value === 0 || timer) return;
    timer = setTimeout(() => { timer = null; applyAll(); }, 400);
  });
  function startObserver() {
    mo.observe(document.documentElement, { childList: true, subtree: true });
  }
  if (document.documentElement) startObserver();
  else document.addEventListener("DOMContentLoaded", startObserver);

  function setValue(v) {
    value = Number(v) || 0;
    applyAll();
  }

  window.__avSetValue = setValue;
})();
