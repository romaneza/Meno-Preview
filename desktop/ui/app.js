"use strict";

// ---------- Tauri bridge (with a tiny mock so the page can be opened in a browser) ----------
const T = window.__TAURI__;
const invoke = T ? T.core.invoke : mockInvoke;
const listen = T ? T.event.listen : (_e, _cb) => Promise.resolve(() => {});
const fileSrc = (p, v) => (T ? T.core.convertFileSrc(p) : p) + (v ? `?v=${v}` : "");

// ---------- State ----------
const S = {
  photos: [],          // ordered by arrival
  index: -1,           // selected index
  running: false,
  status: null,
  settings: null,
  zoom: { mode: "fit", scale: 1, x: 0, y: 0 },
};

const $ = (id) => document.getElementById(id);
const el = {
  viewer: $("viewer"), img: $("mainImg"), empty: $("empty"), emptyTable: $("emptyTable"), noPreview: $("noPreview"),
  strip: $("filmstrip"), name: $("photoName"), badges: $("badges"), exif: $("exif"), log: $("log"),
  statusDot: $("statusDot"), statusText: $("statusText"), conn: $("connInfo"), camera: $("cameraPill"),
  btnServer: $("btnServer"), auto: $("autoAdvance"), zoomLabel: $("zoomLabel"), counter: $("counter"),
  reveal: $("btnReveal"), dlg: $("settingsDlg"), form: $("settingsForm"),
};

// ---------- Server status ----------
async function refreshStatus() {
  S.status = await invoke("status");
  S.running = S.status.running;
  renderStatus();
}

function renderStatus() {
  const st = S.status, cfg = S.settings;
  el.statusDot.classList.toggle("on", S.running);
  el.statusText.textContent = S.running ? "Server aktif" : "Server mati";
  el.btnServer.textContent = S.running ? "Hentikan server" : "Mulai server";
  el.btnServer.classList.toggle("stop", S.running);
  const ip = st && st.ips.length ? st.ips[0].ip : "(tidak ada jaringan)";
  el.conn.textContent = S.running ? `${ip}:${st.port}  ·  user: ${cfg.username || "(bebas)"}` : "";
  el.conn.title = st && st.ips.length > 1
    ? "Alamat lain: " + st.ips.slice(1).map((n) => `${n.ip} (${n.name})`).join(", ")
    : "Masukkan data ini di pengaturan FTP kamera";

  const rows = [
    ["Alamat server (IP)", st && st.ips.length ? st.ips.map((n) => n.ip).join("  /  ") : "tidak ada jaringan"],
    ["Port", cfg.port],
    ["Username", cfg.username || "(bebas)"],
    ["Password", cfg.username ? cfg.password : "(bebas)"],
    ["Mode pasif", "ON (disarankan)"],
    ["Folder tujuan", "/ (boleh dikosongkan)"],
  ];
  el.emptyTable.innerHTML = rows.map(([k, v]) => `<tr><td>${esc(k)}</td><td>${esc(String(v))}</td></tr>`).join("");
  if (!S.running) {
    el.emptyTable.insertAdjacentHTML("beforeend", `<tr><td colspan="2" style="color:var(--warn)">Server belum berjalan — klik "Mulai server"</td></tr>`);
  }
}

