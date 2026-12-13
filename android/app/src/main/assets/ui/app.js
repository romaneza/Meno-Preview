"use strict";

// ---------- Android bridge (with a tiny mock so the page can be opened in a normal browser) ----------
const A = window.MPAndroid;
const listeners = {};
window.__mpEmit = (event, payload) => (listeners[event] || []).forEach((cb) => { try { cb({ payload }); } catch (e) { console.error(e); } });
const listen = (event, cb) => { (listeners[event] = listeners[event] || []).push(cb); };
function invoke(cmd, args) {
  if (!A) return mockInvoke(cmd, args);
  return new Promise((resolve, reject) => {
    setTimeout(() => {
      try {
        const r = JSON.parse(A.invoke(cmd, JSON.stringify(args || {})));
        r.ok ? resolve(r.value) : reject(r.error);
      } catch (e) { reject(String(e)); }
    }, 0);
  });
}
const fileSrc = (p, v) => A ? `/file?p=${encodeURIComponent(p)}${v ? `&v=${v}` : ""}` : p + (v ? `?v=${v}` : "");

// ---------- State ----------
const S = {
  photos: [],
  index: -1,
  running: false,
  status: null,
  settings: null,
  follow: true,
  zoom: { mode: "fit", scale: 1, x: 0, y: 0 },
};

const $ = (id) => document.getElementById(id);
const el = {
  viewer: $("viewer"), img: $("mainImg"), empty: $("empty"), emptyTable: $("emptyTable"), noPreview: $("noPreview"),
  strip: $("filmstrip"), name: $("photoName"), badges: $("badges"), exif: $("exif"), log: $("log"),
  statusDot: $("statusDot"), statusText: $("statusText"), connBar: $("connBar"), connIp: $("connIp"), connPort: $("connPort"),
  connUser: $("connUser"), connVia: $("connVia"), camera: $("cameraPill"), banner: $("banner"),
  btnServer: $("btnServer"), follow: $("followChip"), zoomLabel: $("zoomLabel"), counter: $("counter"),
  reveal: $("btnReveal"), dlg: $("settingsDlg"), form: $("settingsForm"), side: $("side"), showFtp: $("showFtp"),
};

// ---------- Server status ----------
async function refreshStatus() {
  try {
    S.status = await invoke("status");
    S.running = S.status.running;
    renderStatus();
  } catch (e) { addLog("error", String(e)); }
}

function renderStatus() {
  const st = S.status, cfg = S.settings;
  if (!st || !cfg) return;
  el.statusDot.classList.toggle("on", S.running);
  el.statusText.textContent = S.running ? "Server aktif" : "Server mati";
  el.btnServer.textContent = S.running ? "Stop" : "Mulai server";
  el.btnServer.classList.toggle("stop", S.running);

  const ips = st.ips || [];
  const ip = ips.length ? ips[0].ip : "tidak ada WiFi";
  el.connBar.classList.toggle("hidden", !S.running);
  el.connIp.textContent = ip;
  el.connPort.textContent = st.port;
  el.connUser.textContent = cfg.username ? `user: ${cfg.username} · pass: ${cfg.password}` : "login: bebas";
  el.connVia.textContent = ips.length ? viaText(ips) : "Nyalakan WiFi atau hotspot";
  el.camera.classList.toggle("hidden", !(S.running && st.camera_connected));

  const rows = [
    ["Server / Host (IP)", ips.length ? ips.map((n) => `${n.ip}  (${n.label})`).join("\n") : "tidak ada WiFi / hotspot", "big"],
    ["Port", st.port, "big port"],
    ["Username", cfg.username || "(bebas)"],
    ["Password", cfg.username ? cfg.password : "(bebas)"],
    ["Protokol", "FTP biasa (bukan FTPS/SFTP)"],
    ["Passive mode", "ON"],
    ["Folder tujuan", "/ (kosongkan)"],
  ];
  el.emptyTable.innerHTML = rows.map(([k, v, c]) =>
    `<tr class="${c || ""}"><td>${esc(k)}</td><td>${esc(String(v)).replace(/\n/g, "<br>")}</td></tr>`).join("");
  if (!S.running) {
    el.emptyTable.insertAdjacentHTML("beforeend", `<tr><td colspan="2" style="color:var(--warn)">Server belum berjalan. Ketuk "Mulai server".</td></tr>`);
  }

  // Warnings that stop photos from arriving / being saved where expected
  const warn = [];
  if (!st.storage_granted) warn.push(["Foto disimpan di folder aplikasi. Beri izin <b>Akses semua file</b> agar tersimpan di Pictures/MenoPreview dan muncul di Galeri.", "Beri izin", "grant_storage"]);
  else if (S.running && !st.battery_unrestricted) warn.push(["Agar server tidak dimatikan saat layar mati, izinkan baterai <b>tanpa batasan</b>.", "Atur", "battery_unrestricted"]);
  if (warn.length) {
    const [txt, label, cmd] = warn[0];
    el.banner.innerHTML = `<span class="txt">${txt}</span><button class="btn tiny" data-cmd="${cmd}">${label}</button>`;
    el.banner.classList.remove("hidden");
  } else {
    el.banner.classList.add("hidden");
  }
}

