(function (root) {
  "use strict";

  const App = root.IdeApp;
  const C = App.C;
  const $ = App.$;
  const state = App.state;

  async function resolveRepoFilePath(rawFile, repoId) {
    const targetRepo = repoId || state.repo;
    if (!rawFile || !targetRepo) return rawFile;
    if (rawFile.includes("/")) return rawFile;
    try {
      const res = await App.apiJson(`/api/files/search?repo=${encodeURIComponent(targetRepo)}&mode=name&q=${encodeURIComponent(rawFile)}&limit=10`);
      const matches = res.matches || [];
      const rootExact = matches.find((m) => m.path === rawFile);
      if (rootExact) return rootExact.path;
      const exactName = matches.find((m) => m.path.endsWith("/" + rawFile));
      return exactName ? exactName.path : (matches[0] ? matches[0].path : rawFile);
    } catch (_) {
      return rawFile;
    }
  }

  App.openFile = async function (rawPath, line, col, silentNotFound, skipHistory) {
    if (!state.repo || !rawPath) return;
    if (state.dirty && rawPath !== state.file && !confirm("Hay cambios sin guardar. ¿Descartarlos?")) {
      return;
    }
    const myFileSeq = ++state.fileSeq;
    const myRepoId = state.repo;
    const isStale = () => !C.isLatestSeq(myFileSeq, state.fileSeq) || myRepoId !== state.repo;
    let targetPath = rawPath;
    if (!rawPath.includes("/")) {
      const resolved = await resolveRepoFilePath(rawPath, myRepoId);
      if (isStale()) return;
      if (resolved) targetPath = resolved;
    }
    try {
      const data = await App.apiJson(`/api/files/read?repo=${encodeURIComponent(myRepoId)}&path=${encodeURIComponent(targetPath)}`);
      if (isStale()) return;
      await applyLoadedFile(data, line, col, myFileSeq, myRepoId, skipHistory);
    } catch (err) {
      if (isStale()) return;
      if (!silentNotFound) {
        App.setBanner(`No se pudo abrir ${rawPath}: ${err.message}`, myRepoId);
      }
    }
  };

  async function applyLoadedFile(data, line, col, myFileSeq, myRepoId, skipHistory) {
    const expectedRepo = myRepoId || state.repo;
    if (myFileSeq != null && (!C.isLatestSeq(myFileSeq, state.fileSeq) || expectedRepo !== state.repo)) {
      return;
    }
    state.docView = null;
    state.rightView = "code";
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
    if (!skipHistory) {
      state.navHistory = C.pushNavHistory(state.navHistory, {
        repo: expectedRepo,
        path: data.path,
        line: state.hlLine,
        col: state.col,
      });
    }
    state.codeOpen = true;
    state.editMode = false;
    state.dirty = false;
    state.diskChanged = false;
    state.confirmOverwrite = false;
    state.outlineOpen = false;
    state.outline = null;
    App.saveCurrentSession();
    App.renderLayout();
    App.renderTreeSection();
    App.renderCode();
    scrollCodeToLine(state.hlLine);

    if (data.path.toLowerCase().endsWith(".java")) {
      try {
        const outline = await App.apiJson(`/api/nav/outline?repo=${encodeURIComponent(expectedRepo)}&file=${encodeURIComponent(data.path)}`);
        if ((myFileSeq != null && !C.isLatestSeq(myFileSeq, state.fileSeq)) || expectedRepo !== state.repo) {
          return;
        }
        state.outline = outline;
        if (state.file === data.path && !state.docView) {
          updateCodeBreadcrumbSymbol();
          if (state.outlineOpen) {
            App.renderCode();
          }
        }
      } catch (_) {
      }
    }
  }

  App.openDoc = function (kind) {
    if (state.dirty && !confirm("Hay cambios sin guardar en el fichero. ¿Descartarlos?")) {
      return;
    }
    state.fileSeq++;
    state.docView = kind;
    state.rightView = "code";
    state.hlLine = 1;
    state.col = 1;
    state.codeOpen = true;
    state.editMode = false;
    state.dirty = false;
    state.diskChanged = false;
    state.confirmOverwrite = false;
    state.outlineOpen = false;
    App.renderLayout();
    App.renderTreeSection();
    App.renderCenter();
    App.renderCode();
  };

  App.activeDocObject = function () {
    const ctx = App.currentContext();
    if (state.docView === "global") {
      return { readOnly: false, title: "global.md · instrucciones globales", lines: String(ctx.globalInstructions || "").split("\n") };
    }
    if (state.docView === "repo") {
      return { readOnly: false, title: `instrucciones.md · reglas de ${state.repo}`, lines: String(ctx.repoInstructions || "").split("\n") };
    }
    if (state.docView === "handoff") {
      return { readOnly: false, title: `handoff.md · memoria de ${state.repo}`, lines: String(ctx.handoff || "").split("\n") };
    }
    if (state.docView === "tasks") {
      return { readOnly: false, title: `tareas.properties · tareas de ${state.repo}`, lines: String(ctx.tasksContent || "").split("\n") };
    }
    if (!state.fileData) return null;
    return { readOnly: false, title: state.fileData.path, lines: state.fileData.lines };
  };

  App.outlineSymbolsList = function () {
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
  };

  function activeSymbolName(line) {
    const list = App.outlineSymbolsList();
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

  App.saveActive = async function (force) {
    if (state.docView) {
      const doc = App.activeDocObject();
      if (!doc) return;
      const content = state.editMode ? $("codeEdit").value : doc.lines.join("\n");
      try {
        const res = await App.apiJson(
          `/api/agent/doc?repo=${encodeURIComponent(state.repo)}&kind=${encodeURIComponent(state.docView)}`,
          {
            method: "PUT",
            headers: { "Content-Type": "text/plain; charset=utf-8" },
            body: content,
          }
        );
        const ctx = state.contextByRepo[state.repo];
        if (ctx) {
          if (state.docView === "global") { ctx.globalInstructions = res.content; ctx.globalUpdatedAt = res.updatedAt; }
          if (state.docView === "repo") { ctx.repoInstructions = res.content; ctx.repoInstructionsUpdatedAt = res.updatedAt; }
          if (state.docView === "handoff") { ctx.handoff = res.content; ctx.handoffUpdatedAt = res.updatedAt; }
          if (state.docView === "tasks") { ctx.tasksContent = res.content; ctx.tasksUpdatedAt = res.updatedAt; }
        }
        state.dirty = false;
        App.setBanner("");
        if (state.docView === "tasks") {
          await App.refreshTasks(state.repo);
        }
        App.renderCenter();
        App.renderCode();
      } catch (err) {
        App.setBanner(`Error guardando ${state.docView}: ${err.message}`);
      }
      return;
    }
    if (!state.fileData) return;
    const content = state.editMode ? $("codeEdit").value : state.fileData.lines.join("\n");
    const q = `repo=${encodeURIComponent(state.repo)}&path=${encodeURIComponent(state.fileData.path)}`
      + `&expectedMtime=${encodeURIComponent(state.fileData.mtime)}`
      + `&force=${force ? "true" : "false"}`;
    try {
      const res = await App.apiJson(`/api/files/write?${q}`, {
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
      App.setBanner("");
      App.renderCode();
    } catch (err) {
      if (err.status === 409) {
        state.diskChanged = true;
        state.confirmOverwrite = false;
        state.actualMtime = err.data && err.data.actualMtime ? err.data.actualMtime : state.fileData.mtime;
        App.renderCode();
        return;
      }
      App.setBanner(`Error guardando fichero: ${err.message}`);
    }
  };

  App.goToDefinition = async function () {
    if (state.docView || !state.fileData) return;
    if (!state.fileData.path.toLowerCase().endsWith(".java")) return;
    try {
      const q = `repo=${encodeURIComponent(state.repo)}&file=${encodeURIComponent(state.fileData.path)}&line=${state.hlLine}&column=${state.col}`;
      const res = await App.apiJson(`/api/nav/definition?${q}`);
      const cands = res.candidates || [];
      if (cands.length === 1) {
        await App.openFile(cands[0].file, cands[0].line, 1);
        return;
      }
      if (cands.length > 1) {
        state.palMode = "custom";
        state.palItemsCustom = cands.map((c) => ({
          label: `${c.qualifiedName || c.signature}`,
          hint: `${C.formatOutlineKind(c.kind)} · ${C.trimLeftPath(c.file)}:${c.line}`,
          title: `${c.file}:${c.line}`,
          act: () => App.openFile(c.file, c.line, 1),
        }));
        App.openPalette("", "custom");
        return;
      }
      await App.showUsages();
    } catch (err) {
      App.setBanner(`Definición: ${err.message}`);
    }
  };

  App.showUsages = async function (explicitWord) {
    if (state.docView || !state.fileData) return;
    const lineText = state.fileData.lines[state.hlLine - 1] || "";
    const word = explicitWord || C.identifierAt(lineText, state.col) || activeSymbolName(state.hlLine);
    if (!word) return;
    try {
      const q = `repo=${encodeURIComponent(state.repo)}&name=${encodeURIComponent(word)}&limit=100`;
      const res = await App.apiJson(`/api/nav/usages?${q}`);
      const usages = res.usages || [];
      state.palMode = "custom";
      state.palItemsCustom = usages.map((u) => ({
        label: u.snippet || word,
        hint: `${C.trimLeftPath(u.file)}:${u.line}`,
        title: `${u.file}:${u.line} — ${u.snippet || ""}`,
        act: () => App.openFile(u.file, u.line, u.column || 1),
      }));
      App.openPalette("", "custom");
    } catch (err) {
      App.setBanner(`Usos: ${err.message}`);
    }
  };

  function updateCodeBreadcrumbSymbol() {
    if ((state.rightView || "code") !== "code" || state.docView || !state.fileData) return;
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

  App.renderBreadcrumbs = function () {
    const crumbs = $("edCrumbs");
    if (!crumbs) return;
    const view = state.rightView || "code";
    const doc = App.activeDocObject();
    const sym = (view === "code" && !state.docView && state.fileData) ? activeSymbolName(state.hlLine) : "";
    const model = C.formatBreadcrumbModel(view, {
      diffFile: state.diffFile,
      filePath: state.fileData ? state.fileData.path : "",
      docView: state.docView,
      docTitle: doc ? doc.title : "",
      activeSym: sym,
      entregaPaso: App.entregaPasoNombre ? App.entregaPasoNombre() : "",
    });
    if (!model.name && !model.prefix) {
      crumbs.innerHTML = `<span class="crumb-dir">Ningún fichero abierto</span>`;
      return;
    }
    const parts = [];
    if (model.prefix) {
      parts.push(`<span class="crumb-dir">${C.escapeHtml(model.prefix)}</span><span class="crumb-sep">›</span>`);
    }
    if (model.dir) {
      parts.push(`<span class="crumb-dir" title="${C.escapeHtml(model.title)}">${C.escapeHtml(model.dir)}</span>`);
    }
    if (model.name) {
      parts.push(`<span class="crumb-file" title="${C.escapeHtml(model.title)}">${C.escapeHtml(model.name)}</span>`);
    }
    if (model.sym) {
      parts.push(`<span class="crumb-sep">›</span><button class="crumb-sym" id="outlineBtn" type="button" title="Esquema del fichero (Ctrl+Shift+O)">${C.escapeHtml(model.sym)} ▾</button>`);
    }
    crumbs.innerHTML = parts.join("");
  };

  function renderOutlinePop() {
    const doc = App.activeDocObject();
    const syms = App.outlineSymbolsList();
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
  App.renderOutlinePop = renderOutlinePop;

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

  App.jumpToLineInActiveCode = function (line) {
    state.hlLine = line;
    state.col = 1;
    state.codeOpen = true;
    App.saveCurrentSession();
    App.renderLayout();
    if (!state.docView && !state.editMode && $("codeWrap").querySelector(".cline")) {
      moveCodeHighlight(line);
    } else {
      App.renderCode();
    }
    scrollCodeToLine(line);
  };

  App.renderCode = function () {
    const doc = App.activeDocObject();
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
      App.renderStatus();
      return;
    }

    $("editBtn").classList.toggle("hidden", doc.readOnly);
    $("saveBtn").classList.toggle("hidden", doc.readOnly);

    App.renderBreadcrumbs();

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
      const rendered = C.renderCodeLines(doc.lines, state.docView ? (state.docView === "tasks" ? "tareas.properties" : "doc.md") : doc.title, state.hlLine);
      $("codeWrap").innerHTML = rendered.html;
    }
    App.currentTestTarget = (!state.docView && state.fileData)
      ? C.findTestTargetAtLine(state.fileData.path, state.fileData.lines, state.hlLine)
      : null;
    if ($("navBackBtn")) {
      $("navBackBtn").disabled = !state.navHistory || state.navHistory.index <= 0;
    }
    if ($("navFwdBtn")) {
      $("navFwdBtn").disabled = !state.navHistory || state.navHistory.index >= state.navHistory.entries.length - 1;
    }
    if (App.setRightView) {
      App.setRightView(state.rightView || "code");
    }
    App.renderStatus();
  };

  App.navigateHistory = async function (delta) {
    const step = C.stepNavHistory(state.navHistory, delta);
    if (!step.entry) return;
    state.navHistory = step.hist;
    if (step.entry.repo && step.entry.repo !== state.repo) {
      await App.switchRepo(step.entry.repo);
    }
    await App.openFile(step.entry.path, step.entry.line, step.entry.col, false, true);
  };

  App.createNewFile = async function () {
    if (!state.repo) return;
    const raw = prompt("Ruta relativa del nuevo fichero (ej. src/main/java/Nuevo.java):");
    if (!raw || !raw.trim()) return;
    const relPath = raw.trim().replace(/\\/g, "/");
    try {
      await App.apiJson(
        `/api/files/write?repo=${encodeURIComponent(state.repo)}&path=${encodeURIComponent(relPath)}&expectedMtime=0`,
        {
          method: "PUT",
          headers: { "Content-Type": "text/plain; charset=utf-8" },
          body: "",
        }
      );
      state.dirCache = {};
      await App.loadDir(state.repo, "");
      if (App.refreshGitStatus) await App.refreshGitStatus(state.repo);
      await App.openFile(relPath, 1, 1);
      if (!state.editMode) App.toggleEditMode();
    } catch (err) {
      App.setBanner(`No se pudo crear ${relPath}: ${err.message}`);
    }
  };

  App.deleteCurrentFile = async function () {
    if (!state.repo || !state.file || state.docView) return;
    if (!confirm(`¿Eliminar ${state.file} del repositorio?`)) return;
    const target = state.file;
    try {
      await App.apiJson(
        `/api/files/delete?repo=${encodeURIComponent(state.repo)}&path=${encodeURIComponent(target)}`,
        { method: "DELETE" }
      );
      state.file = "";
      state.fileData = null;
      state.dirty = false;
      state.editMode = false;
      state.dirCache = {};
      await App.loadDir(state.repo, "");
      if (App.refreshGitStatus) await App.refreshGitStatus(state.repo);
      App.renderTreeSection();
      App.renderCode();
    } catch (err) {
      App.setBanner(`No se pudo eliminar ${target}: ${err.message}`);
    }
  };

  App.runQuickTest = async function (specOverride) {
    if (!state.repo) return;
    const target = specOverride || (App.currentTestTarget && App.currentTestTarget.spec);
    if (!target) return;
    const tasks = state.tasksByRepo[state.repo] || [];
    const testTask = tasks.find((t) => t.name === "test")
      || tasks.find((t) => t.kind === "maven")
      || tasks[0];
    if (!testTask) {
      App.setBanner("No hay ninguna tarea Maven/test configurada en tareas.properties.");
      return;
    }
    $("runArgs").value = `-Dtest=${target}`;
    await App.runTask(testTask.name);
  };

  App.toggleEditMode = function () {
    const doc = App.activeDocObject();
    if (!doc || doc.readOnly) return;
    state.codeOpen = true;
    state.editMode = !state.editMode;
    App.renderLayout();
    App.renderCode();
    if (state.editMode) {
      $("codeEdit").value = doc.lines.join("\n");
      $("codeEdit").focus();
    }
  };

  $("edCrumbs").onclick = (e) => {
    if (e.target.id === "outlineBtn") { state.outlineOpen = !state.outlineOpen; renderOutlinePop(); }
  };
  $("outlinePop").onclick = (e) => {
    const b = e.target.closest("[data-line]");
    if (!b) return;
    state.hlLine = Number(b.dataset.line);
    state.col = 1;
    state.outlineOpen = false;
    App.saveCurrentSession();
    if (!state.docView && !state.editMode && $("codeWrap").querySelector(".cline")) {
      moveCodeHighlight(state.hlLine);
    } else {
      App.renderCode();
    }
    scrollCodeToLine(state.hlLine);
  };
  $("editBtn").onclick = App.toggleEditMode;
  $("saveBtn").onclick = () => App.saveActive(false);
  if ($("navBackBtn")) $("navBackBtn").onclick = () => App.navigateHistory(-1);
  if ($("navFwdBtn")) $("navFwdBtn").onclick = () => App.navigateHistory(1);
  if ($("newFileBtn")) $("newFileBtn").onclick = App.createNewFile;
  if ($("deleteFileBtn")) $("deleteFileBtn").onclick = App.deleteCurrentFile;
  if ($("runTestBtn")) $("runTestBtn").onclick = () => App.runQuickTest();
  if ($("openMapaBtn")) $("openMapaBtn").onclick = () => App.openMapaView && App.openMapaView();
  if ($("openDiffBtn")) $("openDiffBtn").onclick = () => App.openGitDiff && App.openGitDiff();
  if ($("closeCodeBtn")) {
    $("closeCodeBtn").onclick = () => {
      state.codeOpen = false;
      state.outlineOpen = false;
      App.saveCurrentSession();
      App.renderLayout();
    };
  }
  $("reloadBtn").onclick = () => {
    state.dirty = false;
    if (state.file) App.openFile(state.file, state.hlLine, state.col);
  };
  $("overwriteBtn").onclick = () => { state.confirmOverwrite = true; App.renderCode(); };
  $("cancelOverwriteBtn").onclick = () => { state.confirmOverwrite = false; App.renderCode(); };
  $("confirmOverwriteBtn").onclick = () => App.saveActive(true);

  $("codeWrap").onclick = (e) => {
    const row = e.target.closest(".cline");
    if (!row) return;
    const tok = e.target.closest(".tok-id");
    state.hlLine = Number(row.dataset.line);
    state.col = tok ? Number(tok.dataset.col || 1) : 1;
    state.outlineOpen = false;
    App.saveCurrentSession();
    if (e.ctrlKey) {
      App.goToDefinition();
      return;
    }
    moveCodeHighlight(state.hlLine);
  };
  $("codeWrap").ondblclick = App.toggleEditMode;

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
})(globalThis);