async function toggleServer() {
  el.btnServer.disabled = true;
  try {
    if (S.running) {
      await invoke("stop_server");
      el.camera.classList.add("hidden");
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
  S.photos = [];
  el.strip.innerHTML = "";
  for (const p of list) upsertPhoto(p, false);
  if (S.photos.length) select(S.photos.length - 1);
}

function upsertPhoto(p, isLive) {
  const i = S.photos.findIndex((x) => x.id === p.id);
  if (i >= 0) {
    S.photos[i] = p;
    updateThumb(p);
    if (i === S.index) showPhoto(true);
    return;
  }
  S.photos.push(p);
  el.strip.appendChild(makeThumb(p, isLive));
  if (el.auto.checked || S.index < 0) {
    select(S.photos.length - 1);
  } else {
    renderCounter();
  }
}

function makeThumb(p, isLive) {
  const d = document.createElement("div");
  d.className = "thumb" + (isLive ? " new" : "");
  d.dataset.id = p.id;
  d.innerHTML = `<img alt="" loading="lazy" /><span class="tag"></span>`;
  d.addEventListener("click", () => {
    d.classList.remove("new");
    select(S.photos.findIndex((x) => x.id === p.id));
  });
  fillThumb(d, p);
  return d;
}

function fillThumb(d, p) {
  const img = d.querySelector("img");
  if (p.thumb) img.src = fileSrc(p.thumb, p.version);
  d.querySelector(".tag").textContent = kindLabel(p);
  d.title = p.name;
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
    t.scrollIntoView({ block: "nearest", inline: "nearest" });
  }
  showPhoto(false);
}

let loadToken = 0;
function showPhoto(keepZoom) {
  const p = S.photos[S.index];
  el.empty.classList.add("hidden");
  renderCounter();
  renderInfo(p);
  if (!p.preview) {
    el.img.classList.remove("ready");
    el.noPreview.classList.remove("hidden");
    return;
  }
  el.noPreview.classList.add("hidden");
  if (!keepZoom && S.zoom.mode === "manual") S.zoom.mode = "fit";
  const token = ++loadToken;
  // In fit mode show the thumbnail immediately, then swap in the full image once decoded.
  if (p.thumb && !keepZoom && S.zoom.mode === "fit") setImage(fileSrc(p.thumb, p.version), keepZoom, token);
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
    } else if (S.zoom.mode === "manual" && oldW) {
      S.zoom.scale *= oldW / img.naturalWidth; // same view, new resolution
      applyZoom();
    } else if (S.zoom.mode === "100" && keepZoom) {
      applyZoom();
    } else {
      // new photo while in 100% mode: show its centre at 100%
      const k = 1 / (window.devicePixelRatio || 1);
      const vw = el.viewer.clientWidth, vh = el.viewer.clientHeight;
      S.zoom = { mode: "100", scale: k, x: (vw - img.naturalWidth * k) / 2, y: (vh - img.naturalHeight * k) / 2 };
      applyZoom();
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
  const cam = [e.make, e.model].filter(Boolean).join(" ").replace(/^(\w+)\s+\1\b/i, "$1");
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
  el.reveal.disabled = !T;
}

// ---------- Zoom & pan ----------
function applyZoom() {
  const z = S.zoom;
  el.img.style.transform = `translate(${z.x}px, ${z.y}px) scale(${z.scale})`;
  el.zoomLabel.textContent = z.mode === "fit" ? "Fit" : `${Math.round(z.scale * 100)}%`;
}

function fit() {
  const vw = el.viewer.clientWidth, vh = el.viewer.clientHeight;
  const iw = el.img.naturalWidth || 1, ih = el.img.naturalHeight || 1;
  const s = Math.min(vw / iw, vh / ih);
  S.zoom = { mode: "fit", scale: s, x: (vw - iw * s) / 2, y: (vh - ih * s) / 2 };
  applyZoom();
}

function zoomAt(newScale, cx, cy) {
  const z = S.zoom;
  newScale = Math.min(8, Math.max(0.02, newScale));
  const ix = (cx - z.x) / z.scale, iy = (cy - z.y) / z.scale;
  S.zoom = { mode: "manual", scale: newScale, x: cx - ix * newScale, y: cy - iy * newScale };
  applyZoom();
}

function zoom100(cx, cy) {
  // 1 image pixel = 1 physical screen pixel (sharpness check)
  const vw = el.viewer.clientWidth, vh = el.viewer.clientHeight;
  zoomAt(1 / (window.devicePixelRatio || 1), cx == null ? vw / 2 : cx, cy == null ? vh / 2 : cy);
  S.zoom.mode = "100";
  applyZoom();
}

el.viewer.addEventListener("wheel", (ev) => {
  if (!el.img.classList.contains("ready")) return;
  ev.preventDefault();
  const r = el.viewer.getBoundingClientRect();
  const factor = Math.exp(-ev.deltaY * (ev.ctrlKey ? 0.01 : 0.0025));
  zoomAt(S.zoom.scale * factor, ev.clientX - r.left, ev.clientY - r.top);
}, { passive: false });

el.viewer.addEventListener("dblclick", (ev) => {
  const r = el.viewer.getBoundingClientRect();
  if (S.zoom.mode === "fit") zoom100(ev.clientX - r.left, ev.clientY - r.top);
  else fit();
});

let drag = null;
el.viewer.addEventListener("mousedown", (ev) => {
  if (ev.button !== 0) return;
  drag = { x: ev.clientX, y: ev.clientY, ox: S.zoom.x, oy: S.zoom.y };
  el.viewer.classList.add("dragging");
});
window.addEventListener("mousemove", (ev) => {
  if (!drag) return;
  S.zoom.x = drag.ox + ev.clientX - drag.x;
  S.zoom.y = drag.oy + ev.clientY - drag.y;
  if (S.zoom.mode === "fit") S.zoom.mode = "manual";
  applyZoom();
});
window.addEventListener("mouseup", () => { drag = null; el.viewer.classList.remove("dragging"); });
window.addEventListener("resize", () => { if (S.zoom.mode === "fit") fit(); });
$("btnFit").onclick = fit;
$("btn100").onclick = () => zoom100();

// ---------- Keyboard ----------
window.addEventListener("keydown", (ev) => {
  if (dlgOpen() || ev.target.tagName === "INPUT") return;
  switch (ev.key) {
    case "ArrowLeft": select(S.index - 1); break;
    case "ArrowRight": select(S.index + 1); break;
    case "Home": select(0); break;
    case "End": select(S.photos.length - 1); break;
    case "f": case "F": fit(); break;
    case "1": zoom100(); break;
    case " ": el.auto.checked = !el.auto.checked; saveUiPrefs(); if (el.auto.checked) select(S.photos.length - 1); break;
    default: return;
  }
  ev.preventDefault();
});

// ---------- Log ----------
function addLog(level, msg, time) {
  const li = document.createElement("li");
  li.className = level;
  const t = new Date(time || Date.now()).toLocaleTimeString();
  li.innerHTML = `<time>${t}</time>${esc(msg)}`;
  el.log.prepend(li);
  while (el.log.children.length > 500) el.log.lastChild.remove();
}

// ---------- Settings ----------
function openSettings() {
  const f = el.form, s = S.settings;
  for (const k of ["port", "username", "password", "passive_start", "passive_end", "save_dir"]) f.elements[k].value = s[k] == null ? "" : s[k];
  f.elements.allow_active.checked = !!s.allow_active;
  f.elements.date_subfolder.checked = !!s.date_subfolder;
  el.dlg.classList.remove("hidden");
}
function dlgOpen() { return !el.dlg.classList.contains("hidden"); }
function closeSettings() { el.dlg.classList.add("hidden"); }

$("btnCancel").onclick = closeSettings;
el.dlg.addEventListener("mousedown", (ev) => { if (ev.target === el.dlg) closeSettings(); });
window.addEventListener("keydown", (ev) => { if (ev.key === "Escape" && dlgOpen()) closeSettings(); });

el.form.addEventListener("submit", async (ev) => {
  ev.preventDefault();
  const f = el.form;
  const port = parseInt(f.elements.port.value, 10);
  if (!(port >= 1 && port <= 65535)) { alertField(f.elements.port, "Port harus 1–65535"); return; }
  if (!f.elements.save_dir.value.trim()) { alertField(f.elements.save_dir, "Folder simpan wajib diisi"); return; }
  closeSettings();
  const s = {
    port: +f.elements.port.value,
    username: f.elements.username.value.trim(),
    password: f.elements.password.value,
    passive_start: +f.elements.passive_start.value || 50000,
    passive_end: +f.elements.passive_end.value || 50100,
    allow_active: f.elements.allow_active.checked,
    save_dir: f.elements.save_dir.value.trim(),
    date_subfolder: f.elements.date_subfolder.checked,
  };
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

$("btnPick").onclick = async () => {
  if (!T || !T.dialog) return;
  const dir = await T.dialog.open({ directory: true, defaultPath: el.form.elements.save_dir.value || undefined });
  if (dir) el.form.elements.save_dir.value = dir;
};

function alertField(input, msg) { addLog("warn", msg); input.focus(); input.style.borderColor = "var(--err)"; setTimeout(() => { input.style.borderColor = ""; }, 2500); }

function saveUiPrefs() { localStorage.setItem("autoAdvance", el.auto.checked ? "1" : "0"); }

// ---------- Helpers ----------
function esc(s) { return String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])); }
function fmtBytes(n) { if (!n) return null; const u = ["B", "KB", "MB", "GB"]; let i = 0; while (n >= 1024 && i < 3) { n /= 1024; i++; } return `${n.toFixed(i ? 1 : 0)} ${u[i]}`; }

