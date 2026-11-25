(function () {
  "use strict";

  const C = globalThis.IdeCore;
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
    ["Enfocar entrada del agente", "Ctrl+J"],
  ];

  const qs = new URLSearchParams(location.search);
  const sysDark = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)");
  const savedTheme = (() => { try { return localStorage.getItem("idefalso.theme"); } catch (_) { return ""; } })();
  const initialTheme = qs.get("theme") || savedTheme || (sysDark && sysDark.matches ? "dark" : "light");
  document.documentElement.dataset.theme = initialTheme === "dark" ? "dark" : "light";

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
    leftDockedOpen: true,
    leftOverlayOpen: false,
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
    lastPortCheckSigByRepo: {},
  };

  function isOverlayMode() {
    return window.innerWidth < 1500 && state.codeOpen;
  }

  function currentRepoObj() {
    return state.repos.find((r) => r.id === state.repo) || null;
  }

  function currentContext() {
    return state.contextByRepo[state.repo] || {
      repo: state.repo,
      model: "",
      globalInstructions: "",
      globalUpdatedAt: "",
      repoInstructions: "",
      repoInstructionsUpdatedAt: "",
      handoff: "",
      handoffUpdatedAt: "",
      chat: [],
      pendingHandoff: false,
    };
  }

  function currentPending() {
    return state.pendingByRepo[state.repo] || { pending: false };
  }

  async function apiJson(url, options) {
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
  }

  function renderBanner() {
    const el = $("agentBanner");
    if (!el) return;
    const msg = (state.repo && state.bannerByRepo[state.repo]) || "";
    el.textContent = msg;
    el.classList.toggle("hidden", !msg);
  }

  function setBanner(msg, repoId) {
    const target = repoId || state.repo;
    if (target) {
      state.bannerByRepo[target] = msg || "";
    }
    if (!repoId || target === state.repo) {
      renderBanner();
    }
  }

  function saveCurrentSession() {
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
  }

  async function refreshRepos() {
    const data = await apiJson("/api/repos");
    state.repos = data.repos || [];
    if (!state.repo && state.repos.length > 0) {
      const lastRepo = (() => { try { return localStorage.getItem("idefalso.lastRepo"); } catch (_) { return ""; } })();
      const hit = state.repos.find((r) => r.id === lastRepo);
      state.repo = hit ? hit.id : state.repos[0].id;
    }
    renderTop();
  }

  async function refreshContext(repoId) {
    const [ctx, pend] = await Promise.all([
      apiJson(`/api/agent/context?repo=${encodeURIComponent(repoId)}`),
      apiJson(`/api/handoff/pending?repo=${encodeURIComponent(repoId)}`),
    ]);
    state.contextByRepo[repoId] = ctx;
    state.pendingByRepo[repoId] = pend;
    if (pend.pending) {
      delete state.diffDecisionByRepo[repoId];
    }
    const repoMeta = state.repos.find((r) => r.id === repoId);
    if (repoMeta) {
      repoMeta.pendingHandoff = Boolean(pend.pending);
    }
    if (repoId === state.repo) {
      renderTop();
      renderCenter();
      if (state.docView) {
        renderCode();
      }
    }
  }

  async function loadDir(repoId, relPath) {
    const q = `repo=${encodeURIComponent(repoId)}&path=${encodeURIComponent(relPath || "")}`;
    const data = await apiJson(`/api/files/tree?${q}`);
    state.dirCache[`${repoId}:${relPath || ""}`] = data.entries || [];
  }

  async function refreshTasks(repoId) {
    const data = await apiJson(`/api/tasks?repo=${encodeURIComponent(repoId)}`);
    state.tasksByRepo[repoId] = data.tasks || [];
    const sig = C.guardianServiceSignature(state.guardian, state.tasksByRepo[repoId]);
    await checkServicePorts(repoId);
    state.lastPortCheckSigByRepo[repoId] = sig;
    if (repoId === state.repo) {
      renderTaskButtons();
      renderTaskRunStatus();
      renderGuardianSection();
      renderStatus();
    }
  }

  async function checkServicePorts(repoId) {
    const tasks = state.tasksByRepo[repoId] || [];
    for (const t of tasks) {
      if (t.kind === "service" && t.port > 0) {
        try {
          state.portChecks[`${repoId}:${t.port}`] = await apiJson(`/api/guardian/port?port=${t.port}`);
        } catch (_) {
        }
      }
    }
  }

  async function refreshGuardianAndStatus() {
    try {
      const [g, st] = await Promise.all([
        apiJson("/api/guardian/status"),
        apiJson("/api/status"),
      ]);
      state.guardian = g;
      state.sysStatus = st;
      const targetRepo = state.repo;
      if (targetRepo) {
        const sig = C.guardianServiceSignature(g, state.tasksByRepo[targetRepo]);
        if (sig !== state.lastPortCheckSigByRepo[targetRepo]) {
          await checkServicePorts(targetRepo);
          state.lastPortCheckSigByRepo[targetRepo] = sig;
        }
      }
      renderGuardianSection();
      renderStatus();
    } catch (_) {
    }
  }

  async function switchRepo(repoId) {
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
    state.searchMatches = null;
    $("treeSearch").value = "";
    renderBanner();

    const sess = C.loadRepoSession(localStorage, repoId);
    state.codeOpen = sess.codeOpen;
    state.file = "";
    state.fileData = null;
    state.outline = null;

    await Promise.all([
      refreshContext(repoId),
      loadDir(repoId, ""),
      refreshTasks(repoId),
    ]);
    if (!C.isLatestSeq(myRepoSeq, state.repoSeq)) return;

    if (sess.activeFile) {
      const cur = sess.cursors[sess.activeFile] || { line: 1, col: 1 };
      await openFile(sess.activeFile, cur.line, cur.col, true);
    } else {
      const rootEntries = state.dirCache[`${repoId}:`] || [];
      const firstFile = rootEntries.find((e) => !e.dir);
      if (firstFile) {
        await openFile(firstFile.path, 1, 1, true);
      }
    }
    if (!C.isLatestSeq(myRepoSeq, state.repoSeq)) return;
    renderAll();
  }

  async function resolveRepoFilePath(rawFile, repoId) {
    const targetRepo = repoId || state.repo;
    if (!rawFile || !targetRepo) return rawFile;
    if (rawFile.includes("/")) return rawFile;
    try {
      const res = await apiJson(`/api/files/search?repo=${encodeURIComponent(targetRepo)}&mode=name&q=${encodeURIComponent(rawFile)}&limit=10`);
      const matches = res.matches || [];
      const exactName = matches.find((m) => m.path === rawFile || m.path.endsWith("/" + rawFile));
      return exactName ? exactName.path : (matches[0] ? matches[0].path : rawFile);
    } catch (_) {
      return rawFile;
    }
  }

  async function openFile(rawPath, line, col, silentNotFound) {
    if (!state.repo || !rawPath) return;
    if (state.dirty && rawPath !== state.file && !confirm("Hay cambios sin guardar. ¿Descartarlos?")) {
      return;
    }
    const myFileSeq = ++state.fileSeq;
    const myRepoId = state.repo;
    const isStale = () => !C.isLatestSeq(myFileSeq, state.fileSeq) || myRepoId !== state.repo;
    let targetPath = rawPath;
    try {
      const data = await apiJson(`/api/files/read?repo=${encodeURIComponent(myRepoId)}&path=${encodeURIComponent(targetPath)}`);
      if (isStale()) return;
      await applyLoadedFile(data, line, col, myFileSeq, myRepoId);
    } catch (err) {
      if (isStale()) return;
      if (err.status === 404 && !rawPath.includes("/")) {
        const resolved = await resolveRepoFilePath(rawPath, myRepoId);
        if (isStale()) return;
        if (resolved && resolved !== rawPath) {
          try {
            const data2 = await apiJson(`/api/files/read?repo=${encodeURIComponent(myRepoId)}&path=${encodeURIComponent(resolved)}`);
            if (isStale()) return;
            await applyLoadedFile(data2, line, col, myFileSeq, myRepoId);
            return;
          } catch (e2) {
            if (isStale()) return;
            if (!silentNotFound) setBanner(`No se pudo abrir ${rawPath}: ${e2.message}`, myRepoId);
          }
        }
      }
      if (isStale()) return;
      if (!silentNotFound) {
        setBanner(`No se pudo abrir ${rawPath}: ${err.message}`, myRepoId);
      }
    }
  }

  async function applyLoadedFile(data, line, col, myFileSeq, myRepoId) {
    const expectedRepo = myRepoId || state.repo;
    if (myFileSeq != null && (!C.isLatestSeq(myFileSeq, state.fileSeq) || expectedRepo !== state.repo)) {
      return;
    }
    state.docView = null;
    state.file = data.path;
    state.fileData = {
      path: data.path,
      mtime: data.mtime,
      encoding: data.encoding,
      eol: data.eol,
      lines: String(data.content || "").split("\n"),
    };
    const sess = C.loadRepoSession(localStorage, expectedRepo);
    const savedCur = sess.cursors[data.path];
    state.hlLine = line && line > 0 ? line : (savedCur ? savedCur.line : 1);
    state.col = col && col > 0 ? col : (savedCur ? savedCur.col : 1);
    state.codeOpen = true;
    state.editMode = false;
    state.dirty = false;
    state.diskChanged = false;
    state.confirmOverwrite = false;
    state.outlineOpen = false;
    state.outline = null;
    saveCurrentSession();
    renderLayout();
    renderTreeSection();
    renderCode();
    scrollCodeToLine(state.hlLine);

    if (data.path.toLowerCase().endsWith(".java")) {
      try {
        const outline = await apiJson(`/api/nav/outline?repo=${encodeURIComponent(expectedRepo)}&file=${encodeURIComponent(data.path)}`);
        if ((myFileSeq != null && !C.isLatestSeq(myFileSeq, state.fileSeq)) || expectedRepo !== state.repo) {
          return;
        }
        state.outline = outline;
        if (state.file === data.path && !state.docView) {
          updateCodeBreadcrumbSymbol();
          if (state.outlineOpen) {
            renderCode();
          }
        }
      } catch (_) {
      }
    }
  }

  function openDoc(kind) {
    if (state.dirty && !confirm("Hay cambios sin guardar en el fichero. ¿Descartarlos?")) {
      return;
    }
    state.fileSeq++;
    state.docView = kind;
    state.hlLine = 1;
    state.col = 1;
    state.codeOpen = true;
    state.editMode = false;
    state.dirty = false;
    state.diskChanged = false;
    state.confirmOverwrite = false;
    state.outlineOpen = false;
    renderLayout();
    renderTreeSection();
    renderCenter();
    renderCode();
  }

  function activeDocObject() {
    const ctx = currentContext();
    if (state.docView === "global") {
      return {
        readOnly: true,
        title: "global.md · instrucciones globales",
        lines: String(ctx.globalInstructions || "(vacío)").split("\n"),
      };
    }
    if (state.docView === "repo") {
      return {
        readOnly: true,
        title: `instrucciones.md · reglas de ${state.repo}`,
        lines: String(ctx.repoInstructions || "(vacío)").split("\n"),
      };
    }
    if (state.docView === "handoff") {
      return {
        readOnly: true,
        title: `handoff.md · memoria de ${state.repo}`,
        lines: String(ctx.handoff || "").split("\n"),
      };
    }
    if (!state.fileData) return null;
    return {
      readOnly: false,
      title: state.fileData.path,
      lines: state.fileData.lines,
    };
  }

  function outlineSymbolsList() {
    if (!state.outline) return [];
    const filePath = state.outline.file || state.file || "";
    const items = [];
    for (const t of state.outline.types || []) {
      items.push({ file: t.file || filePath, name: t.simpleName, kind: C.formatOutlineKind(t.kind), line: t.line });
    }
    for (const m of state.outline.methods || []) {
      items.push({ file: m.file || filePath, name: m.name, kind: "Método", line: m.startLine });
    }
    items.sort((a, b) => a.line - b.line);
    return items;
  }

  function activeSymbolName(line) {
    const list = outlineSymbolsList();
    if (!list.length) return "";
    let cur = list[0];
    for (const s of list) {
      if (s.line <= line) cur = s;
    }
    return cur.name;
  }

  function scrollCodeToLine(line) {
    const wrap = $("codeWrap");
    if (!wrap) return;
    const row = wrap.querySelector(`.cline[data-line="${line}"]`);
    if (row) {
      row.scrollIntoView({ block: "center", behavior: "auto" });
    }
  }

  async function saveActive(force) {
    if (state.docView || !state.fileData) return;
    const content = state.editMode ? $("codeEdit").value : state.fileData.lines.join("\n");
    const q = `repo=${encodeURIComponent(state.repo)}&path=${encodeURIComponent(state.fileData.path)}`
      + `&expectedMtime=${encodeURIComponent(state.fileData.mtime)}`
      + `&force=${force ? "true" : "false"}`;
    try {
      const res = await apiJson(`/api/files/write?${q}`, {
        method: "PUT",
        headers: { "Content-Type": "text/plain; charset=utf-8" },
        body: content,
      });
      state.fileData.mtime = res.mtime;
      state.fileData.encoding = res.encoding;
      state.fileData.eol = res.eol;
      state.fileData.lines = content.replace(/\r\n/g, "\n").split("\n");
      state.dirty = false;
      state.diskChanged = false;
      state.confirmOverwrite = false;
      setBanner("");
      renderCode();
    } catch (err) {
      if (err.status === 409) {
        state.diskChanged = true;
        state.confirmOverwrite = false;
        state.actualMtime = err.data && err.data.actualMtime ? err.data.actualMtime : state.fileData.mtime;
        renderCode();
        return;
      }
      setBanner(`Error guardando fichero: ${err.message}`);
    }
  }

  async function goToDefinition() {
    if (state.docView || !state.fileData) return;
    if (!state.fileData.path.toLowerCase().endsWith(".java")) return;
    try {
      const q = `repo=${encodeURIComponent(state.repo)}&file=${encodeURIComponent(state.fileData.path)}&line=${state.hlLine}&column=${state.col}`;
      const res = await apiJson(`/api/nav/definition?${q}`);
      const cands = res.candidates || [];
      if (cands.length === 1) {
        await openFile(cands[0].file, cands[0].line, 1);
        return;
      }
      if (cands.length > 1) {
        state.palMode = "custom";
        state.palItemsCustom = cands.map((c) => ({
          label: `${c.qualifiedName || c.signature}`,
          hint: `${C.formatOutlineKind(c.kind)} · ${C.trimLeftPath(c.file)}:${c.line}`,
          title: `${c.file}:${c.line}`,
          act: () => openFile(c.file, c.line, 1),
        }));
        openPalette("", "custom");
        return;
      }
      await showUsages();
    } catch (err) {
      setBanner(`Definición: ${err.message}`);
    }
  }

  async function showUsages(explicitWord) {
    if (state.docView || !state.fileData) return;
    const lineText = state.fileData.lines[state.hlLine - 1] || "";
    const word = explicitWord || C.identifierAt(lineText, state.col) || activeSymbolName(state.hlLine);
    if (!word) return;
    try {
      const q = `repo=${encodeURIComponent(state.repo)}&name=${encodeURIComponent(word)}&limit=100`;
      const res = await apiJson(`/api/nav/usages?${q}`);
      const usages = res.usages || [];
      state.palMode = "custom";
      state.palItemsCustom = usages.map((u) => ({
        label: u.snippet || word,
        hint: `${C.trimLeftPath(u.file)}:${u.line}`,
        title: `${u.file}:${u.line} — ${u.snippet || ""}`,
        act: () => openFile(u.file, u.line, u.column || 1),
      }));
      openPalette("", "custom");
    } catch (err) {
      setBanner(`Usos: ${err.message}`);
    }
  }

  async function sendChat() {
    const repoId = state.repo;
    const input = $("chatInput");
    const text = input.value.trim();
    if (!repoId || !text) return;
    if (state.activeAskByRepo[repoId]) {
      setBanner("Ya hay una consulta en curso para este repositorio (409).");
      return;
    }
    const write = $("writeModeChk").checked;
    setBanner("");
    try {
      const res = await apiJson(`/api/agent/ask?repo=${encodeURIComponent(repoId)}&write=${write ? "true" : "false"}`, {
        method: "POST",
        headers: { "Content-Type": "text/plain; charset=utf-8" },
        body: text,
      });
      input.value = "";
      input.style.height = "auto";
      state.activeAskByRepo[repoId] = {
        runId: res.runId,
        promptText: text,
        offset: 0,
        streamText: "",
        kind: "ask",
      };
      renderCenter();
      scrollChatBottom();
      pollAgentRun(repoId, res.runId);
    } catch (err) {
      setBanner(err.status === 409 ? `Ocupado (409): ${err.message}` : `Error: ${err.message}`);
    }
  }

  async function triggerHandoffUpdate() {
    const repoId = state.repo;
    if (!repoId) return;
    setBanner("");
    try {
      const res = await apiJson(`/api/handoff/update?repo=${encodeURIComponent(repoId)}`, { method: "POST" });
      state.activeAskByRepo[repoId] = {
        runId: res.runId,
        promptText: "",
        offset: 0,
        streamText: "",
        kind: "handoff-update",
      };
      renderCenter();
      scrollChatBottom();
      pollAgentRun(repoId, res.runId);
    } catch (err) {
      setBanner(err.status === 409 ? `Ocupado (409): ${err.message}` : `Error al cerrar tarea: ${err.message}`);
    }
  }

  async function cancelActiveAsk() {
    const repoId = state.repo;
    const active = state.activeAskByRepo[repoId];
    if (!active) return;
    try {
      await apiJson(`/api/agent/runs/${encodeURIComponent(active.runId)}/cancel`, { method: "POST" });
    } catch (err) {
      setBanner(`No se pudo cancelar: ${err.message}`);
    }
  }

  function appendLiveAgentChunk(repoId, chunk, wasTruncated) {
    if (repoId !== state.repo) return;
    const active = state.activeAskByRepo[repoId];
    if (!active) return;
    const cl = $("chatList");
    const pre = $("liveStreamPre");
    const wait = $("liveStreamWait");
    if (!cl || !pre) {
      renderCenter();
      scrollChatBottom();
      return;
    }
    const atBottom = C.isScrolledNearBottom(cl.scrollTop, cl.clientHeight, cl.scrollHeight);
    if (wait) wait.classList.add("hidden");
    pre.classList.remove("hidden");
    if (wasTruncated) {
      pre.innerHTML = C.renderMessageTextWithRefs(active.streamText);
    } else if (chunk) {
      pre.insertAdjacentHTML("beforeend", C.renderMessageTextWithRefs(chunk));
    }
    if (atBottom) {
      cl.scrollTop = cl.scrollHeight;
    }
  }

  async function pollAgentRun(repoId, runId) {
    const active = state.activeAskByRepo[repoId];
    if (!active || active.runId !== runId) return;
    try {
      const snap = await apiJson(`/api/agent/runs/${encodeURIComponent(runId)}/output?offset=${active.offset}`);
      let bounded = { text: active.streamText, truncated: false, appended: "" };
      if (snap.text) {
        bounded = C.appendBoundedText(active.streamText, snap.text, C.MAX_LIVE_STREAM_CHARS);
        active.streamText = bounded.text;
      }
      active.offset = snap.nextOffset;
      if (snap.done) {
        delete state.activeAskByRepo[repoId];
        if (snap.status === "cancelled") {
          setBanner("Ejecución cancelada.", repoId);
        } else {
          const errBanner = C.formatAgentErrorBanner(snap);
          if (errBanner) {
            setBanner(errBanner, repoId);
          }
        }
        await refreshContext(repoId);
        if (repoId === state.repo) {
          renderCenter();
          scrollChatBottom();
        }
        return;
      }
      if (repoId === state.repo && snap.text) {
        appendLiveAgentChunk(repoId, snap.text, bounded.truncated);
      }
      setTimeout(() => pollAgentRun(repoId, runId), 500);
    } catch (err) {
      delete state.activeAskByRepo[repoId];
      setBanner(`Error leyendo salida del agente: ${err.message}`, repoId);
      if (repoId === state.repo) {
        renderCenter();
      }
    }
  }

  async function startNewChat() {
    if (!state.repo) return;
    try {
      await apiJson(`/api/agent/chat/new?repo=${encodeURIComponent(state.repo)}`, { method: "POST" });
      await refreshContext(state.repo);
      setBanner("");
    } catch (err) {
      setBanner(`Nuevo chat: ${err.message}`);
    }
  }

  async function decideHandoff(apply) {
    const repoId = state.repo;
    if (!repoId) return;
    try {
      const endpoint = apply ? "/api/handoff/pending/apply" : "/api/handoff/pending/discard";
      await apiJson(`${endpoint}?repo=${encodeURIComponent(repoId)}`, { method: "POST" });
      state.diffDecisionByRepo[repoId] = apply ? "applied" : "discarded";
      state.diffExpanded = false;
      await refreshContext(repoId);
      renderTop();
      renderCenter();
      if (state.docView === "handoff") {
        renderCode();
      }
    } catch (err) {
      setBanner(`Error handoff: ${err.message}`);
    }
  }

  async function runTask(taskName) {
    const repoId = state.repo;
    if (!repoId) return;
    const args = C.parseTaskArgs($("runArgs").value);
    const params = new URLSearchParams({ repo: repoId, task: taskName });
    for (const a of args) {
      params.append("arg", a);
    }
    const def = (state.tasksByRepo[repoId] || []).find((t) => t.name === taskName);
    if (def && def.kind === "service" && state.assignedPortByRepo[repoId]) {
      params.set("portAuto", "true");
    }
    try {
      const res = await apiJson(`/api/tasks/run?${params.toString()}`, { method: "POST" });
      state.activeTaskByRepo[repoId] = {
        runId: res.runId,
        task: taskName,
        kind: res.kind,
        queued: res.queued,
        status: res.status,
        message: res.message || (res.queued ? `En cola (${res.lockHolder})` : `${taskName} iniciado`),
        offset: 0,
        log: "",
        done: false,
        pollErrors: 0,
      };
      renderTaskRunStatus();
      await refreshGuardianAndStatus();
      pollTaskRun(repoId, res.runId);
    } catch (err) {
      state.activeTaskByRepo[repoId] = {
        runId: "",
        task: taskName,
        kind: "",
        queued: false,
        status: "failed",
        message: err.message,
        offset: 0,
        log: "",
        done: true,
        pollErrors: 0,
      };
      renderTaskRunStatus();
    }
  }

  async function pollTaskRun(repoId, runId) {
    const st = state.activeTaskByRepo[repoId];
    if (!st || st.runId !== runId) return;
    try {
      const snap = await apiJson(`/api/tasks/runs/${encodeURIComponent(runId)}/output?offset=${st.offset}`);
      st.pollErrors = 0;
      st.queued = snap.queued;
      st.status = snap.status;
      st.done = snap.done;
      const bounded = C.appendBoundedText(st.log, snap.text || "", C.MAX_LIVE_STREAM_CHARS);
      st.log = bounded.text;
      st.offset = snap.nextOffset;
      if (snap.queued) {
        st.message = snap.message || "En cola";
      } else if (!snap.done) {
        st.message = `${snap.task}${snap.port > 0 ? ` :${snap.port}` : ""} (PID ${snap.pid || "…"})`;
      } else {
        st.message = snap.status === "completed"
          ? `${snap.task} terminado (0)`
          : `${snap.task} ${snap.status} (${snap.exitCode})`;
      }
      if (repoId === state.repo) {
        renderTaskRunStatus(snap.text || "", bounded.truncated);
      }
      if (!snap.done) {
        setTimeout(() => pollTaskRun(repoId, runId), 500);
      } else {
        await refreshGuardianAndStatus();
      }
    } catch (err) {
      st.pollErrors = (st.pollErrors || 0) + 1;
      if (C.shouldAbortPolling(st.pollErrors, 5)) {
        st.done = true;
        st.queued = false;
        st.status = "error";
        st.message = `Error consultando tarea tras ${st.pollErrors} intentos: ${err.message}`;
        if (repoId === state.repo) {
          renderTaskRunStatus();
        }
        return;
      }
      const delay = C.computePollBackoffMs(st.pollErrors, 500, 8000);
      st.message = `Error de red (${st.pollErrors}/5), reintentando en ${delay} ms…`;
      if (repoId === state.repo) {
        renderTaskRunStatus();
      }
      setTimeout(() => pollTaskRun(repoId, runId), delay);
    }
  }

  async function stopCurrentTask() {
    const repoId = state.repo;
    const active = state.activeTaskByRepo[repoId];
    if (!active || !active.runId) return;
    try {
      await apiJson(`/api/tasks/stop?runId=${encodeURIComponent(active.runId)}`, { method: "POST" });
      await refreshGuardianAndStatus();
    } catch (err) {
      setBanner(`Parar tarea: ${err.message}`);
    }
  }

  function renderTop() {
    document.title = state.repo ? `IdeFalso — ${state.repo}` : "IdeFalso";
    $("repoTabs").innerHTML = state.repos.map((r) => {
      const active = r.id === state.repo ? "active" : "";
      const dot = r.pendingHandoff ? '<span class="dot" aria-label="Propuesta pendiente"></span>' : "";
      const title = `${r.id} · JDK ${r.jdk} · ${r.branch}`;
      return `<button class="tab ${active}" data-repo="${C.escapeHtml(r.id)}" type="button" title="${C.escapeHtml(title)}">`
        + `<span class="tab-name">${C.escapeHtml(r.id)}</span>`
        + `<span class="jdk">JDK ${C.escapeHtml(r.jdk)}</span>${dot}</button>`;
    }).join("");
  }

  function renderLayout() {
    const ov = isOverlayMode();
    const showLeft = ov ? state.leftOverlayOpen : state.leftDockedOpen;
    $("paneLeft").classList.toggle("hidden", !showLeft);
    $("paneLeft").classList.toggle("drawer", ov && showLeft);
    $("leftRail").classList.toggle("hidden", !ov && showLeft);
    $("leftScrim").classList.toggle("hidden", !(ov && showLeft));
    $("paneCode").classList.toggle("hidden", !state.codeOpen);
    $("paneCenter").classList.toggle("full", !state.codeOpen);
    $("reopenCodeBtn").classList.toggle("hidden", state.codeOpen);
  }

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
        html += `<button class="titem ${active}" data-file="${C.escapeHtml(e.path)}" type="button" style="padding-left:${pad}px" title="${C.escapeHtml(e.path)}">`
          + `<span class="titem-l"><span class="titem-name">${C.escapeHtml(e.name)}</span></span>`
          + `<span class="titem-ext mono">${C.escapeHtml(ext)}</span></button>`;
      }
    }
    return html;
  }

  function renderLeftHeaders() {
    $("togFilesLbl").textContent = `${state.secOpen.files ? "▾" : "▸"} Ficheros`;
    $("togTasksLbl").textContent = `${state.secOpen.tasks ? "▾" : "▸"} Tareas${state.repo ? " · " + state.repo : ""}`;
    $("togGuardLbl").textContent = `${state.secOpen.guard ? "▾" : "▸"} Guardián de JVM`;
    $("bodyFiles").classList.toggle("hidden", !state.secOpen.files);
    $("secFiles").classList.toggle("grow", state.secOpen.files);
    $("bodyTasks").classList.toggle("hidden", !state.secOpen.tasks);
    $("bodyGuard").classList.toggle("hidden", !state.secOpen.guard);
  }

  function renderTreeSection() {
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
  }

  function renderTaskButtons() {
    const tasks = state.tasksByRepo[state.repo] || [];
    $("taskBtns").innerHTML = tasks.length
      ? tasks.map((t) => `<button data-task="${C.escapeHtml(t.name)}" type="button" title="${C.escapeHtml(t.cmd || t.steps.join(","))}">${C.escapeHtml(t.name)}</button>`).join("")
      : `<span class="task-msg">(sin tareas en tareas.properties)</span>`;
  }

  function renderTaskRunStatus(appendedChunk, wasTruncated) {
    const activeTask = state.activeTaskByRepo[state.repo];
    const running = activeTask && !activeTask.done;
    $("stopTaskBtn").classList.toggle("hidden", !running);
    if (running) {
      $("stopTaskBtn").textContent = `Parar ${activeTask.task}`;
    }
    $("taskFeedback").textContent = activeTask ? activeTask.message : "Listo";
    const logEl = $("taskLog");
    if (activeTask && activeTask.log) {
      const wasHidden = logEl.classList.contains("hidden");
      if (wasHidden) {
        logEl.classList.remove("hidden");
      }
      const sameRun = logEl.dataset.repo === state.repo && logEl.dataset.runId === (activeTask.runId || "");
      const atBottom = wasHidden || !sameRun || C.isScrolledNearBottom(logEl.scrollTop, logEl.clientHeight, logEl.scrollHeight);
      if (sameRun && !wasTruncated && appendedChunk) {
        logEl.appendChild(document.createTextNode(appendedChunk));
      } else if (!sameRun || wasTruncated || appendedChunk === undefined) {
        logEl.textContent = activeTask.log;
        logEl.dataset.repo = state.repo;
        logEl.dataset.runId = activeTask.runId || "";
      }
      if (atBottom) {
        logEl.scrollTop = logEl.scrollHeight;
      }
    } else {
      logEl.textContent = "";
      delete logEl.dataset.repo;
      delete logEl.dataset.runId;
      logEl.classList.add("hidden");
    }
  }

  function renderLeft() {
    renderLeftHeaders();
    renderTreeSection();
    renderTaskButtons();
    renderTaskRunStatus();
    renderGuardianSection();
  }

  function renderGuardianSection() {
    const g = state.guardian;
    if (!g) {
      $("guardianList").innerHTML = `<div class="g-row"><span>Cargando estado…</span></div>`;
      return;
    }
    const rows = [];
    if (g.lock) {
      rows.push(`<div class="g-row"><span>Build en curso · ${C.escapeHtml(g.lock.repo)} · PID ${g.lock.pid}</span></div>`);
    }
    for (const m of g.externalMavenBuilds || []) {
      rows.push(`<div class="g-row"><span>Maven externo · PID ${m.pid}</span></div>`);
    }
    (g.queue || []).forEach((q, idx) => {
      rows.push(`<div class="g-row"><span>En cola · ${C.escapeHtml(q.repo)} ${C.escapeHtml(q.task)} · puesto ${idx + 1}</span></div>`);
    });
    for (const s of g.services || []) {
      rows.push(`<div class="g-row"><span>Servicio · ${C.escapeHtml(s.repo)} · :${s.port} · PID ${s.pid} · <span class="st-ok">Activo</span></span></div>`);
    }

    const svcTask = (state.tasksByRepo[state.repo] || []).find((t) => t.kind === "service" && t.port > 0);
    if (svcTask) {
      const chk = state.portChecks[`${state.repo}:${svcTask.port}`];
      const assigned = state.assignedPortByRepo[state.repo];
      if (chk && chk.occupied && !assigned) {
        rows.push(`<div class="g-row warn"><span>:${chk.port} ocupado. Propuesto :${chk.proposedPort}</span>`
          + `<button class="btn-sm" id="usePortBtn" data-port="${chk.proposedPort}" type="button">Usar :${chk.proposedPort}</button></div>`);
      } else if (assigned) {
        rows.push(`<div class="g-row"><span>Puerto asignado :${assigned}</span><span class="st-ok">Activo</span></div>`);
      } else if (chk && !chk.occupied) {
        rows.push(`<div class="g-row"><span>Puerto :${chk.port} libre</span><span class="st-ok">Activo</span></div>`);
      }
    }

    if (!rows.length) {
      rows.push(`<div class="g-row"><span>Sin builds ni servicios activos</span><span class="st-ok">Libre</span></div>`);
    }
    $("guardianList").innerHTML = rows.join("");
  }

  function renderHandoffCardHtml() {
    const pend = currentPending();
    const dec = state.diffDecisionByRepo[state.repo];
    if (!pend.pending && !dec) return "";

    if (!pend.pending && dec) {
      const msg = dec === "applied" ? "handoff.md actualizado" : "Propuesta descartada";
      return `<div class="hcard done" id="handoffCard"><span style="color:var(--fg2);font-size:12px">${msg}</span><button class="btn-ghost btn-sm" id="viewHandoffBtn" type="button">Ver</button></div>`;
    }

    const card = C.buildHandoffCardModel(pend, state.diffExpanded);
    const rowsHtml = card.shown.map((d) =>
      `<div class="dline ${d.type}"><span class="dln">${d.ln}</span><span class="dsg">${d.type === "add" ? "+" : d.type === "del" ? "-" : " "}</span><span>${C.escapeHtml(d.text)}</span></div>`
    ).join("");
    const apPrimary = !$("chatInput").value.trim();

    return `<div class="hcard" id="handoffCard">`
      + `<div class="hcard-h"><span class="hcard-t">Cambio propuesto en handoff.md · sección «${C.escapeHtml(card.section)}»</span><span class="tag">Pendiente</span></div>`
      + (card.notice ? `<p class="hcard-note">${C.escapeHtml(card.notice)}</p>` : "")
      + (card.deletionWarning ? `<p class="hcard-warn">${C.escapeHtml(card.deletionWarning)}</p>` : "")
      + `<div class="diff-box">${rowsHtml}</div>`
      + (card.extra > 0 ? `<button class="btn-ghost btn-sm" id="moreDiffBtn" type="button">ver ${card.extra} más</button>` : "")
      + `<div class="hcard-f"><div class="hcard-acts">`
      + `<button class="${apPrimary ? "btn-p" : ""}" id="applyDiff" type="button">Aplicar</button>`
      + `<button id="discardDiff" type="button">Descartar</button>`
      + `</div><button class="btn-ghost btn-sm" id="viewHandoffBtn" type="button">Ver handoff completo</button></div></div>`;
  }

  function syncPrimaryButtons() {
    const active = state.activeAskByRepo[state.repo];
    const pend = currentPending().pending;
    const hasIn = $("chatInput").value.trim().length > 0;
    $("sendBtn").classList.toggle("btn-p", !active && (!pend || hasIn));
    $("sendBtn").disabled = Boolean(active);
    $("cancelAskBtn").classList.toggle("hidden", !active);
    $("closeTaskBtn").disabled = Boolean(active);
    const ap = $("applyDiff");
    if (ap) ap.classList.toggle("btn-p", pend && !hasIn);
  }

  function checkStickyHandoff() {
    const card = $("handoffCard");
    if (!currentPending().pending || !card) {
      $("stickyHandoff").classList.add("hidden");
      return;
    }
    const cr = card.getBoundingClientRect();
    const lr = $("chatList").getBoundingClientRect();
    $("stickyHandoff").classList.toggle("hidden", !(cr.bottom < lr.top + 8 || cr.top > lr.bottom - 8));
  }

  function renderCenter() {
    const ctx = currentContext();
    const pend = currentPending().pending;
    const gTitle = `${ctx.globalUpdatedAt ? ctx.globalUpdatedAt + "\n" : ""}${String(ctx.globalInstructions || "").split("\n").slice(0, 3).join("\n")}`;
    const rTitle = `${ctx.repoInstructionsUpdatedAt ? ctx.repoInstructionsUpdatedAt + "\n" : ""}${String(ctx.repoInstructions || "").split("\n").slice(0, 3).join("\n")}`;
    const hTitle = `${ctx.handoffUpdatedAt ? ctx.handoffUpdatedAt + "\n" : ""}${String(ctx.handoff || "").split("\n").slice(0, 3).join("\n")}`;

    $("instChips").innerHTML = `
      <button class="ichip ${state.docView === "global" ? "active" : ""}" data-doc="global" type="button" title="${C.escapeHtml(gTitle)}">global.md</button>
      <button class="ichip ${state.docView === "repo" ? "active" : ""}" data-doc="repo" type="button" title="${C.escapeHtml(rTitle)}">instrucciones.md</button>
      <button class="ichip ${state.docView === "handoff" ? "active" : ""}" data-doc="handoff" type="button" title="${C.escapeHtml(hTitle)}">handoff.md${pend ? '<span class="dot" aria-label="Propuesta pendiente"></span>' : ""}</button>`;

    const modelName = ctx.model || (currentRepoObj() && currentRepoObj().model) || "";
    $("agentModel").textContent = modelName;
    $("agentModel").title = modelName;

    const turns = ctx.chat || [];
    const active = state.activeAskByRepo[state.repo];
    const cardHtml = renderHandoffCardHtml();
    const blocks = [];

    turns.forEach((t, idx) => {
      const isLast = idx === turns.length - 1 && !active;
      blocks.push(`<div class="msg user"><div class="msg-role">Usuario</div><p class="msg-body">${C.renderMessageTextWithRefs(t.user)}</p></div>`);
      blocks.push(`<div class="msg agent"><div class="msg-role">Agente</div><p class="msg-body">${C.renderMessageTextWithRefs(t.assistant)}</p>${isLast ? cardHtml : ""}</div>`);
    });

    if (active) {
      if (active.promptText) {
        blocks.push(`<div class="msg user"><div class="msg-role">Usuario</div><p class="msg-body">${C.renderMessageTextWithRefs(active.promptText)}</p></div>`);
      }
      const label = active.kind === "handoff-update" ? "Actualizando handoff…" : "Agente ejecutando…";
      const hasStream = Boolean(active.streamText);
      const liveBody = `<pre class="stream-pre${hasStream ? "" : " hidden"}" id="liveStreamPre">${hasStream ? C.renderMessageTextWithRefs(active.streamText) : ""}</pre>`
        + `<p class="msg-body${hasStream ? " hidden" : ""}" id="liveStreamWait" style="color:var(--fg2)">Esperando salida…</p>`;
      blocks.push(`<div class="msg agent"><div class="msg-role"><span>${label}</span></div>${liveBody}</div>`);
    } else if (turns.length === 0 && cardHtml) {
      blocks.push(`<div class="msg agent"><div class="msg-role">Handoff</div>${cardHtml}</div>`);
    }

    if (blocks.length === 0) {
      blocks.push(`<div class="chat-empty">Sin mensajes en esta conversación. Escribe una pregunta o usa «Ir a… Ctrl+K».</div>`);
    }

    $("chatList").innerHTML = `<div class="chat-inner">${blocks.join("")}</div>`;
    syncPrimaryButtons();
    checkStickyHandoff();
  }

  function updateCodeBreadcrumbSymbol() {
    if (state.docView || !state.fileData) return;
    const crumbs = $("edCrumbs");
    if (!crumbs) return;
    const sym = activeSymbolName(state.hlLine);
    let sep = crumbs.querySelector(".crumb-sep");
    let btn = $("outlineBtn");
    if (sym) {
      if (!sep) {
        sep = document.createElement("span");
        sep.className = "crumb-sep";
        sep.textContent = "›";
        crumbs.appendChild(sep);
      }
      if (!btn) {
        btn = document.createElement("button");
        btn.className = "crumb-sym";
        btn.id = "outlineBtn";
        btn.type = "button";
        btn.title = "Esquema del fichero (Ctrl+Shift+O)";
        crumbs.appendChild(btn);
      }
      btn.textContent = `${sym} ▾`;
    } else {
      if (sep) sep.remove();
      if (btn) btn.remove();
    }
  }

  function renderOutlinePop() {
    const doc = activeDocObject();
    const syms = outlineSymbolsList();
    const pop = $("outlinePop");
    if (!pop) return;
    const show = Boolean(doc && !doc.readOnly && state.outlineOpen && syms.length);
    pop.classList.toggle("hidden", !show);
    if (show) {
      pop.innerHTML = syms.map((s) =>
        `<button class="op-item ${s.line === state.hlLine ? "active" : ""}" data-line="${s.line}" type="button" role="menuitem">`
        + `<span class="mono">${C.escapeHtml(s.name)}</span><span class="pal-r">${C.escapeHtml(s.kind)} :${s.line}</span></button>`
      ).join("");
    }
  }

  function moveCodeHighlight(newLine) {
    if (newLine > 0) {
      state.hlLine = newLine;
    }
    const wrap = $("codeWrap");
    if (wrap) {
      const prev = wrap.querySelector(".cline.hl");
      if (prev) prev.classList.remove("hl");
      const next = wrap.querySelector(`.cline[data-line="${state.hlLine}"]`);
      if (next) next.classList.add("hl");
    }
    state.outlineOpen = false;
    const pop = $("outlinePop");
    if (pop) pop.classList.add("hidden");
    updateCodeBreadcrumbSymbol();
    const cs = $("cursorStatus");
    if (cs) cs.textContent = `Ln ${state.hlLine}, Col ${state.col}`;
  }

  function jumpToLineInActiveCode(line) {
    state.hlLine = line;
    state.col = 1;
    state.codeOpen = true;
    saveCurrentSession();
    renderLayout();
    if (!state.docView && !state.editMode && $("codeWrap").querySelector(".cline")) {
      moveCodeHighlight(line);
    } else {
      renderCode();
    }
    scrollCodeToLine(line);
  }

  function renderCode() {
    const doc = activeDocObject();
    if (!doc) {
      $("edCrumbs").innerHTML = `<span class="crumb-dir">Ningún fichero abierto</span>`;
      $("dirtyPill").classList.add("hidden");
      $("diskBar").classList.add("hidden");
      $("editBtn").classList.add("hidden");
      $("saveBtn").classList.add("hidden");
      $("outlinePop").classList.add("hidden");
      $("codeWrap").classList.remove("hidden");
      $("codeEdit").classList.add("hidden");
      $("codeWrap").innerHTML = `<div class="pal-empty">Selecciona un fichero en el panel lateral o pulsa Ctrl+K.</div>`;
      renderStatus();
      return;
    }

    $("editBtn").classList.toggle("hidden", doc.readOnly);
    $("saveBtn").classList.toggle("hidden", doc.readOnly);

    if (state.docView) {
      $("edCrumbs").innerHTML = `<span class="crumb-file" title="${C.escapeHtml(doc.title)}">${C.escapeHtml(doc.title)}</span>`;
    } else {
      const parts = doc.title.split("/");
      const name = parts.pop();
      const dir = parts.length > 1 ? `…/${parts[parts.length - 1]}/` : (parts.length ? `${parts[0]}/` : "");
      const sym = activeSymbolName(state.hlLine);
      $("edCrumbs").innerHTML = `${dir ? `<span class="crumb-dir" title="${C.escapeHtml(doc.title)}">${C.escapeHtml(dir)}</span>` : ""}`
        + `<span class="crumb-file" title="${C.escapeHtml(doc.title)}">${C.escapeHtml(name)}</span>`
        + (sym ? `<span class="crumb-sep">›</span><button class="crumb-sym" id="outlineBtn" type="button" title="Esquema del fichero (Ctrl+Shift+O)">${C.escapeHtml(sym)} ▾</button>` : "");
    }

    $("dirtyPill").classList.toggle("hidden", !state.dirty || doc.readOnly);
    $("diskBar").classList.toggle("hidden", !state.diskChanged || doc.readOnly);
    if (state.diskChanged) {
      $("diskBarMsg").textContent = state.confirmOverwrite
        ? "¿Sobrescribir los cambios en disco?"
        : "El fichero cambió en disco.";
      $("overwriteBtn").classList.toggle("hidden", state.confirmOverwrite);
      $("confirmOverwriteBtn").classList.toggle("hidden", !state.confirmOverwrite);
      $("cancelOverwriteBtn").classList.toggle("hidden", !state.confirmOverwrite);
    }

    $("editBtn").textContent = state.editMode ? "Lectura" : "Editar";
    renderOutlinePop();

    $("codeWrap").classList.toggle("hidden", state.editMode);
    $("codeWrap").classList.toggle("wrap", state.wrap);
    $("codeEdit").classList.toggle("hidden", !state.editMode || doc.readOnly);

    if (state.editMode && !doc.readOnly) {
      if ($("codeEdit").value !== doc.lines.join("\n") && !state.dirty) {
        $("codeEdit").value = doc.lines.join("\n");
      }
    } else {
      const rendered = C.renderCodeLines(doc.lines, state.docView ? "doc.md" : doc.title, state.hlLine);
      $("codeWrap").innerHTML = rendered.html;
    }
    renderStatus();
  }

  function renderStatus() {
    const r = currentRepoObj();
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
    $("statusLeft").innerHTML = parts.join("");

    const st = state.sysStatus;
    if (st) {
      $("ramStatus").textContent = `RAM ${C.formatBytesGb(st.ramFreeBytes)}/${C.formatBytesGb(st.ramTotalBytes)}`;
      $("jvmStatus").textContent = `JVM ${st.activeJvms}`;
      $("jvmStatus").title = `Servidor + ${st.managedActiveCount} tareas IdeFalso + ${st.externalJavaCount} ajenas`;
    }
    $("cursorStatus").textContent = `Ln ${state.hlLine}, Col ${state.col}`;
  }

  function getCommands() {
    return [
      { label: "Guardar fichero", hint: "Comando · Ctrl+S", act: () => saveActive(false) },
      { label: "Alternar ajuste de línea", hint: "Comando · Alt+Z", act: () => { state.wrap = !state.wrap; renderCode(); } },
      { label: "Alternar panel lateral", hint: "Comando · Ctrl+B", act: toggleLeft },
      { label: "Ir a símbolo en fichero (@)", hint: "Comando · Ctrl+Shift+O", keep: true, act: () => openPalette("@") },
      { label: "Ir a línea (:)", hint: "Comando · Ctrl+G", keep: true, act: () => openPalette(":") },
      { label: "Buscar texto en repo (?)", hint: "Comando", keep: true, act: () => openPalette("?") },
      { label: "Ir a definición", hint: "Comando · F12", act: goToDefinition },
      { label: "Buscar usos del símbolo", hint: "Comando · Mayús+F12", keep: true, act: () => showUsages() },
      { label: `Ejecutar build (${state.repo})`, hint: "Comando · Ctrl+Shift+B", act: () => runTask("build") },
      { label: `Ejecutar test (${state.repo})`, hint: "Comando", act: () => runTask("test") },
      { label: `Ejecutar run (${state.repo})`, hint: "Comando", act: () => runTask("run") },
      { label: "Enfocar entrada del agente", hint: "Comando · Ctrl+J", act: () => $("chatInput").focus() },
      { label: "Cerrar tarea (actualizar handoff)", hint: "Comando", act: triggerHandoffUpdate },
      { label: "Cancelar ejecución del agente", hint: "Comando", act: cancelActiveAsk },
      { label: "Nuevo chat", hint: "Comando", act: startNewChat },
      { label: "Alternar visor de código", hint: "Comando", act: () => { state.codeOpen = !state.codeOpen; saveCurrentSession(); renderLayout(); } },
      { label: "Alternar edición del fichero", hint: "Comando", act: toggleEditMode },
      { label: "Cambiar tema claro/oscuro", hint: "Comando", act: toggleTheme },
      { label: "Abrir sección Guardián de JVM", hint: "Comando", act: openGuardianSection },
      { label: "Atajos de teclado", hint: "Comando", keep: true, act: () => { state.palMode = "shortcuts"; state.palIdx = 0; $("palInput").value = ""; renderPalette(); } },
    ];
  }

  function localPaletteItems(raw) {
    const q0 = raw.trim().toLowerCase();
    if (state.palMode === "shortcuts") {
      return SHORTCUTS
        .filter(([l, k]) => !q0 || l.toLowerCase().includes(q0) || k.toLowerCase().includes(q0))
        .map(([l, k]) => ({ label: l, hint: k, act: () => {} }));
    }
    if (state.palMode === "custom") {
      return state.palItemsCustom.filter((it) => !q0 || it.label.toLowerCase().includes(q0) || it.hint.toLowerCase().includes(q0));
    }
    if (raw.startsWith(">")) {
      const q = raw.slice(1).trim().toLowerCase();
      return getCommands().filter((c) => !q || c.label.toLowerCase().includes(q) || c.hint.toLowerCase().includes(q));
    }
    if (raw.startsWith("@")) {
      const q = raw.slice(1).trim().toLowerCase();
      return outlineSymbolsList()
        .filter((s) => !q || s.name.toLowerCase().includes(q))
        .map((s) => ({
          label: s.name,
          hint: `${s.kind} · :${s.line}`,
          act: () => jumpToLineInActiveCode(s.line),
        }));
    }
    if (raw.startsWith(":")) {
      const n = Number.parseInt(raw.slice(1).trim(), 10);
      const doc = activeDocObject();
      const max = doc ? doc.lines.length : 1;
      return n >= 1 && n <= max
        ? [{ label: `Ir a la línea ${n}`, hint: `1–${max}`, act: () => jumpToLineInActiveCode(n) }]
        : [{ label: `Escribe un número de línea (1–${max})`, hint: `Actual :${state.hlLine}`, act: () => {} }];
    }

    const items = [];
    const sess = C.loadRepoSession(localStorage, state.repo);
    sess.openFiles.forEach((f, i) => {
      items.push({
        label: f.split("/").pop(),
        hint: `${i === 0 ? "Abierto" : "Reciente"} · ${C.trimLeftPath(f)}`,
        title: f,
        filePath: f,
        act: () => openFile(f),
      });
    });
    outlineSymbolsList().forEach((s) => {
      items.push({
        label: s.name,
        hint: `${s.kind} · :${s.line}`,
        symbol: { file: s.file, kind: s.kind, name: s.name, line: s.line },
        act: () => jumpToLineInActiveCode(s.line),
      });
    });
    state.repos.forEach((r) => {
      items.push({ label: r.id, hint: `Repo · JDK ${r.jdk}`, repo: r.id, act: () => switchRepo(r.id) });
    });
    getCommands().forEach((c) => items.push(c));
    return q0 ? items.filter((i) => i.label.toLowerCase().includes(q0) || i.hint.toLowerCase().includes(q0)) : items;
  }

  async function queryRemotePaletteItems(raw) {
    const seq = ++state.palAsyncSeq;
    const repoId = state.repo;
    if (!repoId) return;
    if (raw.startsWith("?")) {
      const q = raw.slice(1).trim();
      if (!q) {
        renderPaletteList([{ label: "Escribe texto para buscar en el repositorio…", hint: "?", act: () => {} }]);
        return;
      }
      try {
        const res = await apiJson(`/api/files/search?repo=${encodeURIComponent(repoId)}&mode=text&q=${encodeURIComponent(q)}&limit=40`);
        if (seq !== state.palAsyncSeq || !state.palette) return;
        renderPaletteList((res.matches || []).map((m) => ({
          label: m.snippet || m.path,
          hint: `${C.trimLeftPath(m.path)}:${m.line}`,
          title: `${m.path}:${m.line}`,
          act: () => openFile(m.path, m.line, 1),
        })));
      } catch (_) {}
      return;
    }

    const q = raw.trim();
    if (!q || q.startsWith(">") || q.startsWith("@") || q.startsWith(":") || state.palMode !== "normal") return;
    try {
      const [fileRes, symRes] = await Promise.all([
        apiJson(`/api/files/search?repo=${encodeURIComponent(repoId)}&mode=name&q=${encodeURIComponent(q)}&limit=25`),
        apiJson(`/api/nav/symbols?repo=${encodeURIComponent(repoId)}&q=${encodeURIComponent(q)}&limit=25`),
      ]);
      if (seq !== state.palAsyncSeq || !state.palette) return;
      const localItems = localPaletteItems(raw);
      const merged = C.mergePaletteItems(localItems, fileRes.matches || [], symRes, state.file).map((it) => {
        if (it.act) return it;
        if (it.target && it.target.type === "file") {
          return Object.assign({}, it, { act: () => openFile(it.target.file) });
        }
        if (it.target && it.target.type === "symbol") {
          return Object.assign({}, it, { act: () => openFile(it.target.file, it.target.line, 1) });
        }
        return it;
      });
      renderPaletteList(merged);
    } catch (_) {}
  }

  function renderPaletteList(list) {
    if (state.palIdx >= list.length) state.palIdx = 0;
    $("palList").innerHTML = list.length
      ? list.map((it, i) => `<button class="pal-item ${i === state.palIdx ? "sel" : ""}" data-idx="${i}" type="button"`
        + `${it.repo ? ` data-repo="${C.escapeHtml(it.repo)}"` : ""}`
        + `${it.title ? ` title="${C.escapeHtml(it.title)}"` : ""}>`
        + `<span class="pal-l">${C.escapeHtml(it.label)}</span><span class="pal-r">${C.escapeHtml(it.hint)}</span></button>`).join("")
      : `<div class="pal-empty">Sin resultados</div>`;
    $("palList")._items = list;
  }

  function openPalette(prefix, mode) {
    state.palMode = mode || "normal";
    state.palette = true;
    state.palIdx = 0;
    $("palInput").value = prefix || "";
    renderPalette();
  }

  function renderPalette() {
    $("palOverlay").classList.toggle("hidden", !state.palette);
    if (!state.palette) return;
    const raw = $("palInput").value;
    if (raw.startsWith("?")) {
      queryRemotePaletteItems(raw);
    } else {
      renderPaletteList(localPaletteItems(raw));
      queryRemotePaletteItems(raw);
    }
    $("palInput").focus();
  }

  function toggleLeft() {
    if (isOverlayMode()) state.leftOverlayOpen = !state.leftOverlayOpen;
    else state.leftDockedOpen = !state.leftDockedOpen;
    renderLayout();
  }

  function openGuardianSection() {
    state.secOpen.guard = true;
    if (isOverlayMode()) state.leftOverlayOpen = true;
    else state.leftDockedOpen = true;
    renderLayout();
    renderLeftHeaders();
    renderGuardianSection();
    const btn = $("usePortBtn");
    if (btn) btn.focus();
  }

  function toggleTheme() {
    const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    try { localStorage.setItem("idefalso.theme", next); } catch (_) {}
  }

  function toggleEditMode() {
    const doc = activeDocObject();
    if (!doc || doc.readOnly) return;
    state.codeOpen = true;
    state.editMode = !state.editMode;
    renderLayout();
    renderCode();
    if (state.editMode) {
      $("codeEdit").value = doc.lines.join("\n");
      $("codeEdit").focus();
    }
  }

  function scrollChatBottom() {
    const cl = $("chatList");
    if (cl) cl.scrollTop = cl.scrollHeight;
  }

  function renderAll() {
    renderTop();
    renderLayout();
    renderLeft();
    renderCenter();
    renderBanner();
    renderCode();
    renderPalette();
  }

  // Event listeners
  $("repoTabs").onclick = (e) => {
    const b = e.target.closest("[data-repo]");
    if (b) switchRepo(b.dataset.repo);
  };
  $("palBtn").onclick = () => openPalette("");
  $("railOpenBtn").onclick = $("collapseLeftBtn").onclick = toggleLeft;
  $("leftScrim").onclick = () => { state.leftOverlayOpen = false; renderLayout(); };

  $("paneLeft").onclick = async (e) => {
    const tog = e.target.closest("[data-sec]");
    if (tog) { state.secOpen[tog.dataset.sec] = !state.secOpen[tog.dataset.sec]; renderLeftHeaders(); return; }
    const dirBtn = e.target.closest("[data-dir]");
    if (dirBtn) {
      const p = dirBtn.dataset.dir;
      const capturedRepo = state.repo;
      const key = `${capturedRepo}:${p}`;
      state.expandedDirs[key] = !state.expandedDirs[key];
      if (state.expandedDirs[key] && !state.dirCache[key]) {
        await loadDir(capturedRepo, p);
      }
      if (capturedRepo === state.repo) {
        renderTreeSection();
      }
      return;
    }
    const f = e.target.closest("[data-file]");
    if (f) {
      await openFile(f.dataset.file);
      if (isOverlayMode()) { state.leftOverlayOpen = false; renderLayout(); }
      return;
    }
    const t = e.target.closest("[data-task]");
    if (t) { runTask(t.dataset.task); return; }
    if (e.target.id === "stopTaskBtn") { stopCurrentTask(); return; }
    if (e.target.id === "usePortBtn") {
      const p = Number(e.target.dataset.port);
      if (p > 0) {
        state.assignedPortByRepo[state.repo] = p;
        state.activeTaskByRepo[state.repo] = Object.assign(
          state.activeTaskByRepo[state.repo] || { runId: "", task: "run", kind: "service", queued: false, status: "idle", offset: 0, log: "", done: true, pollErrors: 0 },
          { message: `Puerto :${p} asignado` }
        );
        renderTaskRunStatus();
        renderGuardianSection();
        renderStatus();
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
      renderTreeSection();
      return;
    }
    const capturedRepo = state.repo;
    searchTimer = setTimeout(async () => {
      try {
        const res = await apiJson(`/api/files/search?repo=${encodeURIComponent(capturedRepo)}&mode=name&q=${encodeURIComponent(q)}&limit=100`);
        if (capturedRepo !== state.repo || seq !== treeSearchSeq) return;
        state.searchMatches = res.matches || [];
        renderTreeSection();
      } catch (_) {}
    }, 150);
  };

  $("instChips").onclick = (e) => {
    const b = e.target.closest("[data-doc]");
    if (b) openDoc(b.dataset.doc);
  };
  $("reopenCodeBtn").onclick = () => {
    state.codeOpen = true;
    saveCurrentSession();
    renderLayout();
    renderCode();
  };
  $("chatList").onscroll = checkStickyHandoff;
  $("chatList").onclick = (e) => {
    const ref = e.target.closest(".ref");
    if (ref) { openFile(ref.dataset.file, Number(ref.dataset.line), Number(ref.dataset.col || 1)); return; }
    if (e.target.id === "applyDiff") { decideHandoff(true); return; }
    if (e.target.id === "discardDiff") { decideHandoff(false); return; }
    if (e.target.id === "viewHandoffBtn") { openDoc("handoff"); return; }
    if (e.target.id === "moreDiffBtn") { state.diffExpanded = true; renderCenter(); }
  };
  $("jumpHandoffBtn").onclick = () => {
    const c = $("handoffCard");
    if (c) c.scrollIntoView({ behavior: "smooth", block: "nearest" });
  };
  $("chatInput").oninput = () => {
    const ta = $("chatInput");
    ta.style.height = "auto";
    ta.style.height = Math.min(ta.scrollHeight, 132) + "px";
    syncPrimaryButtons();
  };
  $("chatInput").onkeydown = (e) => {
    if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); sendChat(); }
  };
  $("sendBtn").onclick = sendChat;
  $("cancelAskBtn").onclick = cancelActiveAsk;
  $("closeTaskBtn").onclick = triggerHandoffUpdate;
  $("newChatBtn").onclick = startNewChat;

  $("edCrumbs").onclick = (e) => {
    if (e.target.id === "outlineBtn") { state.outlineOpen = !state.outlineOpen; renderOutlinePop(); }
  };
  $("outlinePop").onclick = (e) => {
    const b = e.target.closest("[data-line]");
    if (!b) return;
    state.hlLine = Number(b.dataset.line);
    state.col = 1;
    state.outlineOpen = false;
    saveCurrentSession();
    if (!state.docView && !state.editMode && $("codeWrap").querySelector(".cline")) {
      moveCodeHighlight(state.hlLine);
    } else {
      renderCode();
    }
    scrollCodeToLine(state.hlLine);
  };
  $("editBtn").onclick = toggleEditMode;
  $("saveBtn").onclick = () => saveActive(false);
  $("closeCodeBtn").onclick = () => {
    state.codeOpen = false;
    state.outlineOpen = false;
    saveCurrentSession();
    renderLayout();
  };
  $("reloadBtn").onclick = () => {
    state.dirty = false;
    if (state.file) openFile(state.file, state.hlLine, state.col);
  };
  $("overwriteBtn").onclick = () => { state.confirmOverwrite = true; renderCode(); };
  $("cancelOverwriteBtn").onclick = () => { state.confirmOverwrite = false; renderCode(); };
  $("confirmOverwriteBtn").onclick = () => saveActive(true);

  $("codeWrap").onclick = (e) => {
    const row = e.target.closest(".cline");
    if (!row) return;
    const tok = e.target.closest(".tok-id");
    state.hlLine = Number(row.dataset.line);
    state.col = tok ? Number(tok.dataset.col || 1) : 1;
    state.outlineOpen = false;
    saveCurrentSession();
    if (e.ctrlKey) {
      goToDefinition();
      return;
    }
    moveCodeHighlight(state.hlLine);
  };
  $("codeWrap").ondblclick = toggleEditMode;

  function syncEditorCursor() {
    const ta = $("codeEdit");
    const lc = C.offsetToLineCol(ta.value, ta.selectionStart || 0);
    state.hlLine = lc.line;
    state.col = lc.col;
    $("cursorStatus").textContent = `Ln ${lc.line}, Col ${lc.col}`;
  }
  $("codeEdit").oninput = () => {
    state.dirty = true;
    $("dirtyPill").classList.remove("hidden");
    syncEditorCursor();
  };
  $("codeEdit").onclick = syncEditorCursor;
  $("codeEdit").onkeyup = syncEditorCursor;

  $("statusLeft").onclick = (e) => {
    if (e.target.id === "statusWarnBtn") openGuardianSection();
  };
  $("palOverlay").onclick = (e) => {
    if (e.target.id === "palOverlay") { state.palette = false; renderPalette(); }
  };
  $("palInput").oninput = () => { state.palIdx = 0; renderPalette(); };
  $("palList").onclick = (e) => {
    const b = e.target.closest("[data-idx]");
    if (!b) return;
    const it = ($("palList")._items || [])[Number(b.dataset.idx)];
    if (!it) return;
    if (!it.keep) state.palette = false;
    it.act();
    renderPalette();
  };

  document.addEventListener("keydown", (e) => {
    const k = e.key.toLowerCase();
    if (e.ctrlKey && !e.altKey && !e.shiftKey && (k === "k" || k === "p")) {
      e.preventDefault();
      state.palette ? (state.palette = false, renderPalette()) : openPalette("");
    } else if (e.ctrlKey && e.shiftKey && !e.altKey && k === "o") {
      e.preventDefault();
      openPalette("@");
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "g") {
      e.preventDefault();
      openPalette(":");
    } else if (e.key === "F12" && !e.shiftKey) {
      e.preventDefault();
      goToDefinition();
    } else if (e.key === "F12" && e.shiftKey) {
      e.preventDefault();
      showUsages();
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "s") {
      e.preventDefault();
      saveActive(false);
    } else if (e.altKey && !e.ctrlKey && k === "z") {
      e.preventDefault();
      state.wrap = !state.wrap;
      renderCode();
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "b") {
      e.preventDefault();
      toggleLeft();
    } else if (e.ctrlKey && e.shiftKey && !e.altKey && k === "b") {
      e.preventDefault();
      runTask("build");
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "j") {
      e.preventDefault();
      $("chatInput").focus();
    } else if (e.key === "Escape") {
      if (state.palette) { state.palette = false; renderPalette(); }
      else if (state.outlineOpen) { state.outlineOpen = false; renderOutlinePop(); }
      else if (state.leftOverlayOpen) { state.leftOverlayOpen = false; renderLayout(); }
      else if (state.editMode) { state.editMode = false; renderCode(); }
    } else if (state.palette && e.key === "ArrowDown") {
      e.preventDefault();
      const n = ($("palList")._items || []).length;
      if (n) { state.palIdx = (state.palIdx + 1) % n; renderPaletteList($("palList")._items); }
    } else if (state.palette && e.key === "ArrowUp") {
      e.preventDefault();
      const n = ($("palList")._items || []).length;
      if (n) { state.palIdx = (state.palIdx - 1 + n) % n; renderPaletteList($("palList")._items); }
    } else if (state.palette && e.key === "Enter") {
      e.preventDefault();
      const it = ($("palList")._items || [])[state.palIdx];
      if (it) { if (!it.keep) state.palette = false; it.act(); renderPalette(); }
    }
  });

  window.addEventListener("resize", renderLayout);

  async function init() {
    try {
      await refreshRepos();
      await refreshGuardianAndStatus();
      if (state.repo) {
        await switchRepo(state.repo);
      } else {
        renderAll();
      }
      setInterval(refreshGuardianAndStatus, 5000);
    } catch (err) {
      setBanner(`Error inicializando ventana: ${err.message}`);
    }
  }

  init();
})();
