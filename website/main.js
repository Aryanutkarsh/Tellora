(() => {
  const S = window.SITE || {};
  const $ = (s, el = document) => el.querySelector(s);
  const $$ = (s, el = document) => [...el.querySelectorAll(s)];
  const reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;
  const live = $("#live");
  const say = (t) => { live.textContent = t; };

  /* ───────── Name, versions and links from site.config.js ───────── */
  if (S.name) {
    $$("[data-name]").forEach((el) => { el.textContent = S.name; });
    document.title = document.title.replace(/^[^:]+/, S.name);
  }
  $$("[data-href]").forEach((el) => { if (S[el.dataset.href]) el.href = S[el.dataset.href]; });
  $$("[data-version]").forEach((el) => { if (S[el.dataset.version]) el.textContent = "v" + S[el.dataset.version]; });
  $$("[data-year]").forEach((el) => { el.textContent = S.year || new Date().getFullYear(); });

  /* ───────── Cursor glow ───────── */
  const glow = $(".cursor-glow");
  let gx = innerWidth / 2, gy = innerHeight / 3, tx = gx, ty = gy;
  addEventListener("pointermove", (e) => { tx = e.clientX; ty = e.clientY; });
  (function follow() {
    gx += (tx - gx) * 0.12; gy += (ty - gy) * 0.12;
    glow.style.transform = `translate(${gx - 260}px, ${gy - 260}px)`;
    requestAnimationFrame(follow);
  })();

  /* ───────── Hero particle field ───────── */
  const canvas = $("#field");
  const ctx = canvas.getContext("2d");
  let W = 0, H = 0, dots = [], streaks = [], heroVisible = true;
  const mouse = { x: -999, y: -999 };
  function size() {
    const dpr = Math.min(devicePixelRatio || 1, 2);
    W = canvas.clientWidth; H = canvas.clientHeight;
    canvas.width = W * dpr; canvas.height = H * dpr;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    const n = Math.round(Math.min(110, (W * H) / 14000));
    dots = Array.from({ length: n }, () => ({
      x: Math.random() * W, y: Math.random() * H,
      vx: (Math.random() - 0.5) * 0.35, vy: (Math.random() - 0.5) * 0.35,
      r: Math.random() * 1.6 + 0.4,
    }));
  }
  canvas.parentElement.addEventListener("pointermove", (e) => {
    const r = canvas.getBoundingClientRect(); mouse.x = e.clientX - r.left; mouse.y = e.clientY - r.top;
  });
  canvas.parentElement.addEventListener("pointerleave", () => { mouse.x = mouse.y = -999; });
  function frame() {
    if (heroVisible) {
      ctx.clearRect(0, 0, W, H);
      for (const d of dots) {
        const dx = mouse.x - d.x, dy = mouse.y - d.y, dist = Math.hypot(dx, dy);
        if (dist < 160) { d.vx += dx / dist * 0.02; d.vy += dy / dist * 0.02; }
        d.vx *= 0.985; d.vy *= 0.985;
        d.vx += (Math.random() - 0.5) * 0.02; d.vy += (Math.random() - 0.5) * 0.02;
        d.x += d.vx; d.y += d.vy;
        if (d.x < 0 || d.x > W) d.vx *= -1;
        if (d.y < 0 || d.y > H) d.vy *= -1;
      }
      for (let i = 0; i < dots.length; i++) {
        for (let j = i + 1; j < dots.length; j++) {
          const a = dots[i], b = dots[j], d = Math.hypot(a.x - b.x, a.y - b.y);
          if (d < 120) {
            ctx.strokeStyle = `rgba(139,92,255,${(1 - d / 120) * 0.35})`;
            ctx.lineWidth = 1; ctx.beginPath(); ctx.moveTo(a.x, a.y); ctx.lineTo(b.x, b.y); ctx.stroke();
          }
        }
        const a = dots[i], md = Math.hypot(a.x - mouse.x, a.y - mouse.y);
        if (md < 180) {
          ctx.strokeStyle = `rgba(255,197,61,${(1 - md / 180) * 0.6})`;
          ctx.beginPath(); ctx.moveTo(a.x, a.y); ctx.lineTo(mouse.x, mouse.y); ctx.stroke();
        }
        ctx.fillStyle = "rgba(238,234,255,.7)";
        ctx.beginPath(); ctx.arc(a.x, a.y, a.r, 0, 7); ctx.fill();
      }
      // Data streaks shooting across, like packets on the link.
      if (Math.random() < 0.03) streaks.push({ x: -100, y: Math.random() * H, v: 6 + Math.random() * 10, len: 60 + Math.random() * 120 });
      streaks = streaks.filter((s) => s.x - s.len < W);
      for (const s of streaks) {
        s.x += s.v;
        const g = ctx.createLinearGradient(s.x - s.len, 0, s.x, 0);
        g.addColorStop(0, "rgba(255,197,61,0)"); g.addColorStop(1, "rgba(255,197,61,.8)");
        ctx.strokeStyle = g; ctx.lineWidth = 1.5;
        ctx.beginPath(); ctx.moveTo(s.x - s.len, s.y); ctx.lineTo(s.x, s.y); ctx.stroke();
      }
    }
    if (!reduced) requestAnimationFrame(frame);
  }
  size(); frame();
  addEventListener("resize", size);
  new IntersectionObserver(([e]) => { heroVisible = e.isIntersecting; }).observe(canvas);

  /* ───────── Scroll reveal ───────── */
  const io = new IntersectionObserver((entries) => {
    for (const e of entries) if (e.isIntersecting) { const el = e.target; el.classList.add("in"); io.unobserve(el); setTimeout(() => { el.style.transitionDelay = ""; }, 1300); }
  }, { threshold: 0.15, rootMargin: "0px 0px -40px 0px" });
  $$(".reveal").forEach((el, i) => {
    el.style.transitionDelay = (el.closest(".bento, .stats, .downloads") ? (i % 4) * 80 : 0) + "ms";
    io.observe(el);
  });

  /* ───────── 3D tilt + spotlight ───────── */
  if (!reduced && matchMedia("(hover: hover)").matches) {
    $$(".tilt").forEach((el) => {
      const max = el.classList.contains("scene-inner") ? 16 : 7;
      el.addEventListener("pointermove", (e) => {
        const r = el.getBoundingClientRect();
        const px = (e.clientX - r.left) / r.width, py = (e.clientY - r.top) / r.height;
        el.style.transform = `perspective(900px) rotateY(${(px - 0.5) * max}deg) rotateX(${(0.5 - py) * max}deg) translateZ(0)`;
        el.style.setProperty("--mx", px * 100 + "%"); el.style.setProperty("--my", py * 100 + "%");
      });
      el.addEventListener("pointerleave", () => { el.style.transform = ""; });
    });
    // Magnetic buttons
    $$(".magnetic").forEach((el) => {
      el.addEventListener("pointermove", (e) => {
        const r = el.getBoundingClientRect();
        el.style.transform = `translate(${(e.clientX - r.left - r.width / 2) * 0.25}px, ${(e.clientY - r.top - r.height / 2) * 0.35}px)`;
      });
      el.addEventListener("pointerleave", () => { el.style.transform = ""; });
    });
  }

  /* ───────── Count-up stats ───────── */
  const countIO = new IntersectionObserver((entries) => {
    for (const e of entries) {
      if (!e.isIntersecting) continue;
      countIO.unobserve(e.target);
      const el = e.target, end = parseFloat(el.dataset.count), dec = +(el.dataset.decimals || 0);
      const t0 = performance.now(), dur = 1600;
      (function tick(t) {
        const p = Math.min(1, (t - t0) / dur), v = end * (1 - Math.pow(1 - p, 4));
        el.textContent = v.toFixed(dec);
        if (p < 1) requestAnimationFrame(tick);
      })(t0);
    }
  }, { threshold: 0.6 });
  $$("[data-count]").forEach((el) => countIO.observe(el));

  /* ───────── Playground ───────── */
  const chat = $("#ppChat"), stack = $("#pmStack"), empty = $("#pmEmpty"), packet = $("#packet");
  const clip = $("#pmClip"), clipText = $("#clipText"), drop = $("#drop");
  const people = [
    ["Priya", "Are we still on for dinner? 🍜"], ["Rahul", "Sent you the slides, check pls"],
    ["Mom", "Did you eat?"], ["Arjun", "Match at 7. You in?"], ["Neha", "Running 10 min late 🙏"],
  ];
  const callers = ["Rahul", "Mom", "Office", "Priya"];
  const links = ["https://maps.app/cafe-blue-tokai", "OTP 482 913", "https://github.com/you/project", "Flight 6E-2134 · Gate 22"];
  let pi = 0;

  function fly(dir = "go") {
    packet.className = "pl-packet";
    void packet.offsetWidth;
    packet.classList.add(dir);
  }
  function bubble(text, who, note) {
    const b = document.createElement("div");
    b.className = "bubble " + who;
    b.textContent = text;
    if (note) { const s = document.createElement("small"); s.textContent = note; b.append(s); }
    chat.append(b);
    while (chat.children.length > 5) chat.firstElementChild.remove();
  }
  function card(icon, title, html) {
    empty.style.opacity = 0;
    const c = document.createElement("div");
    c.className = "pm-card";
    c.innerHTML = `<header><i>${icon}</i><b></b><small>now</small></header>${html}`;
    $("header b", c).textContent = title;
    stack.prepend(c);
    while (stack.children.length > 3) stack.lastElementChild.remove();
    return c;
  }

  const actions = {
    message() {
      const [who, text] = people[pi++ % people.length];
      bubble(text, "them");
      fly();
      setTimeout(() => {
        const c = card("💬", who, `<p></p><form class="pm-reply"><input placeholder="Reply from your Mac…" aria-label="Reply to ${who}"><button>Send</button></form>`);
        $("p", c).textContent = text;
        say(`Notification from ${who}: ${text}`);
        const input = $("input", c);
        input.focus({ preventScroll: true });
        $("form", c).addEventListener("submit", (e) => {
          e.preventDefault();
          const v = input.value.trim() || "On my way!";
          $("form", c).outerHTML = `<p style="margin-top:8px;color:var(--green)">↩︎ Replied: “${v.replace(/[<>&]/g, "")}”</p>`;
          fly("back");
          setTimeout(() => bubble(v, "me", "sent from Mac"), 600);
        });
      }, 600);
    },
    call() {
      const who = callers[pi++ % callers.length];
      bubble(`📞 ${who} is calling…`, "them");
      fly();
      setTimeout(() => {
        const c = card("📞", "Incoming call", `<div class="pm-call"><div class="avatar">👤</div><div class="who"><b></b><small>Mobile · ringing</small></div><button class="ok">Answer</button><button class="no">Decline</button></div>`);
        $(".who b", c).textContent = who;
        say(`${who} is calling`);
        const status = $(".who small", c);
        $(".ok", c).onclick = () => {
          fly("back");
          $(".avatar", c).style.animation = "none";
          $$("button", c).forEach((b) => b.remove());
          let s = 0;
          status.textContent = "On call · 0:00";
          const t = setInterval(() => {
            if (!c.isConnected) return clearInterval(t);
            s++; status.textContent = `On call · ${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
          }, 1000);
          bubble("Answered on the Mac", "me");
        };
        $(".no", c).onclick = () => {
          fly("back");
          $(".avatar", c).style.animation = "none";
          $$("button", c).forEach((b) => b.remove());
          status.textContent = "Declined";
          bubble("Declined from the Mac", "me");
        };
      }, 600);
    },
    copy() {
      const t = links[pi++ % links.length];
      bubble(`Copied “${t}”`, "me");
      fly();
      setTimeout(() => {
        clipText.textContent = t;
        clip.classList.remove("flash"); void clip.offsetWidth; clip.classList.add("flash");
        say(`Mac clipboard: ${t}`);
      }, 600);
    },
    file() { transfer("IMG_2041.HEIC", 12.4); },
  };
  $$(".pp-actions button").forEach((b) => b.addEventListener("click", () => actions[b.dataset.act]()));

  function transfer(name, mb) {
    fly();
    const c = card("📥", name, `<div class="pm-progress"><div></div></div><div class="pm-meta"><span class="speed">0 MB/s</span><span class="pct">0%</span></div>`);
    const bar = $(".pm-progress div", c), speed = $(".speed", c), pct = $(".pct", c);
    const realSeconds = mb / 86;
    const dur = Math.min(2600, Math.max(700, realSeconds * 120));
    const t0 = performance.now();
    (function tick(t) {
      const p = Math.min(1, (t - t0) / dur);
      bar.style.width = p * 100 + "%";
      speed.textContent = (82 + Math.random() * 9).toFixed(1) + " MB/s";
      pct.textContent = Math.round(p * 100) + "%";
      if (p < 1) return requestAnimationFrame(tick);
      speed.textContent = `${mb >= 1000 ? (mb / 1000).toFixed(1) + " GB" : mb + " MB"} in ${realSeconds < 1 ? "<1" : Math.round(realSeconds)} s`;
      pct.innerHTML = `<span class="ok">SHA-256 ✓ saved to Downloads</span>`;
      say(`${name} received and verified`);
    })(t0);
  }

  // Drag the video onto the Mac (or tap it on touch screens).
  const dragFile = $("#dragFile");
  dragFile.addEventListener("dragstart", (e) => { e.dataTransfer.setData("text/plain", "trip"); dragFile.classList.add("dragging"); });
  dragFile.addEventListener("dragend", () => dragFile.classList.remove("dragging"));
  dragFile.addEventListener("click", () => transfer("Trip_4K.mp4", 1800));
  drop.addEventListener("dragover", (e) => { e.preventDefault(); drop.classList.add("over"); });
  drop.addEventListener("dragleave", () => drop.classList.remove("over"));
  drop.addEventListener("drop", (e) => {
    e.preventDefault(); drop.classList.remove("over");
    if (e.dataTransfer.getData("text/plain") === "trip") transfer("Trip_4K.mp4", 1800);
  });

  const clock = $("#ppClock");
  const setClock = () => { const d = new Date(); clock.textContent = `${d.getHours()}:${String(d.getMinutes()).padStart(2, "0")}`; };
  setClock(); setInterval(setClock, 30000);

  /* ───────── Speed race ───────── */
  const FILE_MB = 4096, SCALE = 60;
  const fmt = (s) => {
    if (s < 60) return s.toFixed(s < 10 ? 1 : 0) + " s";
    if (s < 3600) return `${Math.floor(s / 60)} min ${String(Math.round(s % 60)).padStart(2, "0")} s`;
    return `${Math.floor(s / 3600)} h ${Math.round((s % 3600) / 60)} min`;
  };
  const lanes = $$(".lane");
  const raceBtn = $("#raceBtn");
  let racing = false;
  raceBtn.addEventListener("click", () => {
    if (racing) return;
    racing = true; raceBtn.textContent = "Racing…";
    lanes.forEach((l) => { l.classList.remove("done"); $(".lane-fill", l).style.width = "0"; });
    const total = Math.max(...lanes.filter((l) => +l.dataset.speed >= 1).map((l) => FILE_MB / +l.dataset.speed)) / SCALE * 1000 + 300;
    const t0 = performance.now();
    (function tick(t) {
      const realElapsed = ((t - t0) / 1000) * SCALE;
      for (const l of lanes) {
        const need = FILE_MB / +l.dataset.speed;
        const p = Math.min(1, realElapsed / need);
        $(".lane-fill", l).style.width = p * 100 + "%";
        if (p >= 1 && !l.classList.contains("done")) { l.classList.add("done"); $(".lane-time", l).textContent = fmt(need); }
        else if (p < 1) $(".lane-time", l).textContent = fmt(realElapsed);
      }
      if (t - t0 < total) return requestAnimationFrame(tick);
      for (const l of lanes) if (!l.classList.contains("done")) $(".lane-time", l).textContent = "≈ " + fmt(FILE_MB / +l.dataset.speed);
      racing = false; raceBtn.textContent = "↻ Race again";
      say("Race finished. Hotspot: 48 seconds.");
    })(t0);
  });
  // Start it on its own the first time it scrolls into view.
  new IntersectionObserver(([e], o) => { if (e.isIntersecting) { o.disconnect(); setTimeout(() => raceBtn.click(), 500); } }, { threshold: 0.6 }).observe($("#race"));

  /* ───────── Connection modes ───────── */
  const modes = {
    wifi: {
      title: "Same Wi-Fi", speed: "as fast as your router",
      text: "Home, office, a café: if the phone and the Mac are on the same network, they find each other in a second or two. The Mac announces itself, and if a network blocks that, the phone scans for it.",
      on: ["wA", "wB"], path: ["wA", "wB"], router: true,
    },
    hotspot: {
      title: "Your phone's hotspot", speed: "up to 90 MB/s",
      text: "Turn on the hotspot (mobile data can stay off) and join it from the Mac. Now it's one direct Wi-Fi 6 link with nothing in between. The fastest way there is, and it works in the middle of nowhere.",
      on: ["wDirect"], path: ["wDirect"], router: false,
    },
    usb: {
      title: "USB cable", speed: "≈ 35 MB/s · no Wi-Fi at all",
      text: "Plug the phone in and it moves to the cable by itself in about 4 seconds. Pull it out and it's back on Wi-Fi in about 1 second, without dropping anything. Needs USB debugging on.",
      on: ["wUsb"], path: ["wUsb"], router: false,
    },
  };
  const copyEl = $("#modeCopy"), pkt = $("#pkt"), router = $("#nRouter");
  let route = [];
  function setMode(key) {
    const m = modes[key];
    $$(".mode-tabs button").forEach((b) => b.setAttribute("aria-selected", b.dataset.mode === key));
    $$(".mode-svg .wire").forEach((w) => {
      w.classList.toggle("on", m.on.includes(w.id));
      w.classList.toggle("off", !m.on.includes(w.id));
    });
    router.style.opacity = m.router ? 1 : 0.12;
    route = m.path.map((id) => document.getElementById(id));
    copyEl.innerHTML = `<h3></h3><p></p><span class="speed"></span>`;
    $("h3", copyEl).textContent = m.title; $("p", copyEl).textContent = m.text; $(".speed", copyEl).textContent = m.speed;
    $("#linkLabel").textContent = { wifi: "Wi-Fi · encrypted", hotspot: "Hotspot · encrypted", usb: "USB cable · encrypted" }[key];
  }
  $$(".mode-tabs button").forEach((b) => b.addEventListener("click", () => setMode(b.dataset.mode)));
  setMode("wifi");
  (function movePacket(t) {
    if (route.length) {
      const lens = route.map((p) => p.getTotalLength()), sum = lens.reduce((a, b) => a + b, 0);
      let d = ((t / 1600) % 1) * sum, i = 0;
      while (i < lens.length - 1 && d > lens[i]) { d -= lens[i]; i++; }
      const pt = route[i].getPointAtLength(d);
      pkt.setAttribute("cx", pt.x); pkt.setAttribute("cy", pt.y);
    }
    if (!reduced) requestAnimationFrame(movePacket);
  })(0);

  /* ───────── Scramble text + cipher ───────── */
  const glyphs = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=#%&*";
  function scramble(el, finalText, dur = 1200) {
    const t0 = performance.now();
    (function tick(t) {
      const p = Math.min(1, (t - t0) / dur), keep = Math.floor(p * finalText.length);
      el.textContent = finalText.slice(0, keep) + [...finalText.slice(keep)].map((c) => (c === " " ? " " : glyphs[(Math.random() * glyphs.length) | 0])).join("");
      if (p < 1) requestAnimationFrame(tick);
    })(t0);
  }
  const scr = $(".scramble");
  new IntersectionObserver(([e], o) => { if (e.isIntersecting) { o.disconnect(); scramble(scr, scr.dataset.text, 1400); } }, { threshold: 0.8 }).observe(scr);

  const out = $("#cipherOut");
  const randomB64 = (n) => Array.from({ length: n }, () => glyphs[(Math.random() * 64) | 0]).join("");
  out.textContent = randomB64(56);
  let cipherTimer;
  $("#cipher").addEventListener("pointerenter", () => {
    clearInterval(cipherTimer);
    cipherTimer = setInterval(() => { out.textContent = randomB64(56); }, 70);
  });
  $("#cipher").addEventListener("pointerleave", () => { clearInterval(cipherTimer); out.textContent = randomB64(56); });
})();