function viaText(ips) {
  const labels = [...new Set(ips.map((n) => n.label))];
  const extra = ips.length > 1 ? ` · alamat lain: ${ips.slice(1).map((n) => n.ip).join(", ")}` : "";
  return `via ${labels[0]}${extra}`;
}

async function toggleServer() {
  el.btnServer.disabled = true;
  try {
    if (S.running) {
      await invoke("stop_server");
    } else {
      await invoke("start_server");
      await loadPhotos();
    }
  } catch (e) {
    addLog("error", String(e));
  } finally {
    el.btnServer.disabled = false;
    await refreshStatus();
  }
}

// ---------- Photos ----------
async function loadPhotos() {
  const list = await invoke("list_photos");
  const selId = S.photos[S.index] && S.photos[S.index].id;
  S.photos = [];
  S.index = -1;
  el.strip.innerHTML = "";
  for (const p of list) upsertPhoto(p, false, true);
  if (S.photos.length) {
    const i = S.photos.findIndex((p) => p.id === selId);
    select(i >= 0 && !S.follow ? i : S.photos.length - 1);
  }
}

function upsertPhoto(p, isLive, bulk) {
  const i = S.photos.findIndex((x) => x.id === p.id);
  if (i >= 0) {
    S.photos[i] = p;
    updateThumb(p);
    if (i === S.index) showPhoto(true);
    return;
  }
  S.photos.push(p);
  el.strip.appendChild(makeThumb(p, isLive));
  if (bulk) return;
  if (S.follow || S.index < 0) select(S.photos.length - 1);
  else renderCounter();
}

function makeThumb(p, isLive) {
  const d = document.createElement("div");
  d.className = "thumb" + (isLive ? " new" : "");
  d.dataset.id = p.id;
  d.innerHTML = `<img alt="" loading="lazy" /><span class="tag"></span>`;
  d.addEventListener("click", () => {
    d.classList.remove("new");
    const i = S.photos.findIndex((x) => x.id === p.id);
    if (i !== S.photos.length - 1 && S.follow) setFollow(false);
    select(i);
  });
  fillThumb(d, p);
  return d;
}

function fillThumb(d, p) {
  const img = d.querySelector("img");
  if (p.thumb) img.src = fileSrc(p.thumb, p.version);
  d.querySelector(".tag").textContent = kindLabel(p);
}

function updateThumb(p) {
  const d = el.strip.querySelector(`[data-id="${p.id}"]`);
  if (d) fillThumb(d, p);
}

function kindLabel(p) {
  if (p.jpeg_path && p.raw_path) return "RAW+JPG";
  if (p.raw_path) return "RAW";
  if (p.kind === "heif") return "HEIF";
  return "JPG";
}

function select(i) {
  if (i < 0 || i >= S.photos.length) return;
  S.index = i;
  el.strip.querySelectorAll(".thumb.sel").forEach((t) => t.classList.remove("sel"));
  const t = el.strip.children[i];
  if (t) {
    t.classList.add("sel");
    t.classList.remove("new");
    t.scrollIntoView({ block: "nearest", inline: "center", behavior: "smooth" });
  }
  showPhoto(false);
}

