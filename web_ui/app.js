/* RunTempo · QWebChannel Frontend Controller (Zero-Flicker Incremental 3D Glass UI) */
(() => {
  "use strict";

  const ARCHIVE_PALETTE = [
    "#475368", "#5a463a", "#3c4b4e", "#4e4157", "#3f4f3f",
    "#634d39", "#374459", "#5c3f44", "#455252", "#514a3c",
    "#3d465e", "#56433b", "#40514a", "#4a4356",
  ];

  const STATUS_LABEL = {
    playing: "播放中",
    synced: "已同步",
    over_limit: "超限",
    analyzing: "百科读取中",
    pending: "待同步",
    standby: "已解锁",
    error: "失败",
  };

  const MODE_LABEL = {
    list_loop: "列表循环",
    single_loop: "单曲循环",
    sequential: "顺序播放",
  };

  const WALL_HALF_WINDOW = 11;
  const WALL_STEP_X = 48;
  const RULER_HALF_WINDOW = 3;
  const WHEEL_THRESHOLD = 45;

  const app = {
    backend: null,
    view: "wall",
    detailTab: "record",
    playlistFilter: "all",
    listStatusFilter: "all",
    listSort: "default",
    listKeyword: "",

    state: {
      playing: false,
      position_ms: 0,
      duration_ms: 0,
      current_track: null,
      target_bpm: 180,
      live_rate: 1.0,
      over_limit: false,
      sync_lock: true,
      pitch_comp: true,
      smart_octave: true,
      max_stretch: 25,
      clamp_over_limit: false,
      manual_offset_pct: 0,
      play_mode: "list_loop",
      volume: 85,
      presets: [160, 170, 175, 180, 185],
    },
    prevStateSnap: {
      curTimeStr: "",
      durTimeStr: "",
      playing: null,
      volume: null,
      playMode: "",
      trackSig: "",
      dspSig: "",
      presetSig: "",
      loggedIn: null,
    },
    pendingStateRaf: 0,

    playlists: { local: [], netease: [], active: { type: "local", id: 1, name: "我的跑步歌单" } },
    tracksPayload: { playlist_type: "local", playlist_id: 1, playlist_name: "我的跑步歌单", tracks: [] },
    account: { logged_in: false },

    // Discover (NetEase Home Recommendations) state
    discoverData: null,
    discoverCategory: "全部",
    discoverLoading: false,
    discoverLoadedLoggedIn: null,

    // Settings / Local Cache state
    cacheInfo: null,
    cacheSelected: new Set(),
    cacheKeyword: "",
    draggingCacheSlider: false,

    selectedIndex: 0,
    selectorFocusIndex: 0,
    lastPlaylistKey: "",
    lastPlayingPath: "",
    seeking: false,
    seekHovered: false,
    draggingVolume: false,
    draggingDspSlider: false,
    draggingMetroVol: false,
    promptCallback: null,
    dspMounts: [],
    metronome: null,
    beatPulseTimer: 0,
    rotX: 4,
    rotY: 16,

    // Persistent DOM node pools (eliminates innerHTML resets & flicker)
    wallPool: new Map(),      // trackIndex -> { slot, title, bpm, disc, discImg }
    wallPoolKey: "",
    rulerPool: new Map(),     // `${type}:${id}` -> { el, kicker, title, sub, num, idx }
    rulerListSig: "",
    selectBgSig: "",
    listRowMap: new Map(),    // path -> { row, bpmSpan, pulseDot, rateEl, badgeEl, sig, origIdx, track }
    listOrderSig: "",
    listSwitchSig: "",
    detailEditTrackId: null,
    loadingPlaylist: false,

    // Quantitative diagnostics for automated regression testing
    perf: {
      dspPresetBuildCount: 0,
      wallFullRebuildCount: 0,
      listFullRebuildCount: 0,
    },
  };

  const $ = (id) => document.getElementById(id);

  function fmtTimeMs(ms) {
    const s = Math.max(0, Math.floor((ms || 0) / 1000));
    const m = Math.floor(s / 60);
    const r = s % 60;
    return `${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`;
  }

  function fmtTimeSec(sec) {
    return fmtTimeMs((sec || 0) * 1000);
  }

  function fmtBytes(bytes) {
    const n = Math.max(0, Number(bytes) || 0);
    if (n < 1024) return `${n} B`;
    if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
    if (n < 1024 * 1024 * 1024) return `${(n / (1024 * 1024)).toFixed(2)} MB`;
    return `${(n / (1024 * 1024 * 1024)).toFixed(2)} GB`;
  }

  function fmtPlayCount(count) {
    const n = Math.max(0, Number(count) || 0);
    if (n >= 100000000) return `${(n / 100000000).toFixed(1)}亿`;
    if (n >= 10000) return `${(n / 10000).toFixed(1)}万`;
    return String(Math.round(n));
  }

  function optimizeCover(url, size = 400) {
    if (!url) return "";
    if (url.includes("music.126.net") && !url.includes("param=")) {
      const sep = url.includes("?") ? "&" : "?";
      return `${url}${sep}param=${size}y${size}`;
    }
    return url;
  }

  function hashStr(str) {
    let h = 2166136261;
    for (let i = 0; i < str.length; i++) {
      h ^= str.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
    return Math.abs(h);
  }

  function spineColor(track) {
    const key = `${track.title || ""}|${track.artist || ""}`;
    return ARCHIVE_PALETTE[hashStr(key) % ARCHIVE_PALETTE.length];
  }

  function currentTrackList() {
    return app.tracksPayload.tracks || [];
  }

  function focusedTrack() {
    const list = currentTrackList();
    if (!list.length) return null;
    const idx = Math.max(0, Math.min(list.length - 1, app.selectedIndex));
    return list[idx];
  }

  function allMergedPlaylists() {
    const local = (app.playlists.local || []).map((p) => ({
      type: "local",
      id: p.id,
      name: p.name,
      count: p.song_count || 0,
      cover_url: "",
      creator: "本地曲库",
    }));
    const netease = (app.playlists.netease || []).map((p) => ({
      type: "netease",
      id: String(p.id),
      name: p.name,
      count: p.track_count || 0,
      cover_url: p.cover_url || "",
      creator: p.creator || "网易云音乐",
    }));
    if (app.playlistFilter === "local") return local;
    if (app.playlistFilter === "netease") return netease;
    return [...netease, ...local];
  }

  function setPlaylistLoading(active) {
    app.loadingPlaylist = !!active;
    $("btnHeaderPlaylist").classList.toggle("is-loading", app.loadingPlaylist);
  }

  function showToast(level, msg) {
    const stack = $("toastStack");
    const el = document.createElement("div");
    el.className = `toast ${level || "info"}`;
    el.textContent = msg;
    stack.appendChild(el);
    setTimeout(() => {
      el.style.opacity = "0";
      el.style.transform = "translateX(16px)";
      el.style.transition = "opacity 0.25s ease, transform 0.25s ease";
      setTimeout(() => el.remove(), 260);
    }, 3200);
  }

  // Deduplicated image loader — skips rewriting img.src when URL hasn't changed
  function setImgWithFallback(imgEl, fallbackEl, url) {
    const next = url || "";
    if (imgEl.dataset.srcUrl === next) return;
    imgEl.dataset.srcUrl = next;
    if (next) {
      imgEl.onerror = () => {
        if (imgEl.dataset.srcUrl !== next) return;
        imgEl.classList.add("hidden");
        if (fallbackEl) fallbackEl.classList.remove("hidden");
      };
      imgEl.src = next;
      imgEl.classList.remove("hidden");
      if (fallbackEl) fallbackEl.classList.add("hidden");
    } else {
      imgEl.removeAttribute("src");
      imgEl.classList.add("hidden");
      if (fallbackEl) fallbackEl.classList.remove("hidden");
    }
  }

  function openModal(id) {
    $(id).classList.remove("hidden");
  }

  function closeModal(id) {
    $(id).classList.add("hidden");
    if (id === "qrModalBackdrop" && app.backend) {
      app.backend.cancelNetEaseQrLogin();
    }
  }

  function openPrompt(title, initialVal, cb) {
    $("promptTitle").textContent = title;
    $("promptInput").value = initialVal || "";
    app.promptCallback = cb;
    openModal("promptModalBackdrop");
    setTimeout(() => $("promptInput").focus(), 40);
  }

  function escapeHtml(str) {
    return String(str || "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function trackBpmText(t) {
    return t.bpm ? `${Math.round(t.bpm)}` : t.sync_status === "analyzing" ? "…" : "";
  }

  function trackListMetaSig(t) {
    return `${t.bpm ?? ""}|${t.stretch_rate ?? ""}|${t.stretch_pct ?? ""}|${t.stretch_mult ?? ""}|${t.sync_status ?? ""}|${t.title ?? ""}|${t.artist ?? ""}`;
  }

  /* ============ View Switching ============ */
  function setView(viewName) {
    if (!["wall", "select", "detail", "list", "discover", "settings"].includes(viewName)) return;
    app.view = viewName;
    document.body.dataset.view = viewName;
    document.querySelectorAll(".view").forEach((v) => v.classList.remove("active"));
    $(`view${viewName.charAt(0).toUpperCase()}${viewName.slice(1)}`).classList.add("active");

    document.querySelectorAll(".nav-link[data-nav]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.nav === viewName);
    });

    if (viewName === "wall") renderWall();
    if (viewName === "select") renderSelector();
    if (viewName === "detail") {
      renderDetail(false);
      requestAnimationFrame(syncTabIndicator);
    }
    if (viewName === "list") renderList();
    if (viewName === "discover") {
      renderDiscover();
      const loggedNow = !!(app.account && app.account.logged_in);
      if (!app.discoverData || app.discoverLoadedLoggedIn !== loggedNow) {
        requestDiscover(app.discoverCategory);
      }
    }
    if (viewName === "settings") {
      renderSettings();
      requestCacheInfo();
    }
  }

  /* ============ View 1: Persistent 3D Spine Node Pool ============ */
  function buildWallSpineNode(t, i) {
    const slot = document.createElement("div");
    slot.className = "spine-slot";
    slot.dataset.idx = String(i);
    slot.style.setProperty("--spine-color", spineColor(t));

    const front = document.createElement("div");
    front.className = "spine-front";
    const dot = document.createElement("div");
    dot.className = "spine-dot";
    const title = document.createElement("div");
    title.className = "spine-title";
    title.textContent = t.title || "未命名";
    const bpm = document.createElement("div");
    bpm.className = "spine-bpm";
    bpm.textContent = trackBpmText(t);
    front.append(dot, title, bpm);

    const side = document.createElement("div");
    side.className = "spine-side";
    const top = document.createElement("div");
    top.className = "spine-top";

    const disc = document.createElement("div");
    disc.className = "spine-disc hidden";
    const discImg = document.createElement("img");
    discImg.alt = "";
    discImg.className = "hidden";
    disc.appendChild(discImg);

    slot.append(top, side, front, disc);

    return { slot, title, bpm, disc, discImg };
  }

  function renderWall() {
    const tracks = currentTrackList();
    const rackMain = $("rackMain");
    const rackBack = $("rackBack");
    const rackFront = $("rackFront");
    const emptyEl = $("wallEmpty");
    const callout = $("wallCallout");
    const counter = $("wallCounter");

    if (!tracks.length) {
      rackMain.innerHTML = "";
      rackBack.innerHTML = "";
      rackFront.innerHTML = "";
      app.wallPool.clear();
      app.wallPoolKey = "";
      emptyEl.classList.remove("hidden");
      callout.classList.add("hidden");
      counter.classList.add("hidden");
      return;
    }

    emptyEl.classList.add("hidden");
    callout.classList.remove("hidden");
    counter.classList.remove("hidden");

    const curIdx = Math.max(0, Math.min(tracks.length - 1, app.selectedIndex));
    app.selectedIndex = curIdx;

    const poolKey = `${app.tracksPayload.playlist_type}:${app.tracksPayload.playlist_id}:${tracks.length}`;
    if (poolKey !== app.wallPoolKey) {
      app.wallPoolKey = poolKey;
      app.wallPool.clear();
      rackMain.innerHTML = "";
      app.perf.wallFullRebuildCount += 1;
      // Static echo racks built once per playlist
      renderEchoRack(rackBack, tracks, 15, WALL_STEP_X);
      renderEchoRack(rackFront, tracks, 11, WALL_STEP_X);
    }

    syncWallWindow(tracks, curIdx);
    updateWallCallout(tracks[curIdx], curIdx, tracks.length);
  }

  function syncWallWindow(tracks, curIdx) {
    const rackMain = $("rackMain");
    const start = Math.max(0, curIdx - WALL_HALF_WINDOW);
    const end = Math.min(tracks.length - 1, curIdx + WALL_HALF_WINDOW);
    const playingPath = app.state.current_track ? String(app.state.current_track.path || "") : "";

    // Evict nodes outside the active window
    for (const [idx, entry] of app.wallPool.entries()) {
      if (idx < start || idx > end) {
        entry.slot.remove();
        app.wallPool.delete(idx);
      }
    }

    const frag = document.createDocumentFragment();
    for (let i = start; i <= end; i++) {
      const t = tracks[i];
      const rel = i - curIdx;
      const isAct = i === curIdx;
      const isPlaying = !!playingPath && String(t.path || "") === playingPath;

      let entry = app.wallPool.get(i);
      if (!entry) {
        entry = buildWallSpineNode(t, i);
        app.wallPool.set(i, entry);
        frag.appendChild(entry.slot);
      }

      const x = rel * WALL_STEP_X + (rel > 0 ? 44 : 0);
      const y = isAct ? -64 : Math.abs(rel) * 2;
      const z = isAct ? 36 : -Math.abs(rel) * 2;
      entry.slot.style.transform = `translate3d(${x}px, ${y}px, ${z}px)`;
      entry.slot.style.zIndex = String(100 - Math.abs(rel));
      entry.slot.classList.toggle("active", isAct);
      entry.slot.classList.toggle("is-playing", isPlaying);

      const nextTitle = t.title || "未命名";
      if (entry.title.textContent !== nextTitle) entry.title.textContent = nextTitle;
      const nextBpm = trackBpmText(t);
      if (entry.bpm.textContent !== nextBpm) entry.bpm.textContent = nextBpm;

      if (isAct) {
        entry.disc.classList.remove("hidden");
        setImgWithFallback(entry.discImg, null, optimizeCover(t.cover_url, 400));
      } else {
        entry.disc.classList.add("hidden");
      }
    }

    if (frag.childNodes.length) {
      rackMain.appendChild(frag);
    }
  }

  // Zero-DOM-rebuild incremental update for 250ms Wiki BPM backfill
  function patchWallMetadata() {
    const tracks = currentTrackList();
    if (!tracks.length) return;
    const poolKey = `${app.tracksPayload.playlist_type}:${app.tracksPayload.playlist_id}:${tracks.length}`;
    if (poolKey !== app.wallPoolKey) {
      renderWall();
      return;
    }
    const playingPath = app.state.current_track ? String(app.state.current_track.path || "") : "";
    for (const [idx, entry] of app.wallPool.entries()) {
      const t = tracks[idx];
      if (!t) continue;
      const nextTitle = t.title || "未命名";
      if (entry.title.textContent !== nextTitle) entry.title.textContent = nextTitle;
      const nextBpm = trackBpmText(t);
      if (entry.bpm.textContent !== nextBpm) entry.bpm.textContent = nextBpm;
      const isPlaying = !!playingPath && String(t.path || "") === playingPath;
      entry.slot.classList.toggle("is-playing", isPlaying);
    }
    const curIdx = Math.max(0, Math.min(tracks.length - 1, app.selectedIndex));
    updateWallCallout(tracks[curIdx], curIdx, tracks.length);
  }

  function renderEchoRack(container, tracks, count, stepX) {
    container.innerHTML = "";
    const frag = document.createDocumentFragment();
    const half = Math.floor(count / 2);
    for (let r = -half; r <= half; r++) {
      const idx = (r * 2 + tracks.length * 10) % tracks.length;
      const t = tracks[idx];
      const slot = document.createElement("div");
      slot.className = "spine-slot";
      slot.style.setProperty("--spine-color", spineColor(t));
      slot.style.transform = `translate3d(${r * stepX}px, 0px, 0px)`;
      const front = document.createElement("div");
      front.className = "spine-front";
      const title = document.createElement("div");
      title.className = "spine-title";
      title.textContent = t.title || "";
      front.appendChild(title);
      const top = document.createElement("div");
      top.className = "spine-top";
      slot.append(top, front);
      frag.appendChild(slot);
    }
    container.appendChild(frag);
  }

  function updateWallCallout(t, idx, total) {
    if (!t) return;
    $("calloutPlaylistBtn").textContent = `${app.tracksPayload.playlist_name || "当前歌单"} ↗`;
    $("calloutTitle").textContent = t.title || "未命名曲目";

    const idPart = t.source_id === "netease" && t.remote_id ? `SONG ID: ${t.remote_id}` : "LOCAL FILE";
    $("calloutMetaText").textContent = `${idPart} / ${t.artist || "未知歌手"}`;
    $("calloutSourceTag").textContent = t.source_id === "netease" ? "NETEASE" : "LOCAL";

    const origBpm = t.bpm ? `${Number(t.bpm).toFixed(0)} BPM` : t.sync_status === "analyzing" ? "百科读取中…" : "—";
    $("ctOrigBpm").textContent = origBpm;
    const rate = t.stretch_rate ? Number(t.stretch_rate) : 1.0;
    const mult = t.stretch_mult && t.stretch_mult > 1 ? ` · ×${t.stretch_mult}` : "";
    $("ctRate").textContent = `${rate.toFixed(3)}×${mult}`;
    $("ctStatus").textContent = STATUS_LABEL[t.sync_status] || "待同步";

    $("counterCur").textContent = String(idx + 1);
    $("counterTotal").textContent = String(total);
  }

  /* ============ View 2: Persistent Diagonal Playlist Selector ============ */
  function renderSelectBgField(pls) {
    const field = $("selectBgField");
    const sig = pls.map((p) => `${p.type}:${p.id}:${p.name}`).join("|") || "__empty__";
    if (sig === app.selectBgSig) return;
    app.selectBgSig = sig;
    field.innerHTML = "";
    const pool = pls.length ? pls : [{ name: "RunTempo Archive" }, { name: "Night Run" }, { name: "Cadence 180" }];
    const frag = document.createDocumentFragment();
    for (let row = 0; row < 4; row++) {
      const rEl = document.createElement("div");
      rEl.className = "sbf-row";
      for (let col = 0; col < 18; col++) {
        const p = pool[(row * 5 + col) % pool.length];
        const sp = document.createElement("div");
        sp.className = "sbf-spine";
        sp.style.setProperty("--c", ARCHIVE_PALETTE[(row * 5 + col) % ARCHIVE_PALETTE.length]);
        sp.textContent = p.name || "";
        rEl.appendChild(sp);
      }
      frag.appendChild(rEl);
    }
    field.appendChild(frag);
  }

  function renderSelector() {
    const pls = allMergedPlaylists();
    renderSelectBgField(pls);
    const itemsEl = $("rulerItems");

    if (!pls.length) {
      app.rulerPool.clear();
      app.rulerListSig = "__empty__";
      itemsEl.innerHTML = "";
      $("selectSaveLocalBtn").classList.add("hidden");
      $("selectRenameBtn").classList.add("hidden");
      $("selectDeleteBtn").classList.add("hidden");
      const empty = document.createElement("div");
      empty.className = "ruler-content";
      empty.style.transform = "translate(120px, -20px)";
      empty.innerHTML = `<div class="ruler-title" style="color:var(--ink-2)">暂无该分类歌单</div><div class="ruler-sub">可先扫码登录网易云或点击右上角「+ 新建歌单」</div>`;
      itemsEl.appendChild(empty);
      return;
    }

    const focusIdx = Math.max(0, Math.min(pls.length - 1, app.selectorFocusIndex));
    app.selectorFocusIndex = focusIdx;

    const listSig = pls.map((p) => `${p.type}:${p.id}`).join("|");
    if (listSig !== app.rulerListSig) {
      app.rulerListSig = listSig;
      app.rulerPool.clear();
      itemsEl.innerHTML = "";
    }

    const activeKeys = new Set();
    const frag = document.createDocumentFragment();
    pls.forEach((p, idx) => {
      const rel = idx - focusIdx;
      if (Math.abs(rel) > RULER_HALF_WINDOW) return;
      const key = `${p.type}:${p.id}`;
      activeKeys.add(key);

      let entry = app.rulerPool.get(key);
      if (!entry) {
        const el = document.createElement("div");
        el.className = "ruler-item";
        el.dataset.key = key;

        const tick = document.createElement("div");
        tick.className = "ruler-tick";
        const num = document.createElement("span");
        num.className = "ruler-num";
        tick.appendChild(num);

        const content = document.createElement("div");
        content.className = "ruler-content";
        const kicker = document.createElement("div");
        kicker.className = "ruler-kicker";
        const title = document.createElement("div");
        title.className = "ruler-title";
        const sub = document.createElement("div");
        sub.className = "ruler-sub";
        content.append(kicker, title, sub);

        el.append(tick, content);
        entry = { el, num, kicker, title, sub, idx };
        app.rulerPool.set(key, entry);
        frag.appendChild(el);
      }

      entry.idx = idx;
      entry.el.dataset.idx = String(idx);
      const y = rel * 108;
      const x = -rel * 27;
      entry.el.style.transform = `translate3d(${x}px, ${y}px, 0)`;
      entry.el.style.opacity = String(Math.max(0.14, 1 - Math.abs(rel) * 0.24));
      entry.el.classList.toggle("focused", idx === focusIdx);

      const numTxt = String(idx + 1).padStart(3, "0");
      if (entry.num.textContent !== numTxt) entry.num.textContent = numTxt;
      const kickTxt = `${p.type === "netease" ? "NETEASE" : "LOCAL"} / PL ${numTxt}`;
      if (entry.kicker.textContent !== kickTxt) entry.kicker.textContent = kickTxt;
      if (entry.title.textContent !== p.name) entry.title.textContent = p.name;
      const subTxt = `${p.count} 首 · ${p.creator}`;
      if (entry.sub.textContent !== subTxt) entry.sub.textContent = subTxt;
    });

    for (const [key, entry] of app.rulerPool.entries()) {
      if (!activeKeys.has(key)) {
        entry.el.remove();
        app.rulerPool.delete(key);
      }
    }

    if (frag.childNodes.length) {
      itemsEl.appendChild(frag);
    }

    const active = pls[focusIdx];
    const isNe = active.type === "netease";
    $("selectSaveLocalBtn").classList.toggle("hidden", !isNe);
    $("selectRenameBtn").classList.toggle("hidden", isNe);
    $("selectDeleteBtn").classList.toggle("hidden", isNe);
  }

  function confirmSelectPlaylist(p) {
    if (!p || !app.backend) return;
    if (p.type === "netease") {
      setPlaylistLoading(true);
      showToast("info", `正在载入网易云歌单「${p.name}」…`);
      app.backend.loadNetEasePlaylist(String(p.id));
    } else {
      setPlaylistLoading(false);
      app.backend.selectLocalPlaylist(Number(p.id));
    }
    setView("wall");
  }

  /* ============ View 3: 3D Draggable CD Jewel Case & Inspector ============ */
  function updateDetailTelemetry(t) {
    if (!t) return;
    $("telTargetBpm").textContent = `${app.state.target_bpm} BPM`;
    $("telMult").textContent = `×${t.stretch_mult || 1}`;
    const rate = t.stretch_rate ? Number(t.stretch_rate) : 1.0;
    const pct = t.stretch_pct ? Number(t.stretch_pct) : 0.0;
    const sign = pct > 0 ? "+" : "";
    $("telRate").textContent = `${rate.toFixed(3)}× (${sign}${pct.toFixed(1)}%)`;
    $("telPitchStatus").textContent = `${app.state.pitch_comp ? "保调开启" : "保调关闭"} · ${STATUS_LABEL[t.sync_status] || "待同步"}`;
    $("jcBackMeta").textContent = `BPM ${t.bpm ? Math.round(t.bpm) : "—"} · PITCH COMP ${app.state.pitch_comp ? "ON" : "OFF"}`;
  }

  function renderDetail(forceFormReset = false) {
    const t = focusedTrack() || app.state.current_track;
    const disc = $("detailDisc");
    const isPlayingThis = !!(t && app.state.playing && app.state.current_track && t.path === app.state.current_track.path);
    disc.classList.toggle("spinning", isPlayingThis);

    if (!t) {
      app.detailEditTrackId = null;
      $("detailTitle").textContent = "未选择曲目";
      $("detailArtist").textContent = "请先从唱片墙或目录选择一首歌";
      $("detailBigBpm").innerHTML = `— <span class="unit">BPM</span>`;
      return;
    }

    const isLocalDb = t.id != null;
    setImgWithFallback($("detailDiscImg"), $("detailDiscFallback"), optimizeCover(t.cover_url, 600));
    $("jcSpineText").textContent = t.title || "RunTempo";
    $("jcBackTitle").textContent = t.title || "—";

    $("detailBigBpm").innerHTML = `${t.bpm ? Number(t.bpm).toFixed(0) : "—"} <span class="unit">BPM</span>`;
    $("detailIdLabel").textContent = t.source_id === "netease" ? `NETEASE · ID ${t.remote_id || ""}` : `LOCAL · ID ${t.id || "—"}`;
    $("detailSourcePill").textContent = t.source_id === "netease" ? "NETEASE" : "LOCAL";
    $("detailTitle").textContent = t.title || "未命名曲目";
    $("detailArtist").textContent = t.artist || "未知歌手";
    $("detailAlbum").textContent = t.album || "—";
    $("detailDuration").textContent = fmtTimeSec(t.duration);
    $("detailOrigBpm").textContent = t.bpm ? `${Number(t.bpm).toFixed(1)} BPM` : t.sync_status === "analyzing" ? "百科读取中…" : "未获取";

    updateDetailTelemetry(t);

    $("detailAddLocalBtn").textContent = isLocalDb ? "编辑曲目信息" : "+ 加入本地歌单";
    $("detailDoubleBpmBtn").disabled = !isLocalDb || !t.bpm;
    $("detailHalfBpmBtn").disabled = !isLocalDb || !t.bpm;

    // Tab 3 edit form — preserve user's unsaved typing on background updates (Bug A)
    $("detailEditLocalForm").classList.toggle("hidden", !isLocalDb);
    $("detailEditNeteaseNotice").classList.toggle("hidden", isLocalDb);
    if (isLocalDb) {
      const titleInput = $("editTitleInput");
      const artistInput = $("editArtistInput");
      const bpmInput = $("editBpmInput");
      const activeEl = document.activeElement;
      const userEditing = activeEl === titleInput || activeEl === artistInput || activeEl === bpmInput;
      if (forceFormReset || (app.detailEditTrackId !== t.id && !userEditing)) {
        app.detailEditTrackId = t.id;
        titleInput.value = t.title || "";
        artistInput.value = t.artist || "";
        bpmInput.value = t.bpm ? String(t.bpm) : "";
      }
    } else {
      app.detailEditTrackId = null;
    }
  }

  function syncTabIndicator() {
    const active = document.querySelector(".ptab.active");
    const ind = $("ptabIndicator");
    if (!active || !ind || active.offsetWidth === 0) return;
    ind.style.width = `${active.offsetWidth}px`;
    ind.style.transform = `translateX(${active.offsetLeft - 24}px)`;
  }

  function setupJewelDrag() {
    const scene = $("jewelScene");
    const box = $("jewelCase");
    let dragging = false;
    let startX = 0;
    let startY = 0;
    let rafId = 0;

    const flushRot = () => {
      rafId = 0;
      box.style.transform = `rotateX(${app.rotX}deg) rotateY(${app.rotY}deg)`;
    };

    scene.addEventListener("pointerdown", (e) => {
      dragging = true;
      startX = e.clientX;
      startY = e.clientY;
      box.classList.remove("resetting");
      scene.setPointerCapture(e.pointerId);
    });

    scene.addEventListener("pointermove", (e) => {
      if (!dragging) return;
      const dx = e.clientX - startX;
      const dy = e.clientY - startY;
      startX = e.clientX;
      startY = e.clientY;
      app.rotY = Math.max(-45, Math.min(45, app.rotY + dx * 0.35));
      app.rotX = Math.max(-35, Math.min(35, app.rotX - dy * 0.35));
      if (!rafId) rafId = requestAnimationFrame(flushRot);
    });

    const endDrag = () => { dragging = false; };
    scene.addEventListener("pointerup", endDrag);
    scene.addEventListener("pointercancel", endDrag);

    scene.addEventListener("dblclick", () => {
      app.rotX = 4;
      app.rotY = 16;
      box.classList.add("resetting");
      box.style.transform = `rotateX(${app.rotX}deg) rotateY(${app.rotY}deg)`;
    });
  }

  /* ============ View 4: In-Place Diff Track Directory ============ */
  function buildListSwitchIfNeeded() {
    const allPls = [
      ...(app.playlists.netease || []).map((p) => ({ type: "netease", id: String(p.id), name: p.name, count: p.track_count || 0 })),
      ...(app.playlists.local || []).map((p) => ({ type: "local", id: p.id, name: p.name, count: p.song_count || 0 })),
    ];
    const sig = allPls
      .map((p) => {
        const isAct = p.type === app.tracksPayload.playlist_type && String(p.id) === String(app.tracksPayload.playlist_id);
        return `${p.type}:${p.id}:${p.name}:${p.count}:${isAct ? 1 : 0}`;
      })
      .join("|");
    if (sig === app.listSwitchSig) return;
    app.listSwitchSig = sig;

    const swList = $("lsSwitchList");
    swList.innerHTML = "";
    const frag = document.createDocumentFragment();
    allPls.forEach((p) => {
      const btn = document.createElement("button");
      btn.type = "button";
      const isAct = p.type === app.tracksPayload.playlist_type && String(p.id) === String(app.tracksPayload.playlist_id);
      btn.className = "ls-sw-item" + (isAct ? " active" : "");
      btn.innerHTML = `<span>${p.type === "netease" ? "◈ " : ""}${escapeHtml(p.name)}</span><small>${p.count}</small>`;
      btn.addEventListener("click", () => confirmSelectPlaylist(p));
      frag.appendChild(btn);
    });
    swList.appendChild(frag);
  }

  function updateListRowMeta(entry, t, playingPath) {
    entry.track = t;
    entry.row.classList.toggle("is-playing", !!playingPath && t.path === playingPath);
    const sig = trackListMetaSig(t);
    if (entry.sig === sig) return;
    entry.sig = sig;

    const bpmText = t.bpm ? Number(t.bpm).toFixed(1) : t.sync_status === "analyzing" ? "读取中" : "—";
    if (entry.bpmSpan.textContent !== bpmText) entry.bpmSpan.textContent = bpmText;
    entry.pulseDot.classList.toggle("hidden", t.sync_status !== "analyzing");

    const rate = t.stretch_rate ? Number(t.stretch_rate).toFixed(3) : "1.000";
    const pct = t.stretch_pct ? Number(t.stretch_pct) : 0;
    const multTag = t.stretch_mult > 1 ? `<small>×${t.stretch_mult}</small>` : "";
    entry.rateEl.innerHTML = `${rate}× (${pct >= 0 ? "+" : ""}${pct.toFixed(1)}%)${multTag}`;

    const statusCls = t.sync_status || "pending";
    entry.badgeEl.className = `status-badge ${statusCls}`;
    entry.badgeEl.textContent = STATUS_LABEL[statusCls] || "待同步";

    if (entry.titleEl && entry.titleEl.textContent !== (t.title || "未命名")) {
      entry.titleEl.textContent = t.title || "未命名";
      entry.titleEl.title = t.title || "";
    }
    if (entry.artistEl && entry.artistEl.textContent !== (t.artist || "—")) {
      entry.artistEl.textContent = t.artist || "—";
    }
  }

  function renderList() {
    const isNe = app.tracksPayload.playlist_type === "netease";
    $("lsKicker").textContent = isNe ? "NETEASE / PLAYLIST RECORD" : "LOCAL / PLAYLIST RECORD";
    $("lsIdTag").textContent = isNe ? `NETEASE ID / ${app.tracksPayload.playlist_id}` : `LOCAL ID / ${app.tracksPayload.playlist_id}`;
    $("lsTitle").textContent = app.tracksPayload.playlist_name || "未命名歌单";
    $("lmTitle").textContent = app.tracksPayload.playlist_name || "未命名歌单";

    const rawTracks = currentTrackList();
    $("lsMeta").textContent = `${rawTracks.length} TRACKS / 曲目`;
    $("lmCount").textContent = String(rawTracks.length);

    $("lsActionsLocal").classList.toggle("hidden", isNe);
    $("lsActionsNetease").classList.toggle("hidden", !isNe);

    let coverUrl = "";
    if (isNe) {
      const match = (app.playlists.netease || []).find((p) => String(p.id) === String(app.tracksPayload.playlist_id));
      if (match && match.cover_url) coverUrl = match.cover_url;
    }
    if (!coverUrl) {
      const withCov = rawTracks.find((t) => t.cover_url);
      if (withCov) coverUrl = withCov.cover_url;
    }
    setImgWithFallback($("lsCoverImg"), $("lsCoverFallback"), optimizeCover(coverUrl, 400));

    buildListSwitchIfNeeded();

    // Filter & sort rows
    const kw = app.listKeyword.trim().toLowerCase();
    let rows = rawTracks.map((t, origIdx) => ({ t, origIdx }));
    if (kw) {
      rows = rows.filter(({ t }) =>
        `${t.title || ""} ${t.artist || ""} ${t.album || ""}`.toLowerCase().includes(kw)
      );
    }
    if (app.listStatusFilter !== "all") {
      rows = rows.filter(({ t }) => t.sync_status === app.listStatusFilter);
    }
    if (app.listSort === "bpm_asc") {
      rows.sort((a, b) => (a.t.bpm || 999) - (b.t.bpm || 999));
    } else if (app.listSort === "bpm_desc") {
      rows.sort((a, b) => (b.t.bpm || -1) - (a.t.bpm || -1));
    } else if (app.listSort === "stretch_desc") {
      rows.sort((a, b) => Math.abs(b.t.stretch_pct || 0) - Math.abs(a.t.stretch_pct || 0));
    }

    const tbody = $("listTableBody");
    const playingPath = app.state.current_track ? String(app.state.current_track.path || "") : "";

    if (!rows.length) {
      app.listRowMap.clear();
      app.listOrderSig = "__empty__";
      tbody.innerHTML = `<div class="list-empty-msg">没有匹配的曲目</div>`;
      return;
    }

    const orderSig = rows.map(({ t }) => t.path || "").join("\n");
    if (orderSig === app.listOrderSig && app.listRowMap.size === rows.length) {
      // Fast in-place patch — ZERO DOM rebuild, ZERO thumbnail reload, ZERO scroll jump
      rows.forEach(({ t, origIdx }) => {
        const entry = app.listRowMap.get(String(t.path || ""));
        if (entry) {
          entry.origIdx = origIdx;
          entry.row.dataset.origIdx = String(origIdx);
          updateListRowMeta(entry, t, playingPath);
        }
      });
      return;
    }

    // Full build once when order/filter/playlist changes
    app.perf.listFullRebuildCount += 1;
    app.listOrderSig = orderSig;
    app.listRowMap.clear();
    const prevScroll = tbody.scrollTop;
    tbody.innerHTML = "";

    const frag = document.createDocumentFragment();
    rows.forEach(({ t, origIdx }) => {
      const path = String(t.path || "");
      const row = document.createElement("div");
      row.className = "lm-row" + (playingPath && path === playingPath ? " is-playing" : "");
      row.dataset.path = path;
      row.dataset.origIdx = String(origIdx);

      const covHtml = t.cover_url
        ? `<img class="row-cov" src="${escapeHtml(optimizeCover(t.cover_url, 100))}" alt="" loading="lazy" onerror="this.outerHTML='<div class=&quot;row-cov&quot;>♪</div>'" />`
        : `<div class="row-cov">♪</div>`;

      const isLocalDb = t.id != null;
      const bpmText = t.bpm ? Number(t.bpm).toFixed(1) : t.sync_status === "analyzing" ? "读取中" : "—";
      const rate = t.stretch_rate ? Number(t.stretch_rate).toFixed(3) : "1.000";
      const pct = t.stretch_pct ? Number(t.stretch_pct) : 0;
      const multTag = t.stretch_mult > 1 ? `<small>×${t.stretch_mult}</small>` : "";
      const statusCls = t.sync_status || "pending";
      const statusText = STATUS_LABEL[statusCls] || "待同步";

      row.innerHTML = `
        ${covHtml}
        <div class="row-title" title="${escapeHtml(t.title || "")}">${escapeHtml(t.title || "未命名")}</div>
        <div class="row-artist">${escapeHtml(t.artist || "—")}</div>
        <div class="row-bpm" title="${isLocalDb ? "双击修改 BPM" : "网易云官方百科 BPM"}"><span class="pulse-dot${t.sync_status === "analyzing" ? "" : " hidden"}"></span><span class="js-bpm-val${isLocalDb ? " row-bpm-edit" : ""}">${bpmText}</span></div>
        <div class="row-rate">${rate}× (${pct >= 0 ? "+" : ""}${pct.toFixed(1)}%)${multTag}</div>
        <div><span class="status-badge ${statusCls}">${statusText}</span></div>
        <div class="row-dur">${fmtTimeSec(t.duration)}</div>
        <div class="row-actions">
          <button class="mini-btn js-play" type="button" title="播放">▶</button>
          ${isLocalDb ? `<button class="mini-btn js-x2" type="button" title="×2">×2</button><button class="mini-btn js-d2" type="button" title="÷2">÷2</button>` : ""}
          <button class="mini-btn js-det" type="button" title="详情">详情</button>
          ${isLocalDb ? `<button class="mini-btn del js-del" type="button" title="删除">✕</button>` : ""}
        </div>
      `;

      app.listRowMap.set(path, {
        row,
        titleEl: row.querySelector(".row-title"),
        artistEl: row.querySelector(".row-artist"),
        pulseDot: row.querySelector(".pulse-dot"),
        bpmSpan: row.querySelector(".js-bpm-val"),
        rateEl: row.querySelector(".row-rate"),
        badgeEl: row.querySelector(".status-badge"),
        sig: trackListMetaSig(t),
        origIdx,
        track: t,
      });

      frag.appendChild(row);
    });
    tbody.appendChild(frag);
    tbody.scrollTop = prevScroll;
  }

  /* ============ Shared DSP Controls (Mounted in Detail Tab & Popover) ============ */
  function createDspPanel(mountId) {
    const tpl = $("dspTemplate");
    const node = tpl.content.cloneNode(true);
    const root = node.querySelector(".dsp-panel");

    const bpmSlider = root.querySelector(".js-dsp-bpm-slider");
    const maxSlider = root.querySelector(".js-dsp-max-slider");
    const syncChk = root.querySelector(".js-dsp-sync-lock");
    const pitchChk = root.querySelector(".js-dsp-pitch-comp");
    const octChk = root.querySelector(".js-dsp-smart-octave");
    const clampChk = root.querySelector(".js-dsp-clamp");
    const presetInput = root.querySelector(".js-dsp-preset-input");

    const beginDrag = () => { app.draggingDspSlider = true; };
    const endDrag = () => { app.draggingDspSlider = false; };
    bpmSlider.addEventListener("pointerdown", beginDrag);
    bpmSlider.addEventListener("pointerup", endDrag);
    bpmSlider.addEventListener("pointercancel", endDrag);
    maxSlider.addEventListener("pointerdown", beginDrag);
    maxSlider.addEventListener("pointerup", endDrag);
    maxSlider.addEventListener("pointercancel", endDrag);

    bpmSlider.addEventListener("input", () => {
      root.querySelector(".js-dsp-bpm-val").textContent = `${bpmSlider.value} BPM`;
    });
    bpmSlider.addEventListener("change", () => {
      app.draggingDspSlider = false;
      app.backend && app.backend.setTargetBpm(Number(bpmSlider.value));
    });
    maxSlider.addEventListener("input", () => {
      root.querySelector(".js-dsp-max-val").textContent = `±${maxSlider.value}%`;
    });
    maxSlider.addEventListener("change", () => {
      app.draggingDspSlider = false;
      app.backend && app.backend.setMaxStretch(Number(maxSlider.value));
    });
    syncChk.addEventListener("change", () => app.backend && app.backend.setSyncLock(syncChk.checked));
    pitchChk.addEventListener("change", () => app.backend && app.backend.setPitchComp(pitchChk.checked));
    octChk.addEventListener("change", () => app.backend && app.backend.setSmartOctave(octChk.checked));
    clampChk.addEventListener("change", () => app.backend && app.backend.setClampOverLimit(clampChk.checked));

    root.querySelector(".js-dsp-preset-add-btn").addEventListener("click", () => {
      const val = parseInt(presetInput.value, 10);
      if (!isNaN(val) && app.backend) {
        app.backend.addPreset(val);
        presetInput.value = "";
      }
    });
    root.querySelector(".js-dsp-nudge-down").addEventListener("click", () => app.backend && app.backend.nudgeSpeed(-5.0));
    root.querySelector(".js-dsp-nudge-reset").addEventListener("click", () => app.backend && app.backend.resetSpeedNudge());
    root.querySelector(".js-dsp-nudge-up").addEventListener("click", () => app.backend && app.backend.nudgeSpeed(5.0));

    // Delegated preset chip clicks
    root.querySelector(".js-dsp-presets").addEventListener("click", (ev) => {
      const btn = ev.target.closest("button[data-preset]");
      if (!btn || !app.backend) return;
      const val = Number(btn.dataset.preset);
      if (btn.classList.contains("chip-del")) {
        app.backend.deletePreset(val);
      } else {
        app.backend.setTargetBpm(val);
      }
    });

    // Metronome controls inside DSP template
    const metroEnabledChk = root.querySelector(".js-metro-enabled");
    const metroFollowChk = root.querySelector(".js-metro-follow");
    const metroVolSlider = root.querySelector(".js-metro-vol-slider");
    const metroVolVal = root.querySelector(".js-metro-vol-val");

    metroEnabledChk.addEventListener("change", () => {
      if (!app.metronome) return;
      const on = app.metronome.setEnabled(metroEnabledChk.checked);
      if (on) {
        showToast("info", `节拍器已开启 · ${app.metronome.bpm} BPM`);
      }
    });
    metroFollowChk.addEventListener("change", () => {
      app.metronome && app.metronome.setFollowPlayback(metroFollowChk.checked);
    });
    root.querySelector(".js-metro-sound-group").addEventListener("click", (ev) => {
      const btn = ev.target.closest("button.js-metro-sound");
      if (!btn || !app.metronome) return;
      app.metronome.setSound(btn.dataset.sound);
    });
    root.querySelector(".js-metro-accent-group").addEventListener("click", (ev) => {
      const btn = ev.target.closest("button.js-metro-accent");
      if (!btn || !app.metronome) return;
      app.metronome.setAccent(Number(btn.dataset.accent));
    });
    const beginMetroDrag = () => { app.draggingMetroVol = true; };
    const endMetroDrag = () => { app.draggingMetroVol = false; };
    metroVolSlider.addEventListener("pointerdown", beginMetroDrag);
    metroVolSlider.addEventListener("pointerup", endMetroDrag);
    metroVolSlider.addEventListener("pointercancel", endMetroDrag);
    metroVolSlider.addEventListener("input", () => {
      metroVolVal.textContent = `${metroVolSlider.value}%`;
      app.metronome && app.metronome.setVolume(Number(metroVolSlider.value));
    });
    metroVolSlider.addEventListener("change", () => {
      app.draggingMetroVol = false;
      app.metronome && app.metronome.setVolume(Number(metroVolSlider.value));
    });

    $(mountId).appendChild(node);
    app.dspMounts.push(root);
  }

  function syncAllMetronomeUi() {
    if (!app.metronome) return;
    const cfg = app.metronome.getConfig();
    const dockBtn = $("btnMetronome");
    if (dockBtn) {
      dockBtn.classList.toggle("active", !!cfg.enabled);
      dockBtn.classList.toggle("is-waiting", !!cfg.enabled && !cfg.running);
    }
    const pipCount = cfg.accent > 0 ? cfg.accent : 2;
    app.dspMounts.forEach((root) => {
      root.querySelector(".js-metro-enabled").checked = !!cfg.enabled;
      root.querySelector(".js-metro-follow").checked = !!cfg.followPlayback;
      root.querySelector(".js-metro-bpm-tag").textContent = `${cfg.bpm} BPM${cfg.enabled && !cfg.running ? " · 等待播放" : ""}`;
      if (!app.draggingMetroVol) {
        root.querySelector(".js-metro-vol-slider").value = String(cfg.volume);
        root.querySelector(".js-metro-vol-val").textContent = `${cfg.volume}%`;
      }
      root.querySelectorAll(".js-metro-sound").forEach((b) => {
        b.classList.toggle("active", b.dataset.sound === cfg.sound);
      });
      root.querySelectorAll(".js-metro-accent").forEach((b) => {
        b.classList.toggle("active", Number(b.dataset.accent) === Number(cfg.accent));
      });
      root.querySelectorAll(".js-metro-pips .metro-pip").forEach((pip, idx) => {
        pip.classList.toggle("hidden", idx >= pipCount);
      });
    });
  }

  function handleMetronomeBeat(beatInBar, isAccent) {
    if (app.beatPulseTimer) {
      clearTimeout(app.beatPulseTimer);
      app.beatPulseTimer = 0;
    }
    const led = $("dockMetroLed");
    if (led) {
      led.classList.toggle("accent", !!isAccent);
      led.classList.add("pulse");
    }
    const shdRing = $("btnShdRing");
    if (shdRing && app.view === "wall") {
      shdRing.classList.add("beat-hit");
    }
    const pipIdx = app.metronome && app.metronome.accent > 0 ? beatInBar : beatInBar % 2;
    app.dspMounts.forEach((root) => {
      root.querySelectorAll(".js-metro-pips .metro-pip").forEach((pip, i) => {
        const hit = i === pipIdx;
        pip.classList.toggle("lit", hit);
        pip.classList.toggle("accent", hit && !!isAccent);
      });
    });
    app.beatPulseTimer = setTimeout(() => {
      app.beatPulseTimer = 0;
      if (led) led.classList.remove("pulse", "accent");
      if (shdRing) shdRing.classList.remove("beat-hit");
      app.dspMounts.forEach((root) => {
        root.querySelectorAll(".js-metro-pips .metro-pip").forEach((pip) => {
          pip.classList.remove("lit", "accent");
        });
      });
    }, 95);
  }

  function toggleMetronomeWithToast() {
    if (!app.metronome) return false;
    const on = app.metronome.toggle();
    showToast("info", on ? `节拍器已开启 · ${app.metronome.bpm} BPM` : "节拍器已关闭");
    return on;
  }

  function syncAllDspPanels(forceRebuildPresets = false) {
    const s = app.state;
    const presetSig = `${s.target_bpm}|${JSON.stringify(s.presets || [])}`;
    const rebuildPresets = forceRebuildPresets || presetSig !== app.prevStateSnap.presetSig;
    if (rebuildPresets) {
      app.prevStateSnap.presetSig = presetSig;
      app.perf.dspPresetBuildCount += 1;
    }

    app.dspMounts.forEach((root) => {
      if (!app.draggingDspSlider) {
        root.querySelector(".js-dsp-bpm-val").textContent = `${s.target_bpm} BPM`;
        root.querySelector(".js-dsp-bpm-slider").value = String(s.target_bpm);
        root.querySelector(".js-dsp-max-val").textContent = `±${s.max_stretch}%`;
        root.querySelector(".js-dsp-max-slider").value = String(s.max_stretch);
      }
      root.querySelector(".js-dsp-sync-lock").checked = !!s.sync_lock;
      root.querySelector(".js-dsp-pitch-comp").checked = !!s.pitch_comp;
      root.querySelector(".js-dsp-smart-octave").checked = !!s.smart_octave;
      root.querySelector(".js-dsp-clamp").checked = !!s.clamp_over_limit;
      const off = Number(s.manual_offset_pct || 0);
      root.querySelector(".js-dsp-nudge-val").textContent = `${off > 0 ? "+" : ""}${off.toFixed(1)}%`;

      if (rebuildPresets) {
        const pBox = root.querySelector(".js-dsp-presets");
        pBox.innerHTML = "";
        const frag = document.createDocumentFragment();
        (s.presets || []).forEach((bpm) => {
          const chip = document.createElement("span");
          chip.className = "preset-chip" + (Number(bpm) === Number(s.target_bpm) ? " active" : "");
          const b = document.createElement("button");
          b.type = "button";
          b.dataset.preset = String(bpm);
          b.textContent = `${bpm}`;
          const d = document.createElement("button");
          d.type = "button";
          d.dataset.preset = String(bpm);
          d.className = "chip-del";
          d.textContent = "✕";
          chip.append(b, d);
          frag.appendChild(chip);
        });
        pBox.appendChild(frag);
      }
    });
  }

  /* ============ rAF-Coalesced Fast & Diffed State Updates ============ */
  function scheduleStateUpdate() {
    if (app.pendingStateRaf) return;
    app.pendingStateRaf = requestAnimationFrame(flushStateUpdate);
  }

  function flushStateUpdate() {
    app.pendingStateRaf = 0;
    const s = app.state;
    const prev = app.prevStateSnap;
    const cur = s.current_track;

    // 1. Fast path: GPU-only progress bar & formatted MM:SS check
    if (!app.seeking) {
      const ratio = s.duration_ms > 0 ? Math.max(0, Math.min(1, s.position_ms / s.duration_ms)) : 0;
      $("dockSeekFill").style.transform = `scaleX(${ratio})`;
      if (app.seekHovered) {
        $("dockSeekThumb").style.left = `${ratio * 100}%`;
      }
      const curStr = fmtTimeMs(s.position_ms);
      if (curStr !== prev.curTimeStr) {
        prev.curTimeStr = curStr;
        $("dockCurTime").textContent = curStr;
      }
    }

    const durStr = fmtTimeMs(s.duration_ms);
    if (durStr !== prev.durTimeStr) {
      prev.durTimeStr = durStr;
      $("dockDurTime").textContent = durStr;
    }

    // 2. Diffed play state
    const isPlaying = !!s.playing;
    if (isPlaying !== prev.playing) {
      prev.playing = isPlaying;
      $("icoPlay").classList.toggle("hidden", isPlaying);
      $("icoPause").classList.toggle("hidden", !isPlaying);
      if (app.metronome) app.metronome.setMusicPlaying(isPlaying);
      if (app.view === "detail") {
        const ft = focusedTrack();
        $("detailDisc").classList.toggle("spinning", !!(cur && ft && cur.path === ft.path && isPlaying));
      }
    }

    // 3. Diffed volume & mode
    if (!app.draggingVolume && s.volume !== prev.volume) {
      prev.volume = s.volume;
      $("volSlider").value = String(s.volume);
      $("volPct").textContent = `${s.volume}%`;
    }
    if (s.play_mode !== prev.playMode) {
      prev.playMode = s.play_mode;
      $("playModeLabel").textContent = MODE_LABEL[s.play_mode] || "循环";
    }

    // 4. Diffed session indicator
    const loggedIn = !!(app.account && app.account.logged_in);
    if (loggedIn !== prev.loggedIn) {
      prev.loggedIn = loggedIn;
      $("dmsSessionLabel").textContent = loggedIn ? "SHD LINK · NETEASE" : "SHD LINK · LOCAL ARCHIVE";
    }

    // 5. Diffed current track (no DOM rebuilds, deduped cover src!)
    const trackSig = cur
      ? `${cur.path || ""}|${cur.title || ""}|${cur.artist || ""}|${cur.cover_url || ""}|${cur.bpm ?? ""}|${cur.stretch_mult ?? ""}`
      : "__none__";
    if (trackSig !== prev.trackSig) {
      prev.trackSig = trackSig;
      if (cur) {
        $("dockTitle").textContent = cur.title || "未命名";
        $("dockArtist").textContent = cur.artist || "未知歌手";
        setImgWithFallback($("dockCoverImg"), $("dockCoverFallback"), optimizeCover(cur.cover_url, 140));
        const chip = $("dockBpmChip");
        if (cur.bpm) {
          const multStr = cur.stretch_mult > 1 ? ` · ×${cur.stretch_mult}` : "";
          chip.textContent = `${Math.round(cur.bpm)}→${s.target_bpm}${multStr}`;
          chip.classList.remove("hidden");
        } else {
          chip.classList.add("hidden");
        }
      } else {
        $("dockTitle").textContent = "未播放音轨";
        $("dockArtist").textContent = "从唱片墙或目录选择曲目";
        setImgWithFallback($("dockCoverImg"), $("dockCoverFallback"), "");
        $("dockBpmChip").classList.add("hidden");
      }

      const newPath = cur ? String(cur.path || "") : "";
      if (newPath !== app.lastPlayingPath) {
        app.lastPlayingPath = newPath;
        for (const [, entry] of app.listRowMap.entries()) {
          entry.row.classList.toggle("is-playing", !!newPath && entry.row.dataset.path === newPath);
        }
        const tracks = currentTrackList();
        for (const [idx, entry] of app.wallPool.entries()) {
          const t = tracks[idx];
          entry.slot.classList.toggle("is-playing", !!(t && newPath && String(t.path || "") === newPath));
        }
      }

      if (app.view === "detail") {
        const ft = focusedTrack();
        $("detailDisc").classList.toggle("spinning", !!(cur && ft && cur.path === ft.path && isPlaying));
      }
    }

    // 6. Diffed DSP signature (prevents rebuilding presets 15x/s!)
    const dspSig = `${s.target_bpm}|${Number(s.live_rate || 1).toFixed(3)}|${s.sync_lock ? 1 : 0}|${s.pitch_comp ? 1 : 0}|${s.smart_octave ? 1 : 0}|${s.max_stretch}|${s.clamp_over_limit ? 1 : 0}|${Number(s.manual_offset_pct || 0).toFixed(1)}|${JSON.stringify(s.presets || [])}`;
    if (dspSig !== prev.dspSig) {
      prev.dspSig = dspSig;
      $("dockTargetBpm").textContent = String(s.target_bpm);
      const ringBpm = $("shdRingBpm");
      const ringArc = $("shdRingArc");
      if (ringBpm) ringBpm.textContent = String(s.target_bpm);
      if (ringArc) {
        const pct = Math.max(0.12, Math.min(1, (Number(s.target_bpm) - 120) / 100));
        ringArc.style.strokeDashoffset = String((238.76 * (1 - pct)).toFixed(1));
      }
      const liveRate = Number(s.live_rate || 1.0);
      $("dmsCadenceLabel").textContent = `${s.sync_lock ? "CADENCE LOCK" : "FREE TEMPO"} · ${s.target_bpm} BPM · ${liveRate.toFixed(3)}×`;
      if (cur && cur.bpm) {
        const multStr = cur.stretch_mult > 1 ? ` · ×${cur.stretch_mult}` : "";
        $("dockBpmChip").textContent = `${Math.round(cur.bpm)}→${s.target_bpm}${multStr}`;
      }
      if (app.view === "detail") {
        updateDetailTelemetry(focusedTrack() || cur);
      }
      if (app.metronome) {
        const effBpm = Math.max(
          40,
          Math.min(260, Math.round(Number(s.target_bpm) * (1 + Number(s.manual_offset_pct || 0) / 100)))
        );
        app.metronome.setBpm(effBpm);
      }
      syncAllDspPanels(false);
    }
  }

  function updateAccountUi() {
    const acc = app.account || { logged_in: false };
    const btn = $("btnAccount");
    btn.classList.toggle("logged-in", !!acc.logged_in);
    if (acc.logged_in) {
      $("accLabel").textContent = acc.nickname || "网易云用户";
      $("accDot").classList.add("hidden");
      setImgWithFallback($("accAvatar"), null, optimizeCover(acc.avatar_url, 80));
      $("accVip").classList.toggle("hidden", !(acc.vip_type > 0));
      $("apName").textContent = acc.nickname || "网易云用户";
      $("apSub").textContent = `UID ${acc.uid || "—"} ${acc.vip_type > 0 ? "· VIP 会员" : ""}`;
      if (acc.avatar_url) $("apAvatar").src = optimizeCover(acc.avatar_url, 160);
    } else {
      $("accLabel").textContent = "网易云登录";
      $("accDot").classList.remove("hidden");
      setImgWithFallback($("accAvatar"), null, "");
      $("accVip").classList.add("hidden");
    }
    app.prevStateSnap.loggedIn = !!acc.logged_in;
    $("dmsSessionLabel").textContent = acc.logged_in ? "SHD LINK · NETEASE" : "SHD LINK · LOCAL ARCHIVE";
  }

  function playTrackObj(track) {
    if (!track || !app.backend) return;
    app.backend.playTrack(JSON.stringify(track));
  }

  /* ============ NetEase Search Rendering ============ */
  function renderSearchResults(payload) {
    const tracks = payload.tracks || [];
    $("searchStatus").textContent = payload.keyword
      ? `“${payload.keyword}” · 找到 ${tracks.length} 首曲目`
      : `网易云热歌榜 · ${tracks.length} 首曲目`;
    const box = $("searchResults");
    box.innerHTML = "";
    if (!tracks.length) {
      box.innerHTML = `<div class="list-empty-msg">未找到匹配曲目</div>`;
      return;
    }
    const frag = document.createDocumentFragment();
    tracks.forEach((t) => {
      const row = document.createElement("div");
      row.className = "sr-row";
      const cov = t.cover_url
        ? `<img class="row-cov" src="${escapeHtml(optimizeCover(t.cover_url, 100))}" alt="" loading="lazy" onerror="this.outerHTML='<div class=&quot;row-cov&quot;>♪</div>'" />`
        : `<div class="row-cov">♪</div>`;
      row.innerHTML = `
        ${cov}
        <div class="sr-info">
          <div class="sr-title">${escapeHtml(t.title || "未命名")}</div>
          <div class="sr-sub">${escapeHtml(t.artist || "—")} · ${escapeHtml(t.album || "")}</div>
        </div>
        <div class="sr-bpm">${t.bpm ? `${Math.round(t.bpm)} BPM` : "百科自动获取"}</div>
        <div class="sr-dur">${fmtTimeSec(t.duration)}</div>
        <div class="sr-actions">
          <button class="btn-ivory btn-sm js-sr-play" type="button">▶ 播放</button>
          <button class="btn-ghost btn-sm js-sr-add" type="button">+ 歌单</button>
        </div>
      `;
      row.querySelector(".js-sr-play").addEventListener("click", () => playTrackObj(t));
      row.querySelector(".js-sr-add").addEventListener("click", () => {
        app.backend && app.backend.addOnlineTrackToPlaylist(JSON.stringify(t));
      });
      frag.appendChild(row);
    });
    box.appendChild(frag);
  }

  /* ============ View 5: NetEase Home Recommendations (Discover) ============ */
  function requestDiscover(category) {
    const cat = (category || app.discoverCategory || "全部").trim() || "全部";
    app.discoverCategory = cat;
    document.querySelectorAll("#discCatFilter .seg-btn").forEach((b) => {
      b.classList.toggle("active", b.dataset.cat === cat);
    });
    if (!app.backend) return;
    app.discoverLoading = true;
    $("discLoading").classList.remove("hidden");
    app.backend.loadNetEaseDiscover(cat);
  }

  function handleDiscoverRaw(raw) {
    try {
      app.discoverData = JSON.parse(raw);
      app.discoverLoading = false;
      app.discoverLoadedLoggedIn = !!(app.discoverData && app.discoverData.logged_in);
      $("discLoading").classList.add("hidden");
      if (app.view === "discover") renderDiscover();
    } catch (err) {
      console.error("discoverChanged parse error:", err);
      app.discoverLoading = false;
      $("discLoading").classList.add("hidden");
    }
  }

  function renderDiscover() {
    const data = app.discoverData;
    const modePill = $("discModePill");
    const plGrid = $("discPlGrid");
    const songList = $("discSongList");

    $("discLoading").classList.toggle("hidden", !app.discoverLoading);

    if (!data) {
      $("discPlCount").textContent = "0 PLAYLISTS";
      $("discSongCount").textContent = "0 TRACKS";
      plGrid.innerHTML = `<div class="list-empty-msg">点击右上角「刷新」加载网易云首页推荐歌单</div>`;
      songList.innerHTML = `<div class="list-empty-msg">等待加载推荐单曲…</div>`;
      return;
    }

    const isPersonalized = !!data.is_personalized;
    modePill.classList.toggle("is-personalized", isPersonalized);
    modePill.textContent = isPersonalized
      ? "● 账号个人定制 · 每日推荐已同步"
      : "公开首页推荐 · 点击登录解锁每日推荐";

    const playlists = data.playlists || [];
    $("discPlCount").textContent = `${playlists.length} PLAYLISTS`;
    plGrid.innerHTML = "";

    if (!playlists.length) {
      plGrid.innerHTML = `<div class="list-empty-msg">当前分类暂无推荐歌单，请切换分类或重试</div>`;
    } else {
      const frag = document.createDocumentFragment();
      playlists.forEach((pl) => {
        const card = document.createElement("article");
        card.className = "disc-pl-card";
        const isDaily = pl.tag === "每日推荐";
        const covUrl = optimizeCover(pl.cover_url, 400);
        const subParts = [];
        if (pl.track_count) subParts.push(`${pl.track_count} 首`);
        if (pl.copywriter) subParts.push(pl.copywriter);
        else if (pl.creator) subParts.push(`by ${pl.creator}`);
        const subTxt = subParts.join(" · ") || "网易云精选推送";

        card.innerHTML = `
          <div class="disc-pl-cover-wrap js-disc-open" title="载入到 3D 唱片墙">
            ${covUrl ? `<img class="disc-pl-cover" src="${escapeHtml(covUrl)}" alt="" loading="lazy" />` : `<div class="ls-cover-fallback"></div>`}
            <span class="disc-pl-tag${isDaily ? " is-daily" : ""}">${escapeHtml(pl.tag || "推荐")}</span>
            ${pl.play_count ? `<span class="disc-pl-plays">▶ ${escapeHtml(fmtPlayCount(pl.play_count))}</span>` : ""}
          </div>
          <div class="disc-pl-info">
            <div class="disc-pl-name js-disc-open" title="${escapeHtml(pl.name || "")}">${escapeHtml(pl.name || "未命名歌单")}</div>
            <div class="disc-pl-sub" title="${escapeHtml(subTxt)}">${escapeHtml(subTxt)}</div>
            <div class="disc-pl-actions">
              <button class="btn-ivory btn-sm js-disc-load" type="button">▶ 载入唱片墙</button>
              <button class="btn-ghost btn-sm js-disc-save" type="button" title="保存到本地歌单">+ 存本地</button>
            </div>
          </div>
        `;
        const openPl = () => {
          if (!app.backend) return;
          setPlaylistLoading(true);
          showToast("info", `正在载入推荐歌单「${pl.name}」…`);
          app.backend.loadNetEasePlaylist(String(pl.id));
          setView("wall");
        };
        card.querySelectorAll(".js-disc-open, .js-disc-load").forEach((el) => {
          el.addEventListener("click", openPl);
        });
        card.querySelector(".js-disc-save").addEventListener("click", () => {
          if (!app.backend) return;
          showToast("info", `正在保存歌单「${pl.name}」到本地…`);
          app.backend.saveNetEasePlaylistToLocal(String(pl.id), String(pl.name || "推荐歌单"));
        });
        frag.appendChild(card);
      });
      plGrid.appendChild(frag);
    }

    const songs = data.songs || [];
    $("discSongKicker").textContent = isPersonalized
      ? "02 DAILY RECOMMENDED TRACKS / 个人每日推荐单曲"
      : "02 RECOMMENDED TRACKS / 首页推荐单曲";
    $("discSongCount").textContent = `${songs.length} TRACKS`;
    songList.innerHTML = "";

    if (!songs.length) {
      songList.innerHTML = `<div class="list-empty-msg">暂无推荐单曲</div>`;
    } else {
      const frag = document.createDocumentFragment();
      songs.forEach((t) => {
        const row = document.createElement("div");
        row.className = "disc-song-row";
        const cov = t.cover_url
          ? `<img class="row-cov" src="${escapeHtml(optimizeCover(t.cover_url, 100))}" alt="" loading="lazy" />`
          : `<div class="row-cov">♪</div>`;
        row.innerHTML = `
          ${cov}
          <div class="sr-info">
            <div class="sr-title" title="${escapeHtml(t.title || "")}">${escapeHtml(t.title || "未命名")}</div>
            <div class="sr-sub">${escapeHtml(t.artist || "—")} · ${escapeHtml(t.album || "")}</div>
          </div>
          <div class="row-artist">${escapeHtml(t.artist || "—")}</div>
          <div><span class="disc-reason" title="${escapeHtml(t.recommend_reason || "")}">${escapeHtml(t.recommend_reason || "首页推荐")}</span></div>
          <div class="sr-bpm">${t.bpm ? `${Math.round(t.bpm)} BPM` : "百科自动"}</div>
          <div class="sr-dur">${fmtTimeSec(t.duration)}</div>
          <div class="sr-actions">
            <button class="btn-ivory btn-sm js-ds-play" type="button">▶ 试听</button>
            <button class="btn-ghost btn-sm js-ds-add" type="button">+ 歌单</button>
          </div>
        `;
        row.querySelector(".js-ds-play").addEventListener("click", () => playTrackObj(t));
        row.querySelector(".js-ds-add").addEventListener("click", () => {
          app.backend && app.backend.addOnlineTrackToPlaylist(JSON.stringify(t));
        });
        frag.appendChild(row);
      });
      songList.appendChild(frag);
    }
  }

  /* ============ View 6: Settings & Local Cache Directory ============ */
  function requestCacheInfo() {
    if (!app.backend) return;
    app.backend.getCacheInfo();
  }

  function handleCacheInfoRaw(raw) {
    try {
      app.cacheInfo = JSON.parse(raw);
      const validNames = new Set((app.cacheInfo.files || []).map((f) => f.name));
      for (const n of Array.from(app.cacheSelected)) {
        if (!validNames.has(n)) app.cacheSelected.delete(n);
      }
      if (app.view === "settings") renderSettings();
    } catch (err) {
      console.error("cacheInfoChanged parse error:", err);
    }
  }

  function filteredCacheFiles() {
    const files = (app.cacheInfo && app.cacheInfo.files) || [];
    const kw = app.cacheKeyword.trim().toLowerCase();
    if (!kw) return files;
    return files.filter((f) =>
      `${f.name || ""} ${f.ext || ""}`.toLowerCase().includes(kw)
    );
  }

  function updateCacheSelectionSummary() {
    const allFiles = (app.cacheInfo && app.cacheInfo.files) || [];
    const visible = filteredCacheFiles();
    const selCount = app.cacheSelected.size;
    let selBytes = 0;
    allFiles.forEach((f) => {
      if (app.cacheSelected.has(f.name)) selBytes += Number(f.size_bytes) || 0;
    });

    $("cacheSelSummary").textContent = `${selCount} / ${allFiles.length}`;
    $("cacheSelBytes").textContent = `SELECTED / 已选 ${fmtBytes(selBytes)}`;
    $("btnCacheDeleteSel").disabled = selCount === 0;
    $("btnCacheKeepSel").disabled = selCount === 0 || selCount === allFiles.length;

    const masterChk = $("cacheMasterChk");
    if (!visible.length) {
      masterChk.checked = false;
      masterChk.indeterminate = false;
    } else {
      const visSelected = visible.filter((f) => app.cacheSelected.has(f.name)).length;
      masterChk.checked = visSelected === visible.length;
      masterChk.indeterminate = visSelected > 0 && visSelected < visible.length;
    }
  }

  function renderSettings() {
    const info = app.cacheInfo;
    const tbody = $("cacheTableBody");

    if (!info) {
      $("cacheDirReadout").textContent = "正在读取本地缓存目录…";
      tbody.innerHTML = `<div class="list-empty-msg">正在扫描缓存目录…</div>`;
      return;
    }

    const totalBytes = Number(info.total_bytes) || 0;
    const maxMb = Number(info.max_mb) || 0;
    const files = info.files || [];

    $("cacheUsedText").textContent = fmtBytes(totalBytes);
    $("cacheFileCountText").textContent = `${files.length} 个文件`;
    $("cacheLimitTag").textContent = maxMb > 0 ? `上限 ${maxMb >= 1024 ? `${(maxMb / 1024).toFixed(1)} GB` : `${maxMb} MB`}` : "不限容量";

    const fill = $("cacheGaugeFill");
    if (maxMb > 0) {
      const pct = Math.min(100, (totalBytes / (maxMb * 1024 * 1024)) * 100);
      fill.style.width = `${pct.toFixed(1)}%`;
      fill.classList.toggle("is-high", pct >= 88);
    } else {
      fill.style.width = files.length > 0 ? "18%" : "0%";
      fill.classList.remove("is-high");
    }

    $("cacheDirReadout").textContent = info.cache_dir || "—";
    $("cacheDirReadout").title = info.cache_dir || "";
    $("cacheDefaultTag").textContent = info.is_default ? "默认目录" : "自定义目录";
    $("btnCacheResetDir").disabled = !!info.is_default;

    $("cacheMaxReadout").textContent = maxMb > 0 ? `${maxMb} MB` : "不限";
    if (!app.draggingCacheSlider) {
      $("cacheMaxSlider").value = String(maxMb > 0 ? Math.max(100, Math.min(2048, maxMb)) : 512);
    }
    document.querySelectorAll("#cacheLimitPresets .mini-btn").forEach((btn) => {
      btn.classList.toggle("active", Number(btn.dataset.mb) === maxMb);
    });
    $("cacheAutoCleanChk").checked = !!info.auto_clean;

    $("cacheDbStats").textContent = `${info.bpm_cache_count || 0} 条 · ${fmtBytes(info.db_size_bytes || 0)}`;

    const visible = filteredCacheFiles();
    tbody.innerHTML = "";
    if (!visible.length) {
      if (files.length === 0) {
        tbody.innerHTML = `
          <div class="cache-empty-box">
            <div class="empty-kicker">EMPTY CACHE / 暂无本地音频缓存</div>
            <div class="cache-empty-title">当前缓存目录非常干净</div>
            <p class="cache-empty-desc">
              当网易云曲目在官方「音乐百科」缺少 BPM 数据时，RunTempo 会自动下载短音频片段到此目录用于本地测速。
              届时您可以在这里查看大小、单选或批量删除、仅保留指定文件，或将缓存目录迁移到其他磁盘。
            </p>
          </div>
        `;
      } else {
        tbody.innerHTML = `<div class="list-empty-msg">没有匹配的缓存文件</div>`;
      }
      updateCacheSelectionSummary();
      return;
    }

    const frag = document.createDocumentFragment();
    visible.forEach((f) => {
      const checked = app.cacheSelected.has(f.name);
      const row = document.createElement("div");
      row.className = "cache-row" + (checked ? " is-selected" : "");
      row.dataset.name = f.name;
      row.innerHTML = `
        <span><input class="cache-chk js-cache-chk" type="checkbox"${checked ? " checked" : ""} aria-label="选择 ${escapeHtml(f.name)}" /></span>
        <div class="cache-fname" title="${escapeHtml(f.name)}">${escapeHtml(f.name)}</div>
        <div><span class="cache-ext-pill">${escapeHtml(f.ext || "BIN")}</span></div>
        <div class="cache-size">${fmtBytes(f.size_bytes)}</div>
        <div class="cache-time">${escapeHtml(f.modified_at || "—")}</div>
        <div><button class="mini-btn del js-cache-del" type="button">删除</button></div>
      `;
      const toggleRow = (forceState) => {
        const next = typeof forceState === "boolean" ? forceState : !app.cacheSelected.has(f.name);
        if (next) app.cacheSelected.add(f.name);
        else app.cacheSelected.delete(f.name);
        row.classList.toggle("is-selected", next);
        const chk = row.querySelector(".js-cache-chk");
        if (chk) chk.checked = next;
        updateCacheSelectionSummary();
      };
      row.addEventListener("click", (ev) => {
        if (ev.target.closest(".js-cache-del") || ev.target.closest(".js-cache-chk")) return;
        toggleRow();
      });
      row.querySelector(".js-cache-chk").addEventListener("change", (ev) => {
        toggleRow(ev.target.checked);
      });
      row.querySelector(".js-cache-del").addEventListener("click", (ev) => {
        ev.stopPropagation();
        app.backend && app.backend.deleteCacheFiles(JSON.stringify([f.name]));
      });
      frag.appendChild(row);
    });
    tbody.appendChild(frag);
    updateCacheSelectionSummary();
  }

  /* ============ Bind UI & Delegated Events ============ */
  function bindEvents() {
    $("btnHeaderPlaylist").addEventListener("click", () => setView("select"));
    $("calloutPlaylistBtn").addEventListener("click", () => setView("select"));
    $("calloutDetailBtn").addEventListener("click", () => setView("detail"));
    $("calloutPlayBtn").addEventListener("click", () => playTrackObj(focusedTrack()));
    $("dockCoverWrap").addEventListener("click", () => {
      if (app.state.current_track) {
        const idx = currentTrackList().findIndex((t) => t.path === app.state.current_track.path);
        if (idx >= 0) app.selectedIndex = idx;
      }
      setView("detail");
    });

    document.querySelectorAll(".nav-link[data-nav]").forEach((btn) => {
      btn.addEventListener("click", () => setView(btn.dataset.nav));
    });
    $("btnDockDir").addEventListener("click", () => setView(app.view === "list" ? "wall" : "list"));
    $("selectBackBtn").addEventListener("click", () => setView("wall"));
    $("detailBackBtn").addEventListener("click", () => setView("wall"));

    // Delegated click handler for 3D spine wall
    $("rackMain").addEventListener("click", (ev) => {
      const slot = ev.target.closest(".spine-slot");
      if (!slot) return;
      ev.stopPropagation();
      const idx = Number(slot.dataset.idx);
      const tracks = currentTrackList();
      if (isNaN(idx) || !tracks[idx]) return;
      if (idx === app.selectedIndex) {
        playTrackObj(tracks[idx]);
      } else {
        app.selectedIndex = idx;
        renderWall();
      }
    });

    // Delegated click handler for diagonal playlist ruler (no duplicate dblclick!)
    $("rulerItems").addEventListener("click", (ev) => {
      const item = ev.target.closest(".ruler-item");
      if (!item) return;
      const idx = Number(item.dataset.idx);
      const pls = allMergedPlaylists();
      if (isNaN(idx) || !pls[idx]) return;
      if (idx === app.selectorFocusIndex) {
        confirmSelectPlaylist(pls[idx]);
      } else {
        app.selectorFocusIndex = idx;
        renderSelector();
      }
    });

    // Delegated click/dblclick handlers for track directory table
    const tbody = $("listTableBody");
    tbody.addEventListener("click", (ev) => {
      const btn = ev.target.closest("button.mini-btn");
      if (!btn) return;
      const row = btn.closest(".lm-row");
      if (!row) return;
      ev.stopPropagation();
      const entry = app.listRowMap.get(row.dataset.path || "");
      if (!entry) return;
      const t = entry.track;
      const origIdx = entry.origIdx;

      if (btn.classList.contains("js-play")) {
        app.selectedIndex = origIdx;
        playTrackObj(t);
      } else if (btn.classList.contains("js-det")) {
        app.selectedIndex = origIdx;
        setView("detail");
      } else if (btn.classList.contains("js-x2") && t.id != null) {
        app.backend && app.backend.scaleTrackBpm(Number(t.id), 2.0);
      } else if (btn.classList.contains("js-d2") && t.id != null) {
        app.backend && app.backend.scaleTrackBpm(Number(t.id), 0.5);
      } else if (btn.classList.contains("js-del") && t.id != null) {
        app.backend && app.backend.deleteTracks(JSON.stringify([Number(t.id)]));
      }
    });

    tbody.addEventListener("dblclick", (ev) => {
      const row = ev.target.closest(".lm-row");
      if (!row) return;
      const entry = app.listRowMap.get(row.dataset.path || "");
      if (!entry) return;
      const t = entry.track;

      if (ev.target.closest(".row-bpm-edit") && t.id != null) {
        ev.stopPropagation();
        openPrompt("修改曲目 BPM (40–250)", t.bpm ? String(t.bpm) : "", (val) => {
          const num = parseFloat(val);
          if (!isNaN(num) && app.backend) {
            app.backend.updateTrackBpm(Number(t.id), num);
          }
        });
        return;
      }
      app.selectedIndex = entry.origIdx;
      playTrackObj(t);
    });

    // Overlays
    $("btnOpenDsp").addEventListener("click", () => openModal("dspPopoverBackdrop"));
    $("btnBpmOpenDsp").addEventListener("click", () => openModal("dspPopoverBackdrop"));
    $("btnShdRing").addEventListener("click", () => openModal("dspPopoverBackdrop"));
    $("btnOpenSearch").addEventListener("click", () => {
      openModal("searchModalBackdrop");
      setTimeout(() => $("searchInput").focus(), 40);
    });
    $("btnAccount").addEventListener("click", () => {
      if (app.account && app.account.logged_in) {
        openModal("accountModalBackdrop");
      } else {
        openModal("qrModalBackdrop");
        if (app.backend) app.backend.startNetEaseQrLogin();
      }
    });

    // Empty card actions
    $("emptyBtnLogin").addEventListener("click", () => {
      openModal("qrModalBackdrop");
      app.backend && app.backend.startNetEaseQrLogin();
    });
    $("emptyBtnImportFiles").addEventListener("click", () => app.backend && app.backend.importLocalFiles());
    $("emptyBtnImportFolder").addEventListener("click", () => app.backend && app.backend.importLocalFolder());
    $("emptyBtnSearch").addEventListener("click", () => openModal("searchModalBackdrop"));

    // Close modals
    document.querySelectorAll("[data-close]").forEach((btn) => {
      btn.addEventListener("click", () => closeModal(btn.dataset.close));
    });
    document.querySelectorAll(".overlay-backdrop").forEach((bd) => {
      bd.addEventListener("click", (e) => {
        if (e.target === bd) closeModal(bd.id);
      });
    });

    // QR modal buttons
    $("btnCloseQrModal").addEventListener("click", () => closeModal("qrModalBackdrop"));
    $("btnCancelQr").addEventListener("click", () => closeModal("qrModalBackdrop"));
    $("btnRefreshQr").addEventListener("click", () => {
      $("qrImage").classList.add("hidden");
      $("qrLoading").classList.remove("hidden");
      $("qrConfirmingInfo").classList.add("hidden");
      $("qrStatusText").textContent = "正在刷新二维码…";
      app.backend && app.backend.startNetEaseQrLogin();
    });

    // Account buttons
    $("btnAccountRefresh").addEventListener("click", () => {
      app.backend && app.backend.refreshNetEasePlaylists();
      showToast("info", "正在刷新网易云歌单…");
    });
    $("btnAccountLogout").addEventListener("click", () => {
      app.backend && app.backend.logoutNetEase();
      closeModal("accountModalBackdrop");
    });

    // Search buttons
    const doSearch = () => {
      const kw = $("searchInput").value.trim();
      if (!kw) return;
      $("searchStatus").textContent = `正在搜索 “${kw}”…`;
      app.backend && app.backend.searchNetEase(kw);
    };
    $("btnDoSearch").addEventListener("click", doSearch);
    $("searchInput").addEventListener("keydown", (e) => { if (e.key === "Enter") doSearch(); });
    $("btnLoadHot").addEventListener("click", () => {
      $("searchStatus").textContent = "正在加载网易云热歌榜…";
      app.backend && app.backend.loadNetEaseHot();
    });

    // Prompt confirm
    $("promptConfirmBtn").addEventListener("click", () => {
      const cb = app.promptCallback;
      const val = $("promptInput").value.trim();
      app.promptCallback = null;
      closeModal("promptModalBackdrop");
      if (cb && val) cb(val);
    });
    $("promptInput").addEventListener("keydown", (e) => {
      if (e.key === "Enter") $("promptConfirmBtn").click();
    });

    // rAF-coalesced wheel scrubbing (Bug G)
    let wallWheelAccum = 0;
    let wallWheelRaf = 0;
    $("wallScene").addEventListener("wheel", (e) => {
      e.preventDefault();
      const tracks = currentTrackList();
      if (!tracks.length) return;
      wallWheelAccum += Math.abs(e.deltaY) >= Math.abs(e.deltaX) ? e.deltaY : e.deltaX;
      if (Math.abs(wallWheelAccum) >= WHEEL_THRESHOLD && !wallWheelRaf) {
        const step = wallWheelAccum > 0 ? 1 : -1;
        wallWheelAccum = 0;
        wallWheelRaf = requestAnimationFrame(() => {
          wallWheelRaf = 0;
          const nextIdx = Math.max(0, Math.min(tracks.length - 1, app.selectedIndex + step));
          if (nextIdx !== app.selectedIndex) {
            app.selectedIndex = nextIdx;
            renderWall();
          }
        });
      }
    }, { passive: false });

    let selectWheelAccum = 0;
    let selectWheelRaf = 0;
    $("selectStage").addEventListener("wheel", (e) => {
      e.preventDefault();
      const pls = allMergedPlaylists();
      if (!pls.length) return;
      selectWheelAccum += e.deltaY;
      if (Math.abs(selectWheelAccum) >= WHEEL_THRESHOLD && !selectWheelRaf) {
        const step = selectWheelAccum > 0 ? 1 : -1;
        selectWheelAccum = 0;
        selectWheelRaf = requestAnimationFrame(() => {
          selectWheelRaf = 0;
          const nextIdx = Math.max(0, Math.min(pls.length - 1, app.selectorFocusIndex + step));
          if (nextIdx !== app.selectorFocusIndex) {
            app.selectorFocusIndex = nextIdx;
            renderSelector();
          }
        });
      }
    }, { passive: false });

    document.querySelectorAll("[data-pl-filter]").forEach((btn) => {
      btn.addEventListener("click", () => {
        document.querySelectorAll("[data-pl-filter]").forEach((b) => b.classList.remove("active"));
        btn.classList.add("active");
        app.playlistFilter = btn.dataset.plFilter;
        app.selectorFocusIndex = 0;
        renderSelector();
      });
    });

    $("selectNewPlBtn").addEventListener("click", () => {
      openPrompt("新建本地歌单", "", (name) => app.backend && app.backend.createPlaylist(name));
    });
    $("selectConfirmBtn").addEventListener("click", () => {
      const pls = allMergedPlaylists();
      if (pls[app.selectorFocusIndex]) confirmSelectPlaylist(pls[app.selectorFocusIndex]);
    });
    $("selectSaveLocalBtn").addEventListener("click", () => {
      const p = allMergedPlaylists()[app.selectorFocusIndex];
      if (p && p.type === "netease" && app.backend) {
        app.backend.saveNetEasePlaylistToLocal(String(p.id), String(p.name));
      }
    });
    $("selectRenameBtn").addEventListener("click", () => {
      const p = allMergedPlaylists()[app.selectorFocusIndex];
      if (p && p.type === "local" && app.backend) {
        openPrompt("重命名歌单", p.name, (name) => app.backend.renamePlaylist(Number(p.id), name));
      }
    });
    $("selectDeleteBtn").addEventListener("click", () => {
      const p = allMergedPlaylists()[app.selectorFocusIndex];
      if (p && p.type === "local" && app.backend) {
        app.backend.deletePlaylist(Number(p.id));
      }
    });

    // Detail tabs & actions
    document.querySelectorAll(".ptab").forEach((tab) => {
      tab.addEventListener("click", () => {
        app.detailTab = tab.dataset.dtab;
        document.querySelectorAll(".ptab").forEach((b) => b.classList.toggle("active", b === tab));
        document.querySelectorAll(".ptab-body").forEach((body) => body.classList.remove("active"));
        $(`dtab${app.detailTab.charAt(0).toUpperCase()}${app.detailTab.slice(1)}`).classList.add("active");
        requestAnimationFrame(syncTabIndicator);
      });
    });

    $("detailPlayBtn").addEventListener("click", () => playTrackObj(focusedTrack() || app.state.current_track));
    $("detailAddLocalBtn").addEventListener("click", () => {
      const t = focusedTrack() || app.state.current_track;
      if (!t) return;
      if (t.id != null) {
        document.querySelector('.ptab[data-dtab="edit"]').click();
      } else if (app.backend) {
        app.backend.addOnlineTrackToPlaylist(JSON.stringify(t));
      }
    });
    $("editAddLocalBtn").addEventListener("click", () => {
      const t = focusedTrack() || app.state.current_track;
      if (t && app.backend) app.backend.addOnlineTrackToPlaylist(JSON.stringify(t));
    });
    $("detailDoubleBpmBtn").addEventListener("click", () => {
      const t = focusedTrack() || app.state.current_track;
      if (t && t.id != null && app.backend) app.backend.scaleTrackBpm(Number(t.id), 2.0);
    });
    $("detailHalfBpmBtn").addEventListener("click", () => {
      const t = focusedTrack() || app.state.current_track;
      if (t && t.id != null && app.backend) app.backend.scaleTrackBpm(Number(t.id), 0.5);
    });
    $("editSaveBtn").addEventListener("click", () => {
      const t = focusedTrack() || app.state.current_track;
      if (!t || t.id == null || !app.backend) return;
      const rawBpm = $("editBpmInput").value.trim();
      const bpmVal = rawBpm === "" ? 0 : parseFloat(rawBpm);
      if (rawBpm !== "" && (isNaN(bpmVal) || bpmVal < 40 || bpmVal > 250)) {
        showToast("error", "BPM 必须在 40 到 250 之间");
        return;
      }
      app.backend.editTrack(
        Number(t.id),
        $("editTitleInput").value.trim() || t.title || "",
        $("editArtistInput").value.trim() || "",
        bpmVal
      );
      showToast("success", "已保存曲目信息");
    });
    $("editDeleteBtn").addEventListener("click", () => {
      const t = focusedTrack() || app.state.current_track;
      if (!t || t.id == null || !app.backend) return;
      app.backend.deleteTracks(JSON.stringify([Number(t.id)]));
      setView("wall");
    });

    // List view controls
    $("lsImportFilesBtn").addEventListener("click", () => app.backend && app.backend.importLocalFiles());
    $("lsImportFolderBtn").addEventListener("click", () => app.backend && app.backend.importLocalFolder());
    $("lsSaveToLocalBtn").addEventListener("click", () => {
      if (app.tracksPayload.playlist_type === "netease" && app.backend) {
        app.backend.saveNetEasePlaylistToLocal(
          String(app.tracksPayload.playlist_id),
          String(app.tracksPayload.playlist_name)
        );
      }
    });
    $("lsRefreshNeBtn").addEventListener("click", () => {
      if (app.tracksPayload.playlist_type === "netease" && app.backend) {
        setPlaylistLoading(true);
        app.backend.loadNetEasePlaylist(String(app.tracksPayload.playlist_id));
      }
    });
    $("listSearchInput").addEventListener("input", (e) => {
      app.listKeyword = e.target.value;
      renderList();
    });
    document.querySelectorAll("#listStatusFilter .seg-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        document.querySelectorAll("#listStatusFilter .seg-btn").forEach((b) => b.classList.remove("active"));
        btn.classList.add("active");
        app.listStatusFilter = btn.dataset.st;
        renderList();
      });
    });
    $("listSortSelect").addEventListener("change", (e) => {
      app.listSort = e.target.value;
      renderList();
    });

    // Discover view controls
    $("btnDiscBack").addEventListener("click", () => setView("wall"));
    $("btnDiscRefresh").addEventListener("click", () => requestDiscover(app.discoverCategory));
    $("discModePill").addEventListener("click", () => {
      if (!(app.account && app.account.logged_in)) {
        openModal("qrModalBackdrop");
        app.backend && app.backend.startNetEaseQrLogin();
      }
    });
    document.querySelectorAll("#discCatFilter .seg-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        requestDiscover(btn.dataset.cat || "全部");
      });
    });

    // Settings / Cache directory controls
    $("btnCacheChooseDir").addEventListener("click", () => app.backend && app.backend.chooseCacheDir());
    $("btnCacheOpenDir").addEventListener("click", () => app.backend && app.backend.openCacheDir());
    $("btnCacheResetDir").addEventListener("click", () => app.backend && app.backend.resetCacheDir());
    $("btnCacheRefresh").addEventListener("click", () => requestCacheInfo());
    $("btnCacheClearAudio").addEventListener("click", () => app.backend && app.backend.clearAllAudioCache());
    $("btnCacheClearBpm").addEventListener("click", () => app.backend && app.backend.clearBpmCache());

    const cacheSlider = $("cacheMaxSlider");
    cacheSlider.addEventListener("pointerdown", () => { app.draggingCacheSlider = true; });
    cacheSlider.addEventListener("pointerup", () => { app.draggingCacheSlider = false; });
    cacheSlider.addEventListener("pointercancel", () => { app.draggingCacheSlider = false; });
    cacheSlider.addEventListener("input", (e) => {
      $("cacheMaxReadout").textContent = `${e.target.value} MB`;
    });
    cacheSlider.addEventListener("change", (e) => {
      app.draggingCacheSlider = false;
      app.backend && app.backend.setCachePolicy(Number(e.target.value), $("cacheAutoCleanChk").checked);
    });
    document.querySelectorAll("#cacheLimitPresets .mini-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        const mb = Number(btn.dataset.mb);
        app.backend && app.backend.setCachePolicy(mb, $("cacheAutoCleanChk").checked);
      });
    });
    $("cacheAutoCleanChk").addEventListener("change", (e) => {
      const curMax = app.cacheInfo ? Number(app.cacheInfo.max_mb) : Number($("cacheMaxSlider").value);
      app.backend && app.backend.setCachePolicy(curMax, e.target.checked);
    });

    $("cacheSearchInput").addEventListener("input", (e) => {
      app.cacheKeyword = e.target.value;
      renderSettings();
    });
    $("cacheMasterChk").addEventListener("change", (e) => {
      const visible = filteredCacheFiles();
      visible.forEach((f) => {
        if (e.target.checked) app.cacheSelected.add(f.name);
        else app.cacheSelected.delete(f.name);
      });
      renderSettings();
    });
    $("btnCacheSelectAll").addEventListener("click", () => {
      filteredCacheFiles().forEach((f) => app.cacheSelected.add(f.name));
      renderSettings();
    });
    $("btnCacheInvert").addEventListener("click", () => {
      filteredCacheFiles().forEach((f) => {
        if (app.cacheSelected.has(f.name)) app.cacheSelected.delete(f.name);
        else app.cacheSelected.add(f.name);
      });
      renderSettings();
    });
    $("btnCacheClearSel").addEventListener("click", () => {
      app.cacheSelected.clear();
      renderSettings();
    });
    $("btnCacheDeleteSel").addEventListener("click", () => {
      const names = Array.from(app.cacheSelected);
      if (!names.length || !app.backend) return;
      app.backend.deleteCacheFiles(JSON.stringify(names));
    });
    $("btnCacheKeepSel").addEventListener("click", () => {
      const names = Array.from(app.cacheSelected);
      if (!names.length || !app.backend) return;
      app.backend.keepOnlyCacheFiles(JSON.stringify(names));
    });

    // Dock controls
    $("btnPlayPause").addEventListener("click", () => {
      if (!app.backend) return;
      if (!app.state.current_track) {
        const t = focusedTrack();
        if (t) {
          playTrackObj(t);
          return;
        }
      }
      app.backend.togglePlay();
    });
    $("btnPrev").addEventListener("click", () => app.backend && app.backend.playPrev());
    $("btnNext").addEventListener("click", () => app.backend && app.backend.playNext());
    $("btnPlayMode").addEventListener("click", () => app.backend && app.backend.cyclePlayMode());
    $("btnMetronome").addEventListener("click", toggleMetronomeWithToast);
    $("btnBpmDec").addEventListener("click", () => app.backend && app.backend.setTargetBpm(Math.max(120, app.state.target_bpm - 1)));
    $("btnBpmInc").addEventListener("click", () => app.backend && app.backend.setTargetBpm(Math.min(220, app.state.target_bpm + 1)));
    $("dockBpmStepper").addEventListener("wheel", (e) => {
      e.preventDefault();
      if (!app.backend) return;
      const step = e.deltaY < 0 ? 1 : -1;
      app.backend.setTargetBpm(Math.max(120, Math.min(220, app.state.target_bpm + step)));
    }, { passive: false });

    const volSlider = $("volSlider");
    volSlider.addEventListener("pointerdown", () => { app.draggingVolume = true; });
    volSlider.addEventListener("pointerup", () => { app.draggingVolume = false; });
    volSlider.addEventListener("pointercancel", () => { app.draggingVolume = false; });
    volSlider.addEventListener("input", (e) => {
      $("volPct").textContent = `${e.target.value}%`;
    });
    volSlider.addEventListener("change", (e) => {
      app.draggingVolume = false;
      app.backend && app.backend.setVolume(Number(e.target.value));
    });

    // GPU-composited Seek bar
    const seekEl = $("dockSeek");
    const calcSeekPct = (clientX) => {
      const rect = seekEl.getBoundingClientRect();
      return Math.max(0, Math.min(1, (clientX - rect.left) / Math.max(1, rect.width)));
    };
    const previewSeek = (pct) => {
      $("dockSeekFill").style.transform = `scaleX(${pct})`;
      $("dockSeekThumb").style.left = `${pct * 100}%`;
      $("dockCurTime").textContent = fmtTimeMs(pct * app.state.duration_ms);
    };
    seekEl.addEventListener("pointerenter", () => {
      app.seekHovered = true;
      const ratio = app.state.duration_ms > 0
        ? Math.max(0, Math.min(1, app.state.position_ms / app.state.duration_ms))
        : 0;
      $("dockSeekThumb").style.left = `${ratio * 100}%`;
    });
    seekEl.addEventListener("pointerleave", () => {
      app.seekHovered = false;
    });
    seekEl.addEventListener("pointerdown", (e) => {
      app.seeking = true;
      seekEl.setPointerCapture(e.pointerId);
      previewSeek(calcSeekPct(e.clientX));
    });
    seekEl.addEventListener("pointermove", (e) => {
      if (!app.seeking) return;
      previewSeek(calcSeekPct(e.clientX));
    });
    seekEl.addEventListener("pointerup", (e) => {
      if (!app.seeking) return;
      app.seeking = false;
      const pct = calcSeekPct(e.clientX);
      if (app.backend && app.state.duration_ms > 0) {
        app.backend.seek(Math.round(pct * app.state.duration_ms));
      }
    });

    // Global keyboard shortcuts
    window.addEventListener("keydown", (e) => {
      const inInput = ["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement.tagName);
      if (e.key === "Escape") {
        const openOv = document.querySelector(".overlay-backdrop:not(.hidden)");
        if (openOv) {
          closeModal(openOv.id);
        } else if (app.view !== "wall") {
          setView("wall");
        }
        return;
      }
      if (inInput) return;

      if (e.code === "Space") {
        e.preventDefault();
        $("btnPlayPause").click();
      } else if (e.key === "Tab") {
        e.preventDefault();
        const dspOpen = !$("dspPopoverBackdrop").classList.contains("hidden");
        dspOpen ? closeModal("dspPopoverBackdrop") : openModal("dspPopoverBackdrop");
      } else if (e.key === "c" || e.key === "C") {
        app.backend && app.backend.nudgeSpeed(5.0);
      } else if (e.key === "x" || e.key === "X") {
        app.backend && app.backend.nudgeSpeed(-5.0);
      } else if (e.key === "z" || e.key === "Z") {
        app.backend && app.backend.resetSpeedNudge();
      } else if (e.key === "m" || e.key === "M") {
        toggleMetronomeWithToast();
      } else if (e.key === "ArrowRight" || e.key === "ArrowDown") {
        if (app.view === "wall") {
          app.selectedIndex = Math.min(currentTrackList().length - 1, app.selectedIndex + 1);
          renderWall();
        } else if (app.view === "detail") {
          app.selectedIndex = Math.min(currentTrackList().length - 1, app.selectedIndex + 1);
          renderDetail(true);
        } else if (app.view === "select") {
          app.selectorFocusIndex = Math.min(allMergedPlaylists().length - 1, app.selectorFocusIndex + 1);
          renderSelector();
        }
      } else if (e.key === "ArrowLeft" || e.key === "ArrowUp") {
        if (app.view === "wall") {
          app.selectedIndex = Math.max(0, app.selectedIndex - 1);
          renderWall();
        } else if (app.view === "detail") {
          app.selectedIndex = Math.max(0, app.selectedIndex - 1);
          renderDetail(true);
        } else if (app.view === "select") {
          app.selectorFocusIndex = Math.max(0, app.selectorFocusIndex - 1);
          renderSelector();
        }
      } else if (e.key === "Enter") {
        if (app.view === "wall" && focusedTrack()) {
          playTrackObj(focusedTrack());
        } else if (app.view === "select") {
          const pls = allMergedPlaylists();
          if (pls[app.selectorFocusIndex]) confirmSelectPlaylist(pls[app.selectorFocusIndex]);
        }
      }
    });

    window.addEventListener("resize", () => {
      if (app.view === "detail") syncTabIndicator();
    });
  }

  /* ============ Signal Handlers (shared with diagnostics) ============ */
  function handleStateRaw(raw) {
    try {
      app.state = JSON.parse(raw);
      scheduleStateUpdate();
    } catch (err) {
      console.error("stateChanged parse error:", err);
    }
  }

  function handleTracksRaw(raw) {
    try {
      const payload = JSON.parse(raw);
      const key = `${payload.playlist_type}:${payload.playlist_id}`;
      const samePl = key === app.lastPlaylistKey;
      app.lastPlaylistKey = key;
      app.tracksPayload = payload;
      setPlaylistLoading(false);
      $("headerPlaylistTitle").textContent = payload.playlist_name || "我的跑步歌单";

      if (!samePl) {
        app.selectedIndex = 0;
        app.detailEditTrackId = null;
      } else {
        app.selectedIndex = Math.max(0, Math.min(Math.max(0, (payload.tracks || []).length - 1), app.selectedIndex));
      }

      if (app.view === "wall") {
        if (samePl) patchWallMetadata();
        else renderWall();
      } else if (app.view === "detail") {
        renderDetail(!samePl);
      } else if (app.view === "list") {
        renderList();
      }
    } catch (err) {
      console.error("tracksChanged parse error:", err);
    }
  }

  /* ============ QWebChannel Bootstrap ============ */
  function applyInitialPayload(init) {
    if (init.state) app.state = init.state;
    if (init.playlists) app.playlists = init.playlists;
    if (init.tracks) {
      app.tracksPayload = init.tracks;
      app.lastPlaylistKey = `${init.tracks.playlist_type}:${init.tracks.playlist_id}`;
    }
    if (init.account) app.account = init.account;
    $("headerPlaylistTitle").textContent = app.tracksPayload.playlist_name || "我的跑步歌单";
    updateAccountUi();
    flushStateUpdate();
    setView("wall");
  }

  function connectBackend() {
    if (typeof qt === "undefined" || !qt.webChannelTransport) {
      showToast("info", "当前处于独立预览模式（未连接 Qt 后端）");
      renderWall();
      return;
    }

    new QWebChannel(qt.webChannelTransport, (channel) => {
      const b = channel.objects.backend;
      app.backend = b;

      b.stateChanged.connect(handleStateRaw);

      b.playlistsChanged.connect((raw) => {
        try {
          app.playlists = JSON.parse(raw);
          if (app.view === "select") renderSelector();
          if (app.view === "list") buildListSwitchIfNeeded();
        } catch (err) {
          console.error("playlistsChanged parse error:", err);
        }
      });

      b.tracksChanged.connect(handleTracksRaw);

      b.accountChanged.connect((raw) => {
        try {
          const prevLogin = !!(app.account && app.account.logged_in);
          app.account = JSON.parse(raw);
          updateAccountUi();
          const nowLogin = !!(app.account && app.account.logged_in);
          if (app.view === "discover" && prevLogin !== nowLogin) {
            requestDiscover(app.discoverCategory);
          }
        } catch (err) {
          console.error("accountChanged parse error:", err);
        }
      });

      b.qrStatusChanged.connect((raw) => {
        try {
          const qr = JSON.parse(raw);
          if (qr.qr_png_base64) {
            $("qrImage").src = `data:image/png;base64,${qr.qr_png_base64}`;
            $("qrImage").classList.remove("hidden");
            $("qrLoading").classList.add("hidden");
          }
          $("qrStatusText").textContent = qr.message || "";
          if (qr.status === "confirming") {
            $("qrConfirmingInfo").classList.remove("hidden");
            $("qrUserName").textContent = qr.nickname || "";
            if (qr.avatar_url) $("qrUserAvatar").src = optimizeCover(qr.avatar_url, 80);
          } else if (qr.status === "success") {
            closeModal("qrModalBackdrop");
          }
        } catch (err) {
          console.error("qrStatusChanged parse error:", err);
        }
      });

      b.searchResultsChanged.connect((raw) => {
        try {
          renderSearchResults(JSON.parse(raw));
        } catch (err) {
          console.error("searchResultsChanged parse error:", err);
        }
      });

      b.discoverChanged.connect(handleDiscoverRaw);
      b.cacheInfoChanged.connect(handleCacheInfoRaw);

      b.toastEmitted.connect((level, msg) => {
        if (level === "error") {
          setPlaylistLoading(false);
          app.discoverLoading = false;
          $("discLoading").classList.add("hidden");
        }
        showToast(level, msg);
      });

      b.getInitialState((raw) => {
        try {
          applyInitialPayload(JSON.parse(raw));
        } catch (err) {
          console.error("getInitialState parse error:", err);
        }
      });
    });
  }

  /* Exposed read-only/navigation helper for automated visual & perf verification */
  window.__runtempoUi = {
    setView,
    openModal,
    closeModal,
    setDetailTab: (tab) => {
      const btn = document.querySelector(`.ptab[data-dtab="${tab}"]`);
      if (btn) btn.click();
    },
    selectIndex: (idx) => {
      app.selectedIndex = idx;
      if (app.view === "wall") renderWall();
      if (app.view === "detail") renderDetail(false);
    },
    selectPlaylistIndex: (idx) => {
      app.selectorFocusIndex = idx;
      if (app.view === "select") renderSelector();
    },
    injectPreviewPlaylists: (list) => {
      app.playlists.netease = list;
      if (app.view === "select") renderSelector();
      if (app.view === "list") buildListSwitchIfNeeded();
    },
    applyStateRaw: (raw) => {
      handleStateRaw(raw);
      flushStateUpdate();
    },
    applyTracksRaw: handleTracksRaw,
    applyDiscoverRaw: handleDiscoverRaw,
    applyCacheInfoRaw: handleCacheInfoRaw,
    getStateSnapshot: () => ({
      state: app.state,
      tracksPayload: app.tracksPayload,
    }),
    getPerfDebugInfo: () => ({
      wallPoolSize: app.wallPool.size,
      listRowMapSize: app.listRowMap.size,
      rulerPoolSize: app.rulerPool.size,
      dspPresetBuildCount: app.perf.dspPresetBuildCount,
      wallFullRebuildCount: app.perf.wallFullRebuildCount,
      listFullRebuildCount: app.perf.listFullRebuildCount,
    }),
    toggleMetronome: () => (app.metronome ? app.metronome.toggle() : false),
    setMetronomeConfig: (cfg) => {
      if (!app.metronome || !cfg) return null;
      if (typeof cfg.enabled === "boolean") app.metronome.setEnabled(cfg.enabled);
      if (cfg.sound) app.metronome.setSound(cfg.sound);
      if (cfg.accent != null) app.metronome.setAccent(Number(cfg.accent));
      if (cfg.volume != null) app.metronome.setVolume(Number(cfg.volume));
      if (typeof cfg.followPlayback === "boolean") app.metronome.setFollowPlayback(cfg.followPlayback);
      return app.metronome.getConfig();
    },
    getMetronomeState: () => (app.metronome ? app.metronome.getConfig() : null),
  };

  /* Init */
  if (typeof window.RunTempoMetronome === "function") {
    app.metronome = new window.RunTempoMetronome({
      onBeat: handleMetronomeBeat,
      onStateChange: syncAllMetronomeUi,
    });
  }
  createDspPanel("detailDspMount");
  createDspPanel("popoverDspMount");
  syncAllMetronomeUi();
  setupJewelDrag();
  bindEvents();
  window.addEventListener("beforeunload", () => {
    if (app.beatPulseTimer) clearTimeout(app.beatPulseTimer);
    if (app.metronome) app.metronome.destroy();
  });
  connectBackend();
})();
