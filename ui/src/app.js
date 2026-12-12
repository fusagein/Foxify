/* Foxify UI controller.
   Runs inside WebView2. Talks to the .NET host through a narrow bridge:
     ->  window.foxify.invoke(action, payload)   returns a Promise
     <-  window.foxify.on(channel, handler)      host pushes state
   When the bridge is absent (plain browser preview) it falls back to a
   local mock so the interface can be reviewed without Windows. */

(function () {
  "use strict";

  /* ------------------------------------------------------------ bridge */

  const bridge = window.foxify || null;
  const isMock = !bridge;

  const LOG_MAX = 400;
  const state = {
    settings: {},
    conn: { state: "disconnected", notice: "", error: "", exitIp: "" },
    traffic: { rx: 0, tx: 0, seconds: 0, totalDown: 0, totalUp: 0 },
    usage: { today: 0, week: 0, month: 0, total: 0, since: "", days: [] },
    servers: [],
    favorites: [],
    account: { signedIn: false, email: "", unlimited: true, quotaLeft: 0, quotaMax: 0, verify: "" },
    logs: [],
    directory: { countries: 0, refreshedAt: "" },
  };

  const $ = (sel, root) => (root || document).querySelector(sel);
  const $$ = (sel, root) => Array.from((root || document).querySelectorAll(sel));
  const el = (tag, cls, html) => {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (html != null) n.innerHTML = html;
    return n;
  };

  /* ------------------------------------------------------------ helpers */

  const UNITS = ["B", "KB", "MB", "GB", "TB"];
  function splitBytes(bytes) {
    let v = Math.max(0, Number(bytes) || 0);
    let i = 0;
    while (v >= 1024 && i < UNITS.length - 1) { v /= 1024; i++; }
    const digits = v >= 100 || i === 0 ? 0 : v >= 10 ? 1 : 2;
    return { value: v.toFixed(digits), unit: UNITS[i] };
  }
  function fmtBytes(bytes) {
    const p = splitBytes(bytes);
    return p.value + " " + p.unit;
  }
  function fmtRate(bytesPerSecond) { return fmtBytes(bytesPerSecond) + "/s"; }
  function fmtClock(seconds) {
    const s = Math.max(0, Math.floor(seconds || 0));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const r = s % 60;
    const pad = (n) => String(n).padStart(2, "0");
    return h > 0 ? h + ":" + pad(m) + ":" + pad(r) : m + ":" + pad(r);
  }
  function fmtDate(iso) {
    if (!iso) return "";
    try {
      return new Date(iso).toLocaleDateString(undefined, { year: "numeric", month: "short", day: "numeric" });
    } catch { return ""; }
  }

  async function call(action, payload) {
    if (isMock) return mock(action, payload);
    try {
      return await bridge.invoke(action, payload || {});
    } catch (err) {
      toast(String(err && err.message ? err.message : err), "err");
      throw err;
    }
  }

  function on(channel, handler) {
    if (bridge && bridge.on) bridge.on(channel, handler);
  }

  /* ------------------------------------------------------------ toasts */

  function toast(message, kind) {
    const box = $("#toasts");
    const icon = kind === "err" ? "alert-triangle" : kind === "ok" ? "circle-check" : "info-circle";
    const node = el("div", "toast toast--" + (kind || "info"),
      `<span data-icon="${icon}"></span><span>${escapeHtml(message)}</span>`);
    box.appendChild(node);
    Icons.inject(node);
    setTimeout(() => {
      node.classList.add("is-out");
      setTimeout(() => node.remove(), 220);
    }, kind === "err" ? 5200 : 3200);
  }

  function escapeHtml(value) {
    return String(value == null ? "" : value)
      .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
  }

  /* ------------------------------------------------------------ navigation */

  const pages = $$(".page");
  let currentPage = "connection";

  function goto(page, opts) {
    if (page === currentPage && !(opts && opts.force)) return;
    currentPage = page;
    pages.forEach((p) => p.classList.toggle("is-active", p.dataset.page === page));
    $$(".nav__item").forEach((b) => b.classList.toggle("is-active", b.dataset.page === page));
    movePill();
    if (page === "activity") drawActivity();
    if (page === "connection") drawSpark();
  }

  function movePill() {
    const active = $(".nav__item.is-active");
    const pill = $("#navPill");
    if (!active || !pill) return;
    const top = active.offsetTop;
    pill.style.transform = `translateY(${top}px)`;
    pill.style.opacity = "1";
  }

  $$(".nav__item").forEach((btn) => btn.addEventListener("click", () => goto(btn.dataset.page)));
  $("#accountCard").addEventListener("click", openAccount);
  $("#btnChangeLoc").addEventListener("click", () => goto("locations"));

  /* ------------------------------------------------------------ window chrome */

  const chrome = {
    minimize: () => call("window.minimize"),
    maximize: () => call("window.maximize"),
    close: () => call("window.close"),
  };
  const titlebar = $(".titlebar");
  if (titlebar) {
    titlebar.addEventListener("pointerdown", (e) => {
      if (e.button !== 0 || e.target.closest("button")) return;
      if (bridge && bridge.drag) bridge.drag();
    });
    titlebar.addEventListener("dblclick", (e) => {
      if (e.target.closest("button")) return;
      chrome.maximize();
    });
  }

  $("#winMin").addEventListener("click", chrome.minimize);
  $("#winMax").addEventListener("click", chrome.maximize);
  $("#winClose").addEventListener("click", chrome.close);

  /* ------------------------------------------------------------ connection */

  const powerBtn = $("#powerBtn");
  const connStage = () => $("#connStage");

  function applyConnState() {
    const s = state.conn.state;
    document.body.dataset.conn = s;
    const root = $(".page[data-page='connection']");
    if (root) root.dataset.state = s;
    const stage = connStage();
    if (stage) stage.classList.remove("state-disconnected", "state-connecting", "state-connected", "state-error");
    if (stage) stage.classList.add("state-" + s);

    const label = { disconnected: "Disconnected", connecting: "Connecting", connected: "Connected", error: "Attention needed" }[s] || s;
    $("#stateText").textContent = label;
    $("#navBadgeState").textContent = s === "connected" ? "on" : s === "connecting" ? "…" : s === "error" ? "err" : "off";

    const line = s === "connected"
      ? "All set — traffic is routed through " + (state.conn.location || "the tunnel") + "."
      : s === "connecting"
        ? "Negotiating with the nearest edge…"
        : s === "error"
          ? (state.conn.error || "The tunnel stopped. Check the log.")
          : (state.conn.notice || "Your traffic leaves this device directly.");
    $("#stateLine").textContent = line;
    powerBtn.setAttribute("aria-label", s === "connected" || s === "connecting" ? "Disconnect" : "Connect");

    $("#chipExit").textContent = state.conn.exitIp ? "Exit " + state.conn.exitIp : "No exit yet";
    $("#chipExit").className = "chip" + (state.conn.exitIp ? " chip--ok" : "");
    $("#sideExitIp").textContent = state.conn.exitIp || "—";
    renderRail();
  }

  powerBtn.addEventListener("click", () => {
    const ripple = $("#powerRipple");
    ripple.classList.remove("is-firing");
    void ripple.offsetWidth;
    ripple.classList.add("is-firing");
    const s = state.conn.state;
    if (s === "connected" || s === "connecting") call("connection.disconnect");
    else call("connection.connect");
  });

  $("#btnCheckIp").addEventListener("click", async () => {
    const ip = await call("connection.exitIp");
    if (ip) { state.conn.exitIp = ip; applyConnState(); }
  });

  $("#btnRefreshConn").addEventListener("click", async () => {
    await call("directory.refresh");
    toast("Server directory refreshed", "ok");
  });

  /* ------------------------------------------------------------ traffic ticker */

  let uiTimer = null;
  function startTicker() {
    if (uiTimer) return;
    uiTimer = setInterval(() => {
      const t = state.traffic;
      const connected = state.conn.state === "connected" || state.conn.state === "connecting";
      if (connected && t) {
        state.traffic.seconds = (state.traffic.seconds || 0) + 1;
      }
      renderTraffic();
    }, 1000);
  }

  const rateHistory = [];
  function renderTraffic() {
    const t = state.traffic || {};
    const down = splitBytes(t.rx || 0);
    const up = splitBytes(t.tx || 0);
    $("#statDown").textContent = down.value;
    $("#statDownUnit").textContent = down.unit + "/s";
    $("#statUp").textContent = up.value;
    $("#statUpUnit").textContent = up.unit + "/s";
    $("#statDownTotal").textContent = fmtBytes(t.totalDown || 0) + " this session";
    $("#statUpTotal").textContent = fmtBytes(t.totalUp || 0) + " this session";
    $("#sideUptime").textContent = state.conn.state === "connected" ? fmtClock(t.seconds) : "—";
    $("#sideSession").textContent = fmtBytes((t.totalDown || 0) + (t.totalUp || 0));

    rateHistory.push({ down: t.rx || 0, up: t.tx || 0 });
    if (rateHistory.length > 60) rateHistory.shift();
    if (currentPage === "connection") drawSpark();
  }

  function drawSpark() {
    const canvas = $("#sparkCanvas");
    if (!canvas) return;
    const dpr = window.devicePixelRatio || 1;
    const w = canvas.clientWidth || 280;
    const h = 54;
    canvas.width = Math.floor(w * dpr);
    canvas.height = Math.floor(h * dpr);
    const ctx = canvas.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    const data = rateHistory.length ? rateHistory : [{ down: 0, up: 0 }];
    const peak = Math.max(1, ...data.map((p) => Math.max(p.down, p.up)));
    $("#sparkPeak").textContent = "peak " + fmtRate(peak);

    const stepX = data.length > 1 ? w / (data.length - 1) : w;
    const drawSeries = (key, color, fill) => {
      ctx.beginPath();
      data.forEach((p, i) => {
        const x = i * stepX;
        const y = h - 3 - (p[key] / peak) * (h - 8);
        i === 0 ? ctx.moveTo(x, y) : ctx.lineTo(x, y);
      });
      ctx.strokeStyle = color;
      ctx.lineWidth = 1.6;
      ctx.lineJoin = "round";
      ctx.stroke();
      if (fill) {
        ctx.lineTo((data.length - 1) * stepX, h);
        ctx.lineTo(0, h);
        ctx.closePath();
        const g = ctx.createLinearGradient(0, 0, 0, h);
        g.addColorStop(0, fill);
        g.addColorStop(1, "rgba(249,115,22,0)");
        ctx.fillStyle = g;
        ctx.fill();
      }
    };
    drawSeries("down", "#f97316", "rgba(249,115,22,.22)");
    drawSeries("up", "#ff9d5c", null);
  }

  /* ------------------------------------------------------------ rail */

  function renderRail() {
    const s = state.settings || {};
    $("#chipMode").textContent = s.tun ? "TUN" : s.systemProxy ? "System proxy" : "Proxy only";
    $("#chipTun").textContent = "TUN " + (s.tun ? "on" : "off");
    $("#chipTun").className = "chip" + (s.tun ? " chip--accent" : "");
    $("#railPort").textContent = "127.0.0.1:" + (s.mixedPort || 1080);
    $("#railMode").textContent = s.tun ? "TUN (full device)" : s.systemProxy ? "System proxy" : "Manual proxy";
    $("#railDns").textContent = ({ google: "Google DoH", cloudflare: "Cloudflare DoH", quad9: "Quad9 DoH", custom: "Custom DoH" })[s.dnsProvider] || "System DNS";
    $("#railIpv6").textContent = ({ dual_stack: "Dual stack", prefer_ipv4: "Prefer IPv4", prefer_ipv6: "Prefer IPv6", ipv4_only: "IPv4 only", ipv6_only: "IPv6 only" })[s.ipMode] || "Dual stack";

    const loc = state.selected || {};
    const name = loc.name || "Fastest available";
    const sub = loc.sub || "Automatic selection";
    $("#locName").textContent = name;
    $("#locSub").textContent = sub;
    $("#navBadgeLoc").textContent = (state.directory && state.directory.countries) ? state.directory.countries + " countries" : "—";
    setFlag($("#locFlag"), loc.flag || loc.code);
  }

  function setFlag(node, code) {
    if (!node) return;
    if (code && /^[a-z]{2}$/.test(code)) {
      node.innerHTML = `<img alt="" src="flags/${code}.png" onerror="this.parentNode.innerHTML='<span data-icon=\\'world\\'></span>';Icons.inject(this.parentNode)">`;
    } else {
      node.innerHTML = '<span data-icon="world"></span>';
      Icons.inject(node);
    }
  }

  /* ------------------------------------------------------------ locations */

  let locQuery = "";
  let onlyFavorites = false;

  function renderLocations() {
    const host = $("#locList");
    const servers = state.servers || [];
    const q = locQuery.trim().toLowerCase();
    const favs = new Set(state.favorites || []);
    const filtered = servers.filter((s) => {
      if (onlyFavorites && !favs.has(s.code)) return false;
      if (!q) return true;
      return (s.name || "").toLowerCase().includes(q) || (s.sub || "").toLowerCase().includes(q) || (s.code || "").includes(q);
    });

    $("#locCount").textContent = filtered.length + " of " + servers.length + " locations";
    host.innerHTML = "";

    if (!filtered.length) {
      host.appendChild(el("div", "empty", servers.length
        ? "No location matches that search."
        : "No directory data yet. Press “Refresh directory” to load the Mozilla server list."));
      return;
    }

    const auto = filtered.filter((s) => s.auto);
    const cities = filtered.filter((s) => !s.auto);
    const list = el("div", "list");

    auto.forEach((s) => list.appendChild(serverRow(s, favs)));
    if (cities.length) {
      list.appendChild(el("div", "section-label", "Countries & cities"));
      cities.forEach((s) => list.appendChild(serverRow(s, favs)));
    }
    host.appendChild(list);
  }

  function serverRow(s, favs) {
    const isSel = state.selected && state.selected.code === s.code && state.selected.sub === s.sub;
    const row = el("div", "row" + (isSel ? " is-selected" : ""));
    row.innerHTML = `
      <span class="flag" style="width:28px;height:21px"></span>
      <span style="min-width:0">
        <div class="row__name">${escapeHtml(s.name)}</div>
        <div class="row__sub">${escapeHtml(s.sub || "")}</div>
      </span>
      <span class="row__meta">
        <span class="row__check" data-icon="circle-check"></span>
        <span class="ping ${pingClass(s.ping)}">${escapeHtml(s.ping || "—")}</span>
        <button class="iconbtn" title="Favourite" data-fav="${escapeHtml(s.code)}">
          <span data-icon="flag" style="${favs.has(s.code) ? "color:var(--accent-bright)" : ""}"></span>
        </button>
      </span>`;
    Icons.inject(row);
    setFlag($(".flag", row), s.flag || s.code);
    row.addEventListener("click", (ev) => {
      if (ev.target.closest("[data-fav]")) return;
      call("location.select", { code: s.code, sub: s.sub || "", name: s.name });
    });
    const favBtn = $("[data-fav]", row);
    favBtn.addEventListener("click", (ev) => {
      ev.stopPropagation();
      call("location.favorite", { code: s.code, on: !favs.has(s.code) });
    });
    return row;
  }

  function pingClass(ping) {
    if (!ping) return "ping--none";
    const ms = parseInt(ping, 10);
    if (isNaN(ms)) return "ping--none";
    if (ms < 80) return "";
    if (ms < 180) return "ping--mid";
    return "ping--far";
  }

  let searchTimer = null;
  $("#locSearch").addEventListener("input", (e) => {
    clearTimeout(searchTimer);
    const value = e.target.value;
    searchTimer = setTimeout(() => { locQuery = value; renderLocations(); }, 90);
  });
  $("#btnOnlyFav").addEventListener("click", (e) => {
    onlyFavorites = !onlyFavorites;
    e.currentTarget.classList.toggle("btn--accent", onlyFavorites);
    renderLocations();
  });
  $("#btnMeasure").addEventListener("click", async () => {
    toast("Measuring latency…");
    await call("directory.latency");
  });
  $("#btnRefreshLoc").addEventListener("click", async () => {
    toast("Refreshing directory…");
    const ok = await call("directory.refresh");
    toast(ok ? "Directory refreshed" : "Refresh failed — see the log", ok ? "ok" : "err");
  });

  /* ------------------------------------------------------------ activity */

  function renderUsage() {
    const u = state.usage || {};
    const set = (id, bytes, suffix) => {
      const p = splitBytes(bytes || 0);
      $(id).innerHTML = p.value + " <small>" + p.unit + (suffix || "") + "</small>";
    };
    set("#metToday", u.today);
    set("#metWeek", u.week);
    set("#metMonth", u.month);
    set("#metTotal", u.total);
    $("#metSince").textContent = u.since ? "since " + fmtDate(u.since) : "tracked locally";
  }

  function drawActivity() {
    const canvas = $("#activityCanvas");
    if (!canvas) return;
    const dpr = window.devicePixelRatio || 1;
    const w = canvas.clientWidth || 600;
    const h = canvas.clientHeight || 150;
    canvas.width = Math.floor(w * dpr);
    canvas.height = Math.floor(h * dpr);
    const ctx = canvas.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    const days = (state.usage && state.usage.days) || [];
    const values = days.length ? days.map((d) => d.bytes) : [0];
    const peak = Math.max(1, ...values);
    const padBottom = 18;
    const chartH = h - padBottom;
    const slot = w / Math.max(1, days.length || 14);

    // baseline
    ctx.strokeStyle = "rgba(255,255,255,.05)";
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.moveTo(0, chartH + .5);
    ctx.lineTo(w, chartH + .5);
    ctx.stroke();

    days.forEach((d, i) => {
      const barW = Math.max(4, Math.min(26, slot * 0.52));
      const x = i * slot + (slot - barW) / 2;
      const ratio = peak > 0 ? d.bytes / peak : 0;
      const barH = Math.max(d.bytes > 0 ? 4 : 2, ratio * (chartH - 10));
      const y = chartH - barH;
      const g = ctx.createLinearGradient(0, y, 0, chartH);
      g.addColorStop(0, d.bytes > 0 ? "rgba(249,115,22,.95)" : "rgba(255,255,255,.06)");
      g.addColorStop(1, d.bytes > 0 ? "rgba(194,65,12,.25)" : "rgba(255,255,255,.03)");
      ctx.fillStyle = g;
      const r = Math.min(4, barW / 2);
      roundRect(ctx, x, y, barW, barH, r);
      ctx.fill();

      ctx.fillStyle = "rgba(255,255,255,.26)";
      ctx.font = "9px Inter, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText(d.label || "", x + barW / 2, h - 5);
    });
    if (!days.length) {
      ctx.fillStyle = "rgba(255,255,255,.25)";
      ctx.font = "11px Inter, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText("No traffic recorded yet", w / 2, chartH / 2);
    }
  }

  function roundRect(ctx, x, y, w, h, r) {
    ctx.beginPath();
    ctx.moveTo(x + r, y);
    ctx.arcTo(x + w, y, x + w, y + h, r);
    ctx.arcTo(x + w, y + h, x, y + h, 0);
    ctx.arcTo(x, y + h, x, y, 0);
    ctx.arcTo(x, y, x + w, y, r);
    ctx.closePath();
  }

  function renderLogs() {
    const view = $("#logView");
    if (!view) return;
    const logs = state.logs || [];
    $("#logCount").textContent = logs.length;
    const atBottom = view.scrollHeight - view.scrollTop - view.clientHeight < 40;
    view.innerHTML = logs.slice(-LOG_MAX).map((l) =>
      `<div class="log log--${escapeHtml(l.level || "info")}"><span class="log__t">${escapeHtml(l.time || "")}</span><span class="log__m">${escapeHtml(l.message || "")}</span></div>`
    ).join("");
    if (atBottom) view.scrollTop = view.scrollHeight;
  }

  $("#btnCopyLogs").addEventListener("click", async () => {
    const text = (state.logs || []).map((l) => `${l.time} [${l.level}] ${l.message}`).join("\n");
    await call("log.copy", { text });
    toast("Log copied to clipboard", "ok");
  });
  $("#btnDiagnostics").addEventListener("click", async () => {
    toast("Running diagnostics…");
    await call("diagnostics.run");
  });

  /* ------------------------------------------------------------ settings */

  const SETTING_GROUPS = [
    {
      id: "tunnel", icon: "network", title: "Tunnel", desc: "How traffic is captured on this device",
      rows: [
        { key: "tun", type: "switch", name: "TUN mode", hint: "Route the whole device. Needs administrator rights." },
        { key: "systemProxy", type: "switch", name: "Set system proxy", hint: "Windows-wide proxy at the local port. Ignored when TUN is on." },
        { key: "mixedPort", type: "number", name: "Local proxy port", hint: "Loopback port for HTTP/SOCKS5 (1080–65535)." },
        { key: "bypassLocalNetwork", type: "switch", name: "Bypass local network", hint: "Keep LAN, loopback and link-local ranges off the tunnel." },
      ],
    },
    {
      id: "dns", icon: "world", title: "DNS & routing", desc: "Resolver and address family",
      rows: [
        { key: "dnsProvider", type: "select", name: "DNS over HTTPS", hint: "Applied inside the tunnel.", options: [["google", "Google"], ["cloudflare", "Cloudflare"], ["quad9", "Quad9"], ["custom", "Custom URL"]] },
        { key: "customDoh", type: "text", name: "Custom DoH URL", hint: "https://host/dns-query — no query string or credentials." },
        { key: "ipMode", type: "select", name: "IP family", hint: "Which address families the tunnel resolves.", options: [["dual_stack", "Dual stack"], ["prefer_ipv4", "Prefer IPv4"], ["prefer_ipv6", "Prefer IPv6"], ["ipv4_only", "IPv4 only"], ["ipv6_only", "IPv6 only"]] },
        { key: "mtu", type: "number", name: "TUN MTU", hint: "1280 is safe for most networks." },
      ],
    },
    {
      id: "behaviour", icon: "bolt", title: "Behaviour", desc: "Startup and connection habits",
      rows: [
        { key: "connectOnLaunch", type: "switch", name: "Connect on launch", hint: "Independent of Windows autostart." },
        { key: "tryAlternateEdges", type: "switch", name: "Try alternate edges", hint: "Fall back to other servers if the first one refuses." },
        { key: "fragmentOnDpi", type: "switch", name: "TLS fragmentation", hint: "Split the ClientHello for restrictive networks. May reduce speed." },
        { key: "blockQuic443", type: "switch", name: "Block UDP 443", hint: "Troubleshooting only — some apps will break." },
      ],
    },
    {
      id: "advanced", icon: "adjustments", title: "Advanced", desc: "Rarely changed",
      rows: [
        { key: "userAgent", type: "text", name: "User agent", hint: "Sent to accounts.firefox.com and vpn.mozilla.org." },
      ],
    },
  ];

  function renderSettings() {
    const grid = $("#settingsGrid");
    grid.innerHTML = "";
    SETTING_GROUPS.forEach((group, index) => {
      const node = el("div", "group" + (index === 0 ? " is-open" : ""));
      node.innerHTML = `
        <button class="group__head">
          <span class="group__icon" data-icon="${group.icon}"></span>
          <span>
            <span class="group__title" style="display:block">${group.title}</span>
            <span class="group__desc">${group.desc}</span>
          </span>
          <span class="group__chev" data-icon="chevron-down"></span>
        </button>
        <div class="group__body"><div class="group__inner"><div></div></div></div>`;
      Icons.inject(node);
      $(".group__head", node).addEventListener("click", () => node.classList.toggle("is-open"));
      const body = $(".group__inner > div", node);
      group.rows.forEach((row) => body.appendChild(settingRow(row)));
      grid.appendChild(node);
    });

    const about = el("div", "group is-open");
    about.innerHTML = `
      <div class="group__head" style="cursor:default">
        <span class="group__icon" data-icon="info-circle"></span>
        <span>
          <span class="group__title" style="display:block">About Foxify</span>
          <span class="group__desc">Local-only desktop client</span>
        </span>
      </div>
      <div style="padding:0 15px 14px">
        <div class="about-row"><span data-icon="brand-firefox"></span>Accounts: accounts.firefox.com · Guardian: vpn.mozilla.org</div>
        <div class="about-row"><span data-icon="shield-lock"></span>Secrets are DPAPI-protected for this Windows user only.</div>
        <div class="about-row"><span data-icon="brand-github"></span><a href="#" data-open="repo">Source &amp; releases on GitHub</a></div>
        <div class="about-row" style="color:var(--text-3)"><span>Version</span><span style="margin-left:auto" id="aboutVersion">4.0.0</span></div>
        <div class="notice" style="margin-top:10px">
          <span data-icon="alert-triangle"></span>
          <span>There is no kill switch. System proxy and TUN cover most traffic but not every request; do not rely on this build for anonymity without your own review.</span>
        </div>
      </div>`;
    Icons.inject(about);
    grid.appendChild(about);
    const repoLink = $("[data-open]", about);
    if (repoLink) repoLink.addEventListener("click", (e) => { e.preventDefault(); call("shell.open", { target: "repo" }); });
  }

  function settingRow(row) {
    const node = el("div", "setting");
    const value = state.settings ? state.settings[row.key] : undefined;
    node.innerHTML = `<span class="setting__text"><span class="setting__name">${row.name}</span><span class="setting__hint">${row.hint || ""}</span></span>`;
    const control = el("span", "setting__control");
    let input;
    if (row.type === "switch") {
      input = el("button", "switch" + (value ? " is-on" : ""));
      input.setAttribute("role", "switch");
      input.addEventListener("click", () => {
        const next = !input.classList.contains("is-on");
        input.classList.toggle("is-on", next);
        saveSetting(row.key, next);
      });
    } else if (row.type === "select") {
      input = el("select", "select");
      row.options.forEach(([v, label]) => {
        const o = el("option", null, label);
        o.value = v;
        if (v === value) o.selected = true;
        input.appendChild(o);
      });
      input.addEventListener("change", () => saveSetting(row.key, input.value));
    } else if (row.type === "number") {
      input = el("input", "mini-input");
      input.style.width = "98px";
      input.style.paddingRight = "10px";
      input.type = "number";
      input.value = value == null ? "" : value;
      input.addEventListener("change", () => saveSetting(row.key, Number(input.value)));
    } else {
      input = el("input", "mini-input");
      input.style.width = "240px";
      input.style.paddingRight = "10px";
      input.type = "text";
      input.value = value == null ? "" : value;
      input.spellcheck = false;
      input.addEventListener("change", () => saveSetting(row.key, input.value));
    }
    control.appendChild(input);
    node.appendChild(control);
    return node;
  }

  let saveTimer = null;
  function saveSetting(key, value) {
    state.settings[key] = value;
    renderRail();
    clearTimeout(saveTimer);
    saveTimer = setTimeout(async () => {
      const res = await call("settings.update", { key, value });
      if (res && res.error) { toast(res.error, "err"); return; }
      if (key === "tun" || key === "systemProxy" || key === "dnsProvider") toast("Saved — reconnect to apply", "ok");
    }, 160);
  }

  $("#btnResetSettings").addEventListener("click", async () => {
    const res = await call("settings.reset");
    if (res && res.settings) { state.settings = res.settings; renderSettings(); renderRail(); toast("Defaults restored", "ok"); }
  });

  /* ------------------------------------------------------------ account */

  function openAccount() {
    renderAccount();
    $("#accountModal").classList.add("is-open");
  }
  $("#accountClose").addEventListener("click", () => $("#accountModal").classList.remove("is-open"));
  $("#accountModal").addEventListener("click", (e) => { if (e.target === $("#accountModal")) $("#accountModal").classList.remove("is-open"); });

  function renderAccount() {
    const a = state.account || {};
    $("#accountName").textContent = a.signedIn ? (a.email || "Signed in") : "Not signed in";
    $("#accountMeta").textContent = a.signedIn ? (a.unlimited ? "Unlimited plan" : "Limited plan") : "Firefox Account";

    const signedOut = !a.signedIn;
    const verifying = !!a.verify;
    $("#accountSignedOut").style.display = signedOut && !verifying ? "" : "none";
    $("#accountVerify").style.display = verifying ? "" : "none";
    $("#accountSignedIn").style.display = a.signedIn ? "" : "none";
    if (a.signedIn) {
      $("#heroName").textContent = a.email || "Signed in";
      $("#heroMail").textContent = a.email || "";
      $("#heroPlan").textContent = a.unlimited ? "Unlimited" : "Limited";
      $("#heroQuota").textContent = a.unlimited ? "Unlimited" : fmtBytes(a.quotaLeft || 0);
    }
    if (verifying) {
      $("#verifyHint").textContent = a.verify === "totp"
        ? "This account uses two-step authentication — enter the 6-digit authenticator code."
        : "Firefox emailed you a confirmation code — enter it to finish signing in.";
    }
  }

  $("#btnLogin").addEventListener("click", async () => {
    const email = $("#loginEmail").value.trim();
    const password = $("#loginPassword").value;
    $("#loginError").textContent = "";
    if (!email || !password) { $("#loginError").textContent = "Enter your email and password."; return; }
    const result = await call("account.login", { email, password });
    $("#loginPassword").value = "";
    if (result && result.error) { $("#loginError").textContent = result.error; return; }
    renderAccount();
    toast("Signed in", "ok");
  });

  $("#btnVerify").addEventListener("click", async () => {
    const code = $("#verifyCode").value.trim();
    $("#verifyError").textContent = "";
    const result = await call("account.verify", { code });
    if (result && result.error) { $("#verifyError").textContent = result.error; return; }
    state.account.verify = "";
    renderAccount();
  });

  $("#btnLogout").addEventListener("click", async () => {
    await call("account.logout");
    renderAccount();
    toast("Signed out");
  });

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") $("#accountModal").classList.remove("is-open");
    if (e.key === "Enter" && $("#accountModal").classList.contains("is-open")) {
      if ($("#accountSignedOut").style.display !== "none") $("#btnLogin").click();
      else if ($("#accountVerify").style.display !== "none") $("#btnVerify").click();
    }
  });

  /* ------------------------------------------------------------ host events */

  on("state", (payload) => { Object.assign(state, payload); paint(); });
  on("conn", (payload) => { state.conn = Object.assign({}, state.conn, payload); applyConnState(); });
  on("traffic", (payload) => { state.traffic = payload; renderTraffic(); });
  on("servers", (payload) => { state.servers = payload.servers || []; state.selected = payload.selected; state.favorites = payload.favorites || []; renderLocations(); renderRail(); });
  on("usage", (payload) => { state.usage = payload; renderUsage(); if (currentPage === "activity") drawActivity(); });
  on("log", (payload) => { state.logs.push(payload); if (state.logs.length > LOG_MAX) state.logs.shift(); if (currentPage === "activity") renderLogs(); });
  on("logs", (payload) => { state.logs = payload || []; renderLogs(); });
  on("account", (payload) => { state.account = payload; renderAccount(); renderRail(); });
  on("settings", (payload) => { state.settings = payload; renderSettings(); renderRail(); });
  on("toast", (payload) => toast(payload.message, payload.kind));

  function paint() {
    applyConnState();
    renderTraffic();
    renderLocations();
    renderSettings();
    renderUsage();
    renderLogs();
    renderRail();
    renderAccount();
    startTicker();
    requestAnimationFrame(movePill);
  }

  /* ------------------------------------------------------------ boot */

  window.addEventListener("resize", () => {
    movePill();
    if (currentPage === "connection") drawSpark();
    if (currentPage === "activity") drawActivity();
  });

  async function boot() {
    Icons.inject(document);
    renderSettings();
    renderRail();
    renderLocations();
    applyConnState();
    startTicker();
    requestAnimationFrame(movePill);
    const initial = await call("app.state");
    if (initial) { Object.assign(state, initial); paint(); }
  }

  /* ------------------------------------------------------------ mock host (browser preview only) */

  function mock(action, payload) {
    const wait = (ms, value) => new Promise((r) => setTimeout(() => r(value), ms));
    switch (action) {
      case "app.state":
      case "state":
        return wait(60, {
          settings: { tun: false, systemProxy: true, mixedPort: 1080, dnsProvider: "google", ipMode: "dual_stack", mtu: 1280, bypassLocalNetwork: true, connectOnLaunch: false, tryAlternateEdges: true, fragmentOnDpi: false, blockQuic443: false, userAgent: "MozillaVPN/2.24.0 (sys:windows 10.0)", customDoh: "" },
          conn: { state: "disconnected", notice: "", error: "", exitIp: "" },
          traffic: { rx: 0, tx: 0, seconds: 0, totalDown: 0, totalUp: 0 },
          usage: { today: 182 * 1048576, week: 1.4 * 1073741824, month: 6.2 * 1073741824, total: 41 * 1073741824, since: "2026-11-15", days: buildMockDays() },
          servers: mockServers(),
          favorites: ["deu", "nld"],
          selected: { code: "deu", sub: "Frankfurt", name: "Germany", flag: "de" },
          directory: { countries: 42, refreshedAt: "" },
          account: { signedIn: false, email: "", unlimited: true, quotaLeft: 0, quotaMax: 0, verify: "" },
          logs: [
            { time: "10:02:11", level: "info", message: "Preview mode: offline sample data" },
            { time: "10:02:11", level: "info", message: "Server directory: 42 countries" },
          ],
        });
      case "connection.connect": {
        state.conn = { state: "connecting", notice: "", error: "", exitIp: "" };
        applyConnState();
        setTimeout(() => {
          state.conn = { state: "connected", notice: "", error: "", exitIp: "185.199.109.42 · DE", location: "Germany" };
          applyConnState();
          let down = 0, up = 0, sec = 0;
          setInterval(() => {
            sec++;
            down += Math.random() * 900000;
            up += Math.random() * 180000;
            state.traffic = { rx: 200000 + Math.random() * 2200000, tx: 30000 + Math.random() * 240000, seconds: sec, totalDown: down, totalUp: up };
            renderTraffic();
          }, 1000);
        }, 1400);
        return wait(50);
      }
      case "connection.disconnect":
        state.conn = { state: "disconnected", notice: "", error: "", exitIp: "" };
        state.traffic = { rx: 0, tx: 0, seconds: 0, totalDown: 0, totalUp: 0 };
        applyConnState();
        return wait(50);
      case "connection.exitIp":
        return wait(700, "185.199.109.42 · DE");
      case "directory.latency":
        state.servers = mockServers();
        renderLocations();
        return wait(400);
      case "location.select":
        state.selected = payload;
        state.servers = mockServers();
        renderLocations(); renderRail();
        return wait(80);
      case "location.favorite": {
        const set = new Set(state.favorites);
        payload.on ? set.add(payload.code) : set.delete(payload.code);
        state.favorites = Array.from(set);
        renderLocations();
        return wait(40);
      }
      case "settings.update":
        return wait(40, { ok: true });
      case "settings.reset":
        return wait(80, { ok: true, settings: state.settings });
      case "log.copy":
        try { navigator.clipboard.writeText(payload.text); } catch { }
        return wait(40);
      default:
        return wait(40, { ok: true });
    }
  }

  function buildMockDays() {
    const out = [];
    const now = new Date();
    for (let i = 13; i >= 0; i--) {
      const d = new Date(now.getTime() - i * 86400000);
      out.push({
        label: d.toLocaleDateString(undefined, { day: "2-digit" }),
        bytes: i === 4 ? 0 : Math.floor(Math.random() * 1.6 * 1073741824),
      });
    }
    return out;
  }

  function mockServers() {
    const data = [
      ["deu", "de", "Germany", "Frankfurt"],
      ["nld", "nl", "Netherlands", "Amsterdam"],
      ["usa", "us", "United States", "New York"],
      ["gbr", "gb", "United Kingdom", "London"],
      ["fra", "fr", "France", "Paris"],
      ["swe", "se", "Sweden", "Stockholm"],
      ["jpn", "jp", "Japan", "Tokyo"],
      ["sgp", "sg", "Singapore", "Singapore"],
      ["can", "ca", "Canada", "Toronto"],
      ["che", "ch", "Switzerland", "Zurich"],
    ];
    const rows = [{ code: "REC", name: "Fastest available", sub: "Automatic selection", auto: true, ping: "32 ms", flag: "" }];
    data.forEach(([code, flag, name, city]) => {
      rows.push({ code, flag, name, sub: city, ping: Math.floor(20 + Math.random() * 190) + " ms" });
    });
    return rows;
  }

  boot();
})();