let loadToken = 0;
function showPhoto(keepZoom) {
  const p = S.photos[S.index];
  if (!p) return;
  el.empty.classList.add("hidden");
  renderCounter();
  renderInfo(p);
  if (!p.preview) {
    el.img.classList.remove("ready");
    el.noPreview.classList.remove("hidden");
    return;
  }
  el.noPreview.classList.add("hidden");
  if (!keepZoom) S.zoom.mode = "fit";
  const token = ++loadToken;
  // Show the thumbnail immediately, then swap in the full image once decoded.
  if (p.thumb && !keepZoom) setImage(fileSrc(p.thumb, p.version), keepZoom, token);
  const full = new Image();
  full.onload = () => { if (token === loadToken) setImage(full.src, keepZoom, token); };
  full.onerror = () => { if (token === loadToken) addLog("warn", `Gagal memuat ${p.name}`); };
  full.src = fileSrc(p.preview, p.version);
}

function setImage(src, keepZoom, token) {
  const img = el.img;
  const oldW = img.classList.contains("ready") ? img.naturalWidth : 0;
  img.onload = () => {
    if (token !== loadToken) return;
    if (S.zoom.mode === "fit") {
      fit();
    } else if (oldW) {
      S.zoom.scale *= oldW / img.naturalWidth; // same view, new resolution
      applyZoom();
    } else {
      fit();
    }
    img.classList.add("ready");
  };
  img.src = src;
}

function renderCounter() {
  el.counter.textContent = S.photos.length ? `${S.index + 1} / ${S.photos.length}` : "";
}

function renderInfo(p) {
  el.name.textContent = p.name;
  const b = [];
  if (p.jpeg_path) b.push(`<span class="badge jpg">JPG</span>`);
  if (p.raw_path) b.push(`<span class="badge raw">RAW</span>`);
  if (p.kind === "heif") b.push(`<span class="badge">HEIF</span>`);
  if (p.folder) b.push(`<span class="badge">${esc(p.folder)}</span>`);
  el.badges.innerHTML = b.join("");
  const e = p.exif || {};
  const cam = [e.make, e.model].filter(Boolean).join(" ").replace(/^(\w+)(\s+\w+)?\s+\1\b/i, "$1$2");
  const rows = [
    ["Kamera", cam],
    ["Lensa", e.lens],
    ["Shutter", e.exposure],
    ["Aperture", e.fnumber],
    ["ISO", e.iso],
    ["Focal", e.focal],
    ["Exp. comp", e.exposure_bias],
    ["Ukuran", e.width && e.height ? `${e.width} × ${e.height}` : null],
    ["Waktu", e.datetime],
    ["File", fmtBytes(p.size)],
    ["Diterima", new Date(p.received).toLocaleTimeString()],
  ].filter(([, v]) => v);
  el.exif.innerHTML = rows.map(([k, v]) => `<dt>${esc(k)}</dt><dd>${esc(String(v))}</dd>`).join("");
  el.reveal.disabled = !A;
}

// ---------- Zoom & pan ----------
function applyZoom() {
  const z = S.zoom;
  el.img.style.transform = `translate(${z.x}px, ${z.y}px) scale(${z.scale})`;
  el.zoomLabel.textContent = z.mode === "fit" ? "" : `${Math.round(z.scale * (window.devicePixelRatio || 1) * 100)}%`;
}

function fit(animate) {
  const vw = el.viewer.clientWidth, vh = el.viewer.clientHeight;
  const iw = el.img.naturalWidth || 1, ih = el.img.naturalHeight || 1;
  const s = Math.min(vw / iw, vh / ih);
  S.zoom = { mode: "fit", scale: s, x: (vw - iw * s) / 2, y: (vh - ih * s) / 2 };
  withAnim(animate, applyZoom);
}

function withAnim(on, fn) {
  if (on) {
    el.img.classList.add("anim");
    setTimeout(() => el.img.classList.remove("anim"), 200);
  }
  fn();
}

function zoomAt(newScale, cx, cy) {
  const z = S.zoom;
  newScale = Math.min(8, Math.max(0.02, newScale));
  const ix = (cx - z.x) / z.scale, iy = (cy - z.y) / z.scale;
  S.zoom = { mode: "manual", scale: newScale, x: cx - ix * newScale, y: cy - iy * newScale };
  applyZoom();
}

/** 100% = one image pixel per physical screen pixel (for checking focus). */
function zoom100(cx, cy, animate) {
  const vw = el.viewer.clientWidth, vh = el.viewer.clientHeight;
  withAnim(animate, () => {
    zoomAt(1 / (window.devicePixelRatio || 1), cx ?? vw / 2, cy ?? vh / 2);
    S.zoom.mode = "100";
    applyZoom();
  });
}