// ---------- Init ----------
async function init() {
  el.auto.checked = localStorage.getItem("autoAdvance") !== "0";
  el.auto.onchange = () => { saveUiPrefs(); if (el.auto.checked) select(S.photos.length - 1); };
  el.btnServer.onclick = toggleServer;
  $("btnSettings").onclick = openSettings;
  $("btnFolder").onclick = () => invoke("open_folder").catch((e) => addLog("error", String(e)));
  el.reveal.onclick = () => {
    const p = S.photos[S.index];
    if (p) invoke("reveal_file", { path: p.jpeg_path || p.raw_path || p.other_path }).catch((e) => addLog("error", String(e)));
  };

  await listen("photo-added", (e) => upsertPhoto(e.payload, true));
  await listen("photo-updated", (e) => upsertPhoto(e.payload, true));
  await listen("log", (e) => addLog(e.payload.level, e.payload.msg, e.payload.time));
  await listen("camera", (e) => el.camera.classList.toggle("hidden", !e.payload.connected));

  S.settings = await invoke("get_settings");
  await refreshStatus();
  // Start the server automatically so the camera can connect right away.
  if (!S.running) await toggleServer();
  setInterval(refreshStatus, 15000); // IP can change when WiFi changes
}

init().catch((e) => addLog("error", String(e)));

// ---------- Browser mock (only used when opened outside Tauri) ----------
function mockInvoke(cmd) {
  const settings = { port: 21, username: "camera", password: "1234", passive_start: 50000, passive_end: 50100, allow_active: true, save_dir: "~/Pictures/MenoPreview", date_subfolder: true };
  window.__mock = window.__mock || { running: false, photos: [] };
  const m = window.__mock;
  switch (cmd) {
    case "get_settings": return Promise.resolve(settings);
    case "status": return Promise.resolve({ running: m.running, port: 21, root: null, ips: [{ name: "en0", ip: "192.168.1.23" }] });
    case "start_server": m.running = true; return Promise.resolve({});
    case "stop_server": m.running = false; return Promise.resolve();
    case "list_photos": return Promise.resolve(m.photos);
    default: return Promise.resolve();
  }
}
