(function (root) {
  "use strict";

  const C = root.IdeCore;
  const $ = (id) => document.getElementById(id);

  const SHORTCUTS = [
    ["Paleta de comandos", "Ctrl+K / Ctrl+P"],
    ["Ir a símbolo en fichero (@)", "Ctrl+Shift+O"],
    ["Ir a línea (:)", "Ctrl+G"],
    ["Ir a definición", "F12 / Ctrl+clic"],
    ["Buscar usos", "Mayús+F12"],
    ["Guardar fichero", "Ctrl+S"],
    ["Ajuste de línea", "Alt+Z"],
    ["Alternar panel lateral", "Ctrl+B"],
    ["Ejecutar build del repo activo", "Ctrl+Shift+B"],
    ["Plegar o abrir chat", "Ctrl+J"],
    ["Navegar atrás / adelante", "Alt+← / Alt+→"],
    ["Mapa de llamadas", "Alt+M"],
  ];

  const qs = new URLSearchParams(location.search);
  const sysDark = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)");
  const savedTheme = (() => { try { return localStorage.getItem("idefalso.theme"); } catch (_) { return ""; } })();
  const initialTheme = qs.get("theme") || savedTheme || (sysDark && sysDark.matches ? "dark" : "light");
  document.documentElement.dataset.theme = initialTheme === "dark" ? "dark" : "light";
  const initLayout = C.loadLayoutPrefs(localStorage);

  const state = {
    repos: [],
    repo: "",
    file: "",
    fileData: null,
    docView: null,
    outline: null,
    hlLine: 1,
    col: 1,
    codeOpen: true,
    editMode: false,
    wrap: false,
    dirty: false,
    diskChanged: false,
    confirmOverwrite: false,
    actualMtime: 0,
    leftDockedOpen: initLayout.leftDockedOpen,
    leftOverlayOpen: false,
    chatClosed: qs.get("chat") === "closed" ? true : initLayout.chatClosed,
    bottomCollapsed: qs.get("panel") === "collapsed" ? true : initLayout.bottomCollapsed,
    bottomTab: initLayout.bottomTab,
    secOpen: { files: true, tasks: true, guard: true },
    outlineOpen: false,
    expandedDirs: {},
    dirCache: {},
    searchMatches: null,
    contextByRepo: {},
    pendingByRepo: {},
    diffDecisionByRepo: {},
    diffExpanded: false,
    activeAskByRepo: {},
    lastMetricsByRepo: {},
    skills: [],
    tasksByRepo: {},
    activeTaskByRepo: {},
    guardian: null,
    portChecks: {},
    assignedPortByRepo: {},
    sysStatus: null,
    palette: qs.get("palette") === "1",
    palMode: "normal",
    palItemsCustom: [],
    palIdx: 0,
    palAsyncSeq: 0,
    repoSeq: 0,
    fileSeq: 0,
    bannerByRepo: {},
    fotoWarningByRepo: {},
    lastPortCheckSigByRepo: {},
    gitStatusByRepo: {},
    veredictoByRepo: {},
    verifyingByRepo: {},
    rightView: "code",
    leftView: qs.get("view") === "entrega" ? "entrega" : "files",
    prepushByRepo: {},
    diffFile: "",
    diffMode: "snapshot",
    navHistory: { entries: [], index: -1 },
    taskLogExpanded: false,
  };

  const App = {
    C,
    $,
    SHORTCUTS,
    state,
  };

  App.isOverlayMode = function () {
    return window.innerWidth < 960;
  };

  App.currentRepoObj = function () {
    return state.repos.find((r) => r.id === state.repo) || null;
  };

  App.currentContext = function () {
    return state.contextByRepo[state.repo] || {
      repo: state.repo,
      model: "",
      effort: "",
      defaultSkill: "",
      writeDefaultSkill: "",
      availableModels: [],
      availableEfforts: ["low", "medium", "high", "xhigh"],
      globalInstructions: "",
      globalUpdatedAt: "",
      repoInstructions: "",
      repoInstructionsUpdatedAt: "",
      handoff: "",
      handoffUpdatedAt: "",
      tasksContent: "",
      tasksUpdatedAt: "",
      chat: [],
      pendingHandoff: false,
    };
  };

  App.currentPending = function () {
    return state.pendingByRepo[state.repo] || { pending: false };
  };

  App.apiJson = async function (url, options) {
    const opts = Object.assign({ credentials: "same-origin" }, options || {});
    const resp = await fetch(url, opts);
    const text = await resp.text();
    let data = {};
    try {
      data = text ? JSON.parse(text) : {};
    } catch (_) {
      data = { error: text };
    }
    if (!resp.ok) {
      const err = new Error(data.error || `HTTP ${resp.status}`);
      err.status = resp.status;
      err.data = data;
      throw err;
    }
    return data;
  };

  App.renderBanner = function () {
    const el = $("agentBanner");
    if (!el) return;
    const msg = (state.repo && state.bannerByRepo[state.repo]) || "";
    el.textContent = msg;
    el.classList.toggle("hidden", !msg);
  };

  App.renderFotoWarning = function () {
    const box = $("fotoWarningBanner");
    const txt = $("fotoWarningText");
    if (!box || !txt) return;
    const msg = (state.repo && state.fotoWarningByRepo[state.repo]) || "";
    txt.textContent = msg;
    box.classList.toggle("hidden", !msg);
  };

  function applyBannerEvent(repoId, event) {
    const target = repoId || state.repo;
    if (!target) return;
    const prev = {
      banner: state.bannerByRepo[target] || "",
      fotoWarning: state.fotoWarningByRepo[target] || "",
    };
    const next = C.nextBannerState(prev, event);
    state.bannerByRepo[target] = next.banner;
    state.fotoWarningByRepo[target] = next.fotoWarning;
    if (!repoId || target === state.repo) {
      App.renderBanner();
      App.renderFotoWarning();
    }
  }

  App.setBanner = function (msg, repoId) {
    applyBannerEvent(repoId, { type: "setBanner", text: msg || "" });
  };

  App.setFotoWarning = function (msg, repoId) {
    const text = msg || "";
    applyBannerEvent(repoId, text ? { type: "setFotoWarning", text } : { type: "dismissFotoWarning" });
  };

  App.notifyFotoDecided = function (fotoStillActive, repoId) {
    applyBannerEvent(repoId, { type: "fotoDecided", fotoStillActive: Boolean(fotoStillActive) });
  };

  App.notifyVerifyStart = function (repoId) {
    applyBannerEvent(repoId, { type: "verifyStart" });
  };

  App.saveCurrentSession = function () {
    if (!state.repo) return;
    const prev = C.loadRepoSession(localStorage, state.repo);
    prev.codeOpen = state.codeOpen;
    if (state.file) {
      const updated = C.recordOpenFile(prev, state.file, state.hlLine, state.col);
      updated.codeOpen = state.codeOpen;
      C.saveRepoSession(localStorage, state.repo, updated);
    } else {
      C.saveRepoSession(localStorage, state.repo, prev);
    }
  };

  App.refreshRepos = async function () {
    const data = await App.apiJson("/api/repos");
    state.repos = data.repos || [];
    if (App.arreglo) App.arreglo.alRefrescarRepos();
    if (!state.repo && state.repos.length > 0) {
      const lastRepo = (() => { try { return localStorage.getItem("idefalso.lastRepo"); } catch (_) { return ""; } })();
      const hit = state.repos.find((r) => r.id === lastRepo);
      state.repo = hit ? hit.id : state.repos[0].id;
    }
    App.renderTop();
  };

  App.loadDir = async function (repoId, relPath) {
    const q = `repo=${encodeURIComponent(repoId)}&path=${encodeURIComponent(relPath || "")}`;
    const data = await App.apiJson(`/api/files/tree?${q}`);
    state.dirCache[`${repoId}:${relPath || ""}`] = data.entries || [];
  };

  App.switchRepo = async function (repoId) {
    if (!repoId || !state.repos.some((r) => r.id === repoId)) return;
    if (state.dirty && !confirm("Hay cambios sin guardar. ¿Cambiar de repositorio igualmente?")) {
      return;
    }
    const myRepoSeq = ++state.repoSeq;
    state.fileSeq++;
    state.repo = repoId;
    try { localStorage.setItem("idefalso.lastRepo", repoId); } catch (_) {}
    state.docView = null;
    state.editMode = false;
    state.dirty = false;
    state.diskChanged = false;
    state.confirmOverwrite = false;
    state.outlineOpen = false;
    state.diffExpanded = false;
    state.rightView = "code";
    state.searchMatches = null;
    $("treeSearch").value = "";
    App.renderBanner();
    App.renderFotoWarning();

    const sess = C.loadRepoSession(localStorage, repoId);
    state.codeOpen = sess.codeOpen;
    state.file = "";
    state.fileData = null;
    state.outline = null;

    await Promise.all([
      App.refreshContext(repoId),
      App.loadDir(repoId, ""),
      App.refreshTasks(repoId),
      App.refreshGitStatus ? App.refreshGitStatus(repoId) : Promise.resolve(),
      App.refreshVeredicto ? App.refreshVeredicto(repoId) : Promise.resolve(),
      App.refreshPrepush ? App.refreshPrepush(repoId) : Promise.resolve(),
      App.arreglo ? App.arreglo.alCambiarRepo(repoId) : Promise.resolve(),
    ]);
    if (!C.isLatestSeq(myRepoSeq, state.repoSeq)) return;

    if (sess.activeFile) {
      const cur = sess.cursors[sess.activeFile] || { line: 1, col: 1 };
      await App.openFile(sess.activeFile, cur.line, cur.col, true);
    } else {
      const rootEntries = state.dirCache[`${repoId}:`] || [];
      const firstFile = rootEntries.find((e) => !e.dir);
      if (firstFile) {
        await App.openFile(firstFile.path, 1, 1, true);
      }
    }
    if (!C.isLatestSeq(myRepoSeq, state.repoSeq)) return;
    App.renderAll();
    if (state.leftView === "entrega" && App.openEntregaView) {
      await App.openEntregaView();
    }
  };

  App.saveLayoutState = function () {
    C.saveLayoutPrefs(localStorage, {
      chatClosed: state.chatClosed,
      bottomCollapsed: state.bottomCollapsed,
      bottomTab: state.bottomTab,
      leftDockedOpen: state.leftDockedOpen,
    });
  };

  App.toggleChat = function (forceClosed) {
    state.chatClosed = typeof forceClosed === "boolean" ? forceClosed : !state.chatClosed;
    App.saveLayoutState();
    App.renderLayout();
    if (!state.chatClosed && $("chatInput")) {
      $("chatInput").focus();
    }
  };

  App.setBottomPanel = function (collapsed, tab) {
    if (typeof collapsed === "boolean") state.bottomCollapsed = collapsed;
    if (tab === "problemas" || tab === "salida") state.bottomTab = tab;
    App.saveLayoutState();
    App.renderLayout();
  };

  App.toggleProblemasPanel = function () {
    if (state.bottomCollapsed || state.bottomTab !== "problemas") {
      App.setBottomPanel(false, "problemas");
    } else {
      App.setBottomPanel(true);
    }
  };

  App.renderThemeButton = function () {
    const btn = $("themeBtn");
    if (!btn) return;
    btn.textContent = document.documentElement.dataset.theme === "dark" ? "Tema claro" : "Tema oscuro";
  };

  App.renderTop = function () {
    document.title = state.repo ? `IdeFalso — ${state.repo}` : "IdeFalso";
    $("repoTabs").innerHTML = state.repos.map((r) => {
      const active = r.id === state.repo ? "active" : "";
      const dot = r.pendingHandoff ? '<span class="dot" aria-label="Propuesta pendiente"></span>' : "";
      const title = `${r.id} · JDK ${r.jdk} · ${r.branch}`;
      return `<button class="tab ${active}" data-repo="${C.escapeHtml(r.id)}" type="button" title="${C.escapeHtml(title)}">`
        + `<span class="tab-name">${C.escapeHtml(r.id)}</span>`
        + `<span class="jdk">JDK ${C.escapeHtml(r.jdk)}</span>${dot}</button>`;
    }).join("");
    App.renderThemeButton();
  };

  App.renderLayout = function () {
    const ov = App.isOverlayMode();
    const showLeft = ov ? state.leftOverlayOpen : state.leftDockedOpen;
    $("paneLeft").classList.toggle("hidden", !showLeft);
    $("paneLeft").classList.toggle("drawer", ov && showLeft);
    $("leftRail").classList.toggle("hidden", !ov && showLeft);
    $("leftScrim").classList.toggle("hidden", !(ov && showLeft));
    $("chatPane").classList.toggle("collapsed", state.chatClosed);
    if ($("chatToggleBtn")) $("chatToggleBtn").classList.toggle("btn-p", !state.chatClosed);
    $("bottomPanel").classList.toggle("collapsed", state.bottomCollapsed);
    if ($("bpToggleBtn")) $("bpToggleBtn").textContent = state.bottomCollapsed ? "▴" : "▾";
    const isProb = state.bottomTab !== "salida";
    if ($("tabProblemas")) {
      $("tabProblemas").classList.toggle("active", isProb);
      $("tabProblemas").setAttribute("aria-selected", String(isProb));
    }
    if ($("tabSalida")) {
      $("tabSalida").classList.toggle("active", !isProb);
      $("tabSalida").setAttribute("aria-selected", String(!isProb));
    }
    if ($("panelProblemas")) $("panelProblemas").classList.toggle("hidden", !isProb);
    if ($("panelSalida")) $("panelSalida").classList.toggle("hidden", isProb);
  };

  function buildTreeRows(dirPath, depth) {
    const entries = state.dirCache[`${state.repo}:${dirPath}`] || [];
    let html = "";
    for (const e of entries) {
      const pad = 12 + depth * 12;
      if (e.dir) {
        const exp = Boolean(state.expandedDirs[`${state.repo}:${e.path}`]);
        const arrow = exp ? "▾" : "▸";
        html += `<button class="titem" data-dir="${C.escapeHtml(e.path)}" type="button" style="padding-left:${pad}px" title="${C.escapeHtml(e.path)}">`
          + `<span class="titem-l"><span class="mono">${arrow}</span><span class="titem-name">${C.escapeHtml(e.name)}</span></span>`
          + `<span class="titem-ext">dir</span></button>`;
        if (exp) {
          html += buildTreeRows(e.path, depth + 1);
        }
      } else {
        const active = !state.docView && e.path === state.file ? "active" : "";
        const ext = e.name.includes(".") ? e.name.split(".").pop() : "";
        const gs = state.gitStatusByRepo[state.repo];
        const gf = gs && Array.isArray(gs.files) ? gs.files.find((x) => x.path === e.path) : null;
        const badge = gf ? `<span class="git-badge git-${C.escapeHtml(gf.code)}">${C.escapeHtml(gf.code)}</span>` : "";
        html += `<button class="titem ${active}" data-file="${C.escapeHtml(e.path)}" type="button" style="padding-left:${pad}px" title="${C.escapeHtml(e.path)}">`
          + `<span class="titem-l"><span class="titem-name">${C.escapeHtml(e.name)}</span></span>`
          + `${badge}<span class="titem-ext mono">${C.escapeHtml(ext)}</span></button>`;
      }
    }
    return html;
  }

  App.renderLeftHeaders = function () {
    $("togFilesLbl").textContent = `${state.secOpen.files ? "▾" : "▸"} Ficheros`;
    $("togTasksLbl").textContent = `${state.secOpen.tasks ? "▾" : "▸"} Tareas${state.repo ? " · " + state.repo : ""}`;
    $("togGuardLbl").textContent = `${state.secOpen.guard ? "▾" : "▸"} Guardián de JVM`;
    $("bodyFiles").classList.toggle("hidden", !state.secOpen.files);
    $("secFiles").classList.toggle("grow", state.secOpen.files);
    $("bodyTasks").classList.toggle("hidden", !state.secOpen.tasks);
    $("bodyGuard").classList.toggle("hidden", !state.secOpen.guard);
  };

  App.renderTreeSection = function () {
    const q = $("treeSearch").value.trim();
    if (q && state.searchMatches) {
      $("treeList").innerHTML = state.searchMatches.length
        ? state.searchMatches.map((m) => {
          const name = m.path.split("/").pop();
          const active = !state.docView && m.path === state.file ? "active" : "";
          return `<button class="titem ${active}" data-file="${C.escapeHtml(m.path)}" type="button" title="${C.escapeHtml(m.path)}">`
            + `<span class="titem-l"><span class="titem-name">${C.escapeHtml(name)}</span></span>`
            + `<span class="titem-ext mono">${C.escapeHtml(C.trimLeftPath(m.path))}</span></button>`;
        }).join("")
        : `<div class="pal-empty">Sin coincidencias</div>`;
    } else {
      const treeHtml = state.repo ? buildTreeRows("", 0) : "";
      $("treeList").innerHTML = treeHtml || `<div class="pal-empty">(vacío)</div>`;
    }
  };

  App.renderLeft = function () {
    App.renderLeftHeaders();
    App.renderTreeSection();
    App.renderTaskButtons();
    App.renderTaskRunStatus();
    App.renderGuardianSection();
  };

  App.renderStatus = function () {
    const r = App.currentRepoObj();
    const g = state.guardian;
    const parts = [];
    if (r && r.branch) {
      parts.push(`<span class="mono">${C.escapeHtml(r.branch)}</span>`);
    }
    if (g && g.lock) {
      parts.push(`<span>Build ${C.escapeHtml(g.lock.repo)} PID ${g.lock.pid}</span>`);
    }
    if (g && g.queue && g.queue.length > 0) {
      parts.push(`<span>Cola ${g.queue.length}</span>`);
    }

    const svcTask = (state.tasksByRepo[state.repo] || []).find((t) => t.kind === "service" && t.port > 0);
    if (svcTask) {
      const chk = state.portChecks[`${state.repo}:${svcTask.port}`];
      const assigned = state.assignedPortByRepo[state.repo];
      if (chk && chk.occupied && !assigned) {
        parts.push(`<button class="st-warn" id="statusWarnBtn" type="button" title="Abrir Guardián de JVM">:${chk.port} ocupado → :${chk.proposedPort}</button>`);
      } else {
        const shownPort = assigned || svcTask.port;
        parts.push(`<button class="st-btn" id="statusWarnBtn" type="button" title="Abrir Guardián de JVM">Puerto :${shownPort}</button>`);
      }
    }
    const vState = state.veredictoByRepo[state.repo];
    const vm = C.buildVeredictoViewModel(
      vState && vState.parteA,
      vState && vState.veredicto,
      {
        verifying: Boolean(state.verifyingByRepo[state.repo]),
        guardian: state.guardian,
        repo: state.repo,
        repoPath: r ? r.path : "",
      }
    );
    parts.push(`<button class="st-btn ${vm.tone}" id="statusVerdictBtn" type="button" title="Abrir o alternar panel de problemas">${C.escapeHtml(vm.statusText)}</button>`);
    $("statusLeft").innerHTML = parts.join("");

    const st = state.sysStatus;
    if (st) {
      $("ramStatus").textContent = `RAM ${C.formatBytesGb(st.ramFreeBytes)}/${C.formatBytesGb(st.ramTotalBytes)}`;
      $("jvmStatus").textContent = `JVM ${st.activeJvms}`;
      $("jvmStatus").title = `Servidor + ${st.managedActiveCount} tareas IdeFalso + ${st.externalJavaCount} ajenas`;
    }
    $("cursorStatus").textContent = `Ln ${state.hlLine}, Col ${state.col}`;
  };

  App.toggleLeft = function () {
    if (App.isOverlayMode()) state.leftOverlayOpen = !state.leftOverlayOpen;
    else {
      state.leftDockedOpen = !state.leftDockedOpen;
      App.saveLayoutState();
    }
    App.renderLayout();
  };

  App.openGuardianSection = function () {
    state.secOpen.guard = true;
    if (App.isOverlayMode()) state.leftOverlayOpen = true;
    else {
      state.leftDockedOpen = true;
      App.saveLayoutState();
    }
    App.renderLayout();
    App.renderLeftHeaders();
    App.renderGuardianSection();
    const btn = $("usePortBtn");
    if (btn) btn.focus();
  };

  App.toggleTheme = function () {
    const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    try { localStorage.setItem("idefalso.theme", next); } catch (_) {}
    App.renderThemeButton();
  };

  App.renderAll = function () {
    App.renderTop();
    App.renderLayout();
    App.renderLeft();
    App.renderCenter();
    App.renderBanner();
    App.renderFotoWarning();
    App.renderCode();
    if (App.renderVeredictoPanel) App.renderVeredictoPanel();
    App.renderPalette();
  };

  $("repoTabs").onclick = (e) => {
    const b = e.target.closest("[data-repo]");
    if (b) App.switchRepo(b.dataset.repo);
  };
  $("railOpenBtn").onclick = $("collapseLeftBtn").onclick = App.toggleLeft;
  $("leftScrim").onclick = () => { state.leftOverlayOpen = false; App.renderLayout(); };

  $("paneLeft").onclick = async (e) => {
    const tog = e.target.closest("[data-sec]");
    if (tog) { state.secOpen[tog.dataset.sec] = !state.secOpen[tog.dataset.sec]; App.renderLeftHeaders(); return; }
    const dirBtn = e.target.closest("[data-dir]");
    if (dirBtn) {
      const p = dirBtn.dataset.dir;
      const capturedRepo = state.repo;
      const key = `${capturedRepo}:${p}`;
      state.expandedDirs[key] = !state.expandedDirs[key];
      if (state.expandedDirs[key] && !state.dirCache[key]) {
        await App.loadDir(capturedRepo, p);
      }
      if (capturedRepo === state.repo) {
        App.renderTreeSection();
      }
      return;
    }
    const f = e.target.closest("[data-file]");
    if (f) {
      await App.openFile(f.dataset.file);
      if (App.isOverlayMode()) { state.leftOverlayOpen = false; App.renderLayout(); }
      return;
    }
    const t = e.target.closest("[data-task]");
    if (t) { App.runTask(t.dataset.task); return; }
    if (e.target.id === "stopTaskBtn") { App.stopCurrentTask(); return; }
    if (e.target.id === "usePortBtn") {
      const p = Number(e.target.dataset.port);
      if (p > 0) {
        state.assignedPortByRepo[state.repo] = p;
        state.activeTaskByRepo[state.repo] = Object.assign(
          state.activeTaskByRepo[state.repo] || { runId: "", task: "run", kind: "service", queued: false, status: "idle", offset: 0, log: "", done: true, pollErrors: 0 },
          { message: `Puerto :${p} asignado` }
        );
        App.renderTaskRunStatus();
        App.renderGuardianSection();
        App.renderStatus();
      }
    }
  };

  let searchTimer = null;
  let treeSearchSeq = 0;
  $("treeSearch").oninput = () => {
    clearTimeout(searchTimer);
    const q = $("treeSearch").value.trim();
    const seq = ++treeSearchSeq;
    if (!q) {
      state.searchMatches = null;
      App.renderTreeSection();
      return;
    }
    const capturedRepo = state.repo;
    searchTimer = setTimeout(async () => {
      try {
        const res = await App.apiJson(`/api/files/search?repo=${encodeURIComponent(capturedRepo)}&mode=name&q=${encodeURIComponent(q)}&limit=100`);
        if (capturedRepo !== state.repo || seq !== treeSearchSeq) return;
        state.searchMatches = res.matches || [];
        App.renderTreeSection();
      } catch (_) {}
    }, 150);
  };

  $("statusLeft").onclick = (e) => {
    if (e.target.id === "statusWarnBtn") App.openGuardianSection();
    else if (e.target.id === "statusVerdictBtn") App.toggleProblemasPanel();
  };

  if ($("themeBtn")) $("themeBtn").onclick = App.toggleTheme;
  if ($("chatToggleBtn")) $("chatToggleBtn").onclick = () => App.toggleChat();
  if ($("chatCloseBtn")) $("chatCloseBtn").onclick = () => App.toggleChat(true);
  if ($("dismissFotoWarnBtn")) $("dismissFotoWarnBtn").onclick = () => App.setFotoWarning("", state.repo);
  if ($("bpToggleBtn")) $("bpToggleBtn").onclick = () => App.setBottomPanel(!state.bottomCollapsed);
  if ($("tabProblemas")) $("tabProblemas").onclick = () => App.setBottomPanel(false, "problemas");
  if ($("tabSalida")) $("tabSalida").onclick = () => App.setBottomPanel(false, "salida");
  if ($("verifyBtn")) $("verifyBtn").onclick = () => App.runVerificar && App.runVerificar();
  if ($("pList")) {
    $("pList").onclick = (e) => {
      const ref = e.target.closest(".ref");
      if (!ref) return;
      const f = ref.dataset.file;
      const ln = Number(ref.dataset.line || 1);
      if (f) App.openFile(f, ln, 1);
    };
  }

  window.addEventListener("resize", App.renderLayout);

  App.init = async function () {
    try {
      await Promise.all([App.refreshRepos(), App.refreshSkills()]);
      await App.refreshGuardianAndStatus();
      if (state.repo) {
        await App.switchRepo(state.repo);
      } else {
        App.renderAll();
      }
      setInterval(App.refreshGuardianAndStatus, 5000);
    } catch (err) {
      App.setBanner(`Error inicializando ventana: ${err.message}`);
    }
  };

  root.IdeApp = App;
})(globalThis);