function isZoomed() { return S.zoom.mode !== "fit"; }

// Touch + mouse gestures: pinch to zoom, drag to pan, swipe to change photo, double tap = Fit / 100%.
const ptrs = new Map();
let gesture = null;
let lastTap = { t: 0, x: 0, y: 0 };

function viewerPoint(ev) {
  const r = el.viewer.getBoundingClientRect();
  return { x: ev.clientX - r.left, y: ev.clientY - r.top };
}

el.viewer.addEventListener("pointerdown", (ev) => {
  if (ev.target.closest("button")) return;
  el.viewer.setPointerCapture(ev.pointerId);
  ptrs.set(ev.pointerId, viewerPoint(ev));
  const z = S.zoom;
  if (ptrs.size === 1) {
    const p = ptrs.get(ev.pointerId);
    gesture = { type: "pan", sx: p.x, sy: p.y, ox: z.x, oy: z.y, moved: false, t: Date.now() };
  } else if (ptrs.size === 2) {
    const [a, b] = [...ptrs.values()];
    gesture = {
      type: "pinch", d0: Math.hypot(a.x - b.x, a.y - b.y) || 1, s0: z.scale,
      mx: (a.x + b.x) / 2, my: (a.y + b.y) / 2, ox: z.x, oy: z.y, moved: true,
    };
  }
});

el.viewer.addEventListener("pointermove", (ev) => {
  if (!ptrs.has(ev.pointerId) || !gesture) return;
  ptrs.set(ev.pointerId, viewerPoint(ev));
  if (!el.img.classList.contains("ready")) return;
  if (gesture.type === "pinch" && ptrs.size >= 2) {
    const [a, b] = [...ptrs.values()];
    const d = Math.hypot(a.x - b.x, a.y - b.y);
    const mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2;
    const s = Math.min(8, Math.max(0.02, gesture.s0 * d / gesture.d0));
    const ix = (gesture.mx - gesture.ox) / gesture.s0, iy = (gesture.my - gesture.oy) / gesture.s0;
    S.zoom = { mode: "manual", scale: s, x: mx - ix * s, y: my - iy * s };
    applyZoom();
  } else if (gesture.type === "pan") {
    const p = ptrs.get(ev.pointerId);
    const dx = p.x - gesture.sx, dy = p.y - gesture.sy;
    if (Math.abs(dx) + Math.abs(dy) > 8) gesture.moved = true;
    if (!gesture.moved) return;
    S.zoom.x = gesture.ox + dx;
    if (isZoomed()) S.zoom.y = gesture.oy + dy; // when fitted, only slide sideways (swipe preview)
    applyZoom();
  }
});

function endPointer(ev) {
  if (!ptrs.has(ev.pointerId)) return;
  const p = ptrs.get(ev.pointerId);
  ptrs.delete(ev.pointerId);
  if (!gesture) return;
  if (gesture.type === "pinch") {
    if (ptrs.size === 0) {
      if (S.zoom.scale <= fitScale() * 1.02) fit(true);
      gesture = null;
    } else {
      // continue as a pan with the remaining finger
      const q = [...ptrs.values()][0];
      gesture = { type: "pan", sx: q.x, sy: q.y, ox: S.zoom.x, oy: S.zoom.y, moved: true, t: Date.now() };
    }
    return;
  }
  const g = gesture;
  gesture = null;
  const dx = p.x - g.sx;
  if (!g.moved) {
    // tap / double tap
    const now = Date.now();
    if (now - lastTap.t < 320 && Math.hypot(p.x - lastTap.x, p.y - lastTap.y) < 40) {
      lastTap.t = 0;
      if (isZoomed()) fit(true); else zoom100(p.x, p.y, true);
    } else {
      lastTap = { t: now, x: p.x, y: p.y };
    }
    return;
  }
  if (!isZoomed()) {
    const swipe = Math.abs(dx) > Math.min(90, el.viewer.clientWidth * 0.18);
    if (swipe && dx < 0 && S.index < S.photos.length - 1) { select(S.index + 1); if (S.index < S.photos.length - 1) setFollow(false); return; }
    if (swipe && dx > 0 && S.index > 0) { setFollow(false); select(S.index - 1); return; }
    fit(true);
  }
}
el.viewer.addEventListener("pointerup", endPointer);
el.viewer.addEventListener("pointercancel", endPointer);

function fitScale() {
  const iw = el.img.naturalWidth || 1, ih = el.img.naturalHeight || 1;
  return Math.min(el.viewer.clientWidth / iw, el.viewer.clientHeight / ih);
}

el.viewer.addEventListener("wheel", (ev) => {
  if (!el.img.classList.contains("ready")) return;
  ev.preventDefault();
  const p = viewerPoint(ev);
  zoomAt(S.zoom.scale * Math.exp(-ev.deltaY * 0.0025), p.x, p.y);
}, { passive: false });

window.addEventListener("resize", () => { if (S.zoom.mode === "fit") fit(); });
$("btnFit").onclick = () => fit(true);
$("btn100").onclick = () => zoom100(undefined, undefined, true);

// ---------- Follow newest ----------
function setFollow(on) {
  S.follow = on;
  el.follow.classList.toggle("on", on);
  el.follow.textContent = on ? "● Ikuti terbaru" : "○ Ikuti terbaru";
  localStorage.setItem("follow", on ? "1" : "0");
  if (on) select(S.photos.length - 1);
}
el.follow.onclick = () => setFollow(!S.follow);

// ---------- Info sheet ----------
$("btnInfo").onclick = () => el.side.classList.toggle("open");
$("sheetClose").onclick = () => el.side.classList.remove("open");

// ---------- Keyboard (tablets / Chromebooks) ----------
window.addEventListener("keydown", (ev) => {
  if (el.dlg.open || ev.target.tagName === "INPUT") return;
  switch (ev.key) {
    case "ArrowLeft": select(S.index - 1); break;
    case "ArrowRight": select(S.index + 1); break;
    case "Home": select(0); break;
    case "End": select(S.photos.length - 1); break;
    case "f": case "F": fit(true); break;
    case "1": zoom100(); break;
    case " ": setFollow(!S.follow); break;
    default: return;
  }
  ev.preventDefault();
});

// Android back button: close dialog / sheet / zoom first.
window.__mpBack = () => {
  if (el.dlg.open) { el.dlg.close(); return true; }
  if (el.side.classList.contains("open")) { el.side.classList.remove("open"); return true; }
  if (isZoomed()) { fit(true); return true; }
  return false;
};

// ---------- Log ----------
function addLog(level, msg, time) {
  const li = document.createElement("li");
  li.className = level;
  const t = new Date(time || Date.now()).toLocaleTimeString();
  li.innerHTML = `<time>${t}</time>${esc(msg)}`;
  el.log.prepend(li);
  while (el.log.children.length > 600) el.log.lastChild.remove();
}
el.showFtp.onchange = () => {
  el.log.classList.toggle("hide-ftp", !el.showFtp.checked);
  localStorage.setItem("showFtp", el.showFtp.checked ? "1" : "0");
};

// ---------- Settings ----------
async function openSettings() {
  const f = el.form, s = S.settings;
  for (const k of ["port", "username", "password", "passive_start", "passive_end"]) f.elements[k].value = s[k] ?? "";
  for (const k of ["allow_active", "date_subfolder", "keep_screen_on"]) f.elements[k].checked = !!s[k];
  await refreshStatus();
  renderPerms();
  el.dlg.showModal();
}

function renderPerms() {
  const st = S.status || {};
  $("saveDir").textContent = st.root || "";
  const set = (id, ok, good, bad) => { const e = $(id); e.textContent = ok ? good : bad; e.className = "small " + (ok ? "good" : "bad"); };
  set("permStorage", st.storage_granted, "Diizinkan (Pictures/MenoPreview)", "Belum: foto disimpan di folder aplikasi");
  set("permBattery", st.battery_unrestricted, "Tanpa batasan", "Dibatasi: server bisa mati saat layar mati");
  set("permNotif", st.notifications_enabled, "Aktif", "Mati (server tetap jalan)");
  $("btnGrantStorage").classList.toggle("hidden", !!st.storage_granted);
}

el.form.addEventListener("submit", async (ev) => {
  if (ev.submitter && ev.submitter.value !== "save") return;
  const f = el.form;
  const s = {
    port: +f.elements.port.value || 2121,
    username: f.elements.username.value.trim(),
    password: f.elements.password.value,
    passive_start: +f.elements.passive_start.value || 50000,
    passive_end: +f.elements.passive_end.value || 50100,
    allow_active: f.elements.allow_active.checked,
    date_subfolder: f.elements.date_subfolder.checked,
    keep_screen_on: f.elements.keep_screen_on.checked,
  };
  if (s.port < 1024) addLog("warn", "Port di bawah 1024 tidak bisa dipakai di Android. Gunakan 2121.");
  try {
    await invoke("save_settings", { settings: s });
    S.settings = await invoke("get_settings");
    addLog("info", "Pengaturan disimpan");
    if (S.running) {
      await invoke("start_server"); // restart with new settings
      await loadPhotos();
    }
  } catch (e) {
    addLog("error", String(e));
  }
  await refreshStatus();
});

const runCmd = (cmd) => invoke(cmd).catch((e) => addLog("error", String(e)));
$("btnGrantStorage").onclick = () => runCmd("grant_storage");
$("btnBattery").onclick = () => runCmd("battery_unrestricted");
$("btnNotif").onclick = () => runCmd("notification_settings");
el.banner.addEventListener("click", (ev) => {
  const b = ev.target.closest("button[data-cmd]");
  if (b) runCmd(b.dataset.cmd);
});

// ---------- Helpers ----------
function esc(s) { return String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])); }
function fmtBytes(n) { if (!n) return null; const u = ["B", "KB", "MB", "GB"]; let i = 0; while (n >= 1024 && i < 3) { n /= 1024; i++; } return `${n.toFixed(i ? 1 : 0)} ${u[i]}`; }

// ---------- Init ----------
async function init() {
  S.follow = localStorage.getItem("follow") !== "0";
  setFollow(S.follow);
  el.showFtp.checked = localStorage.getItem("showFtp") === "1";
  el.log.classList.toggle("hide-ftp", !el.showFtp.checked);
  el.btnServer.onclick = toggleServer;
  $("btnSettings").onclick = openSettings;
  el.reveal.onclick = () => {
    const p = S.photos[S.index];
    if (p) runCmd2("open_photo", { path: p.jpeg_path || p.raw_path || p.other_path });
  };

  listen("photo-added", (e) => upsertPhoto(e.payload, true));
  listen("photo-updated", (e) => upsertPhoto(e.payload, true));
  listen("log", (e) => addLog(e.payload.level, e.payload.msg, e.payload.time));
  listen("camera", (e) => { if (S.status) S.status.camera_connected = !!e.payload.connected; renderStatus(); });
  listen("server", () => refreshStatus());
  listen("refresh", async () => {
    await refreshStatus();
    if (S.status && S.status.photo_count !== S.photos.length) await loadPhotos();
    if (el.dlg.open) renderPerms();
  });

  S.settings = await invoke("get_settings");
  for (const l of (await invoke("recent_logs")) || []) addLog(l.level, l.msg, l.time);
  await refreshStatus();
  if (S.running) await loadPhotos();
  else await toggleServer(); // start automatically so the camera can connect right away
  setInterval(refreshStatus, 10000); // IP changes when WiFi / hotspot changes
}
function runCmd2(cmd, args) { return invoke(cmd, args).catch((e) => addLog("error", String(e))); }

init().catch((e) => addLog("error", String(e)));

// ---------- Browser mock (only used when opened outside the app) ----------
function mockInvoke(cmd, args) {
  const m = (window.__mock = window.__mock || {
    running: false, photos: [],
    settings: { port: 2121, username: "camera", password: "1234", passive_start: 50000, passive_end: 50100, allow_active: true, date_subfolder: true, keep_screen_on: true },
  });
  switch (cmd) {
    case "get_settings": return Promise.resolve(m.settings);
    case "save_settings": m.settings = args.settings; return Promise.resolve(null);
    case "status": return Promise.resolve({ platform: "android", running: m.running, port: m.settings.port, root: "/storage/emulated/0/Pictures/MenoPreview/2026-12-13",
      ips: [{ name: "wlan0", ip: "192.168.1.23", label: "WiFi" }], storage_granted: false, battery_unrestricted: false, notifications_enabled: true, camera_connected: m.running, photo_count: m.photos.length });
    case "start_server": m.running = true; return Promise.resolve({});
    case "stop_server": m.running = false; return Promise.resolve(null);
    case "list_photos": return Promise.resolve(m.photos);
    case "recent_logs": return Promise.resolve([]);
    default: return Promise.resolve(null);
  }
}
