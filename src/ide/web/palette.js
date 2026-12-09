(function (root) {
  "use strict";

  const App = root.IdeApp;
  const C = App.C;
  const $ = App.$;
  const state = App.state;

  function getCommands() {
    const cmds = [
      { label: "Guardar fichero", hint: "Comando · Ctrl+S", act: () => App.saveActive(false) },
      { label: "Alternar ajuste de línea", hint: "Comando · Alt+Z", act: () => { state.wrap = !state.wrap; App.renderCode(); } },
      { label: "Alternar panel lateral", hint: "Comando · Ctrl+B", act: App.toggleLeft },
      { label: "Ir a símbolo en fichero (@)", hint: "Comando · Ctrl+Shift+O", keep: true, act: () => App.openPalette("@") },
      { label: "Ir a línea (:)", hint: "Comando · Ctrl+G", keep: true, act: () => App.openPalette(":") },
      { label: "Buscar texto en repo (?)", hint: "Comando", keep: true, act: () => App.openPalette("?") },
      { label: "Ir a definición", hint: "Comando · F12", act: App.goToDefinition },
      { label: "Buscar usos del símbolo", hint: "Comando · Mayús+F12", keep: true, act: () => App.showUsages() },
    ];
    const tasks = state.tasksByRepo[state.repo] || [];
    for (const t of tasks) {
      const shortcut = t.name === "build" ? " · Ctrl+Shift+B" : "";
      cmds.push({
        label: `Ejecutar ${t.name} (${state.repo})`,
        hint: `Comando${shortcut}`,
        act: () => App.runTask(t.name),
      });
    }
    cmds.push(
      { label: "Plegar o abrir chat", hint: "Comando · Ctrl+J", act: () => App.toggleChat && App.toggleChat() },
      { label: "Verificar delta del agente", hint: "Comando", act: () => App.runVerificar && App.runVerificar() },
      { label: "Cerrar tarea (actualizar handoff)", hint: "Comando", act: App.triggerHandoffUpdate },
      { label: "Cancelar ejecución del agente", hint: "Comando", act: App.cancelActiveAsk },
      { label: "Nuevo chat", hint: "Comando", act: App.startNewChat },
      { label: "Alternar visor de código", hint: "Comando", act: () => { state.codeOpen = !state.codeOpen; App.saveCurrentSession(); App.renderLayout(); } },
      { label: "Alternar edición del fichero", hint: "Comando", act: App.toggleEditMode },
      { label: "Cambiar tema claro/oscuro", hint: "Comando", act: App.toggleTheme },
      { label: "Ver diff / cambios Git", hint: "Comando", act: () => App.openGitDiff && App.openGitDiff() },
      { label: "Crear snapshot Git", hint: "Comando", act: () => App.captureGitSnapshot && App.captureGitSnapshot() },
      { label: "Abrir mapa de llamadas", hint: "Comando · Alt+M", act: () => App.openMapaView && App.openMapaView() },
      { label: "Nuevo fichero", hint: "Comando", act: () => App.createNewFile && App.createNewFile() },
      { label: "Editar tareas.properties", hint: "Comando", act: () => App.openDoc && App.openDoc("tasks") },
      { label: "Editar instrucciones globales", hint: "Comando", act: () => App.openDoc && App.openDoc("global") },
      { label: "Editar handoff", hint: "Comando", act: () => App.openDoc && App.openDoc("handoff") },
      { label: "Abrir sección Guardián de JVM", hint: "Comando", act: App.openGuardianSection },
      { label: "Atajos de teclado", hint: "Comando", keep: true, act: () => { state.palMode = "shortcuts"; state.palIdx = 0; $("palInput").value = ""; App.renderPalette(); } }
    );
    return cmds;
  }

  function localPaletteItems(raw) {
    const q0 = raw.trim().toLowerCase();
    if (state.palMode === "shortcuts") {
      return App.SHORTCUTS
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
      return App.outlineSymbolsList()
        .filter((s) => !q || s.name.toLowerCase().includes(q))
        .map((s) => ({
          label: s.name,
          hint: `${s.kind} · :${s.line}`,
          act: () => App.jumpToLineInActiveCode(s.line),
        }));
    }
    if (raw.startsWith(":")) {
      const n = Number.parseInt(raw.slice(1).trim(), 10);
      const doc = App.activeDocObject();
      const max = doc ? doc.lines.length : 1;
      return n >= 1 && n <= max
        ? [{ label: `Ir a la línea ${n}`, hint: `1–${max}`, act: () => App.jumpToLineInActiveCode(n) }]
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
        act: () => App.openFile(f),
      });
    });
    App.outlineSymbolsList().forEach((s) => {
      items.push({
        label: s.name,
        hint: `${s.kind} · :${s.line}`,
        symbol: { file: s.file, kind: s.kind, name: s.name, line: s.line },
        act: () => App.jumpToLineInActiveCode(s.line),
      });
    });
    state.repos.forEach((r) => {
      items.push({ label: r.id, hint: `Repo · JDK ${r.jdk}`, repo: r.id, act: () => App.switchRepo(r.id) });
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
        const res = await App.apiJson(`/api/files/search?repo=${encodeURIComponent(repoId)}&mode=text&q=${encodeURIComponent(q)}&limit=40`);
        if (seq !== state.palAsyncSeq || !state.palette) return;
        renderPaletteList((res.matches || []).map((m) => ({
          label: m.snippet || m.path,
          hint: `${C.trimLeftPath(m.path)}:${m.line}`,
          title: `${m.path}:${m.line}`,
          act: () => App.openFile(m.path, m.line, 1),
        })));
      } catch (_) {}
      return;
    }

    const q = raw.trim();
    if (!q || q.startsWith(">") || q.startsWith("@") || q.startsWith(":") || state.palMode !== "normal") return;
    try {
      const [fileRes, symRes] = await Promise.all([
        App.apiJson(`/api/files/search?repo=${encodeURIComponent(repoId)}&mode=name&q=${encodeURIComponent(q)}&limit=25`),
        App.apiJson(`/api/nav/symbols?repo=${encodeURIComponent(repoId)}&q=${encodeURIComponent(q)}&limit=25`),
      ]);
      if (seq !== state.palAsyncSeq || !state.palette) return;
      const localItems = localPaletteItems(raw);
      const merged = C.mergePaletteItems(localItems, fileRes.matches || [], symRes, state.file).map((it) => {
        if (it.act) return it;
        if (it.target && it.target.type === "file") {
          return Object.assign({}, it, { act: () => App.openFile(it.target.file) });
        }
        if (it.target && it.target.type === "symbol") {
          return Object.assign({}, it, { act: () => App.openFile(it.target.file, it.target.line, 1) });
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

  App.openPalette = function (prefix, mode) {
    state.palMode = mode || "normal";
    state.palette = true;
    state.palIdx = 0;
    $("palInput").value = prefix || "";
    App.renderPalette();
  };

  App.renderPalette = function () {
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
  };

  $("palBtn").onclick = () => App.openPalette("");
  $("palOverlay").onclick = (e) => {
    if (e.target.id === "palOverlay") { state.palette = false; App.renderPalette(); }
  };
  $("palInput").oninput = () => { state.palIdx = 0; App.renderPalette(); };
  $("palList").onclick = (e) => {
    const b = e.target.closest("[data-idx]");
    if (!b) return;
    const it = ($("palList")._items || [])[Number(b.dataset.idx)];
    if (!it) return;
    if (!it.keep) state.palette = false;
    it.act();
    App.renderPalette();
  };

  document.addEventListener("keydown", (e) => {
    const k = e.key.toLowerCase();
    if (e.ctrlKey && !e.altKey && !e.shiftKey && (k === "k" || k === "p")) {
      e.preventDefault();
      state.palette ? (state.palette = false, App.renderPalette()) : App.openPalette("");
    } else if (e.ctrlKey && e.shiftKey && !e.altKey && k === "o") {
      e.preventDefault();
      App.openPalette("@");
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "g") {
      e.preventDefault();
      App.openPalette(":");
    } else if (e.key === "F12" && !e.shiftKey) {
      e.preventDefault();
      App.goToDefinition();
    } else if (e.key === "F12" && e.shiftKey) {
      e.preventDefault();
      App.showUsages();
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "s") {
      e.preventDefault();
      App.saveActive(false);
    } else if (e.altKey && !e.ctrlKey && k === "z") {
      e.preventDefault();
      state.wrap = !state.wrap;
      App.renderCode();
    } else if (e.altKey && !e.ctrlKey && !e.shiftKey && k === "m") {
      e.preventDefault();
      if (App.openMapaView) App.openMapaView();
    } else if (e.altKey && !e.ctrlKey && !e.shiftKey && e.key === "ArrowLeft") {
      e.preventDefault();
      if (App.navigateHistory) App.navigateHistory(-1);
    } else if (e.altKey && !e.ctrlKey && !e.shiftKey && e.key === "ArrowRight") {
      e.preventDefault();
      if (App.navigateHistory) App.navigateHistory(1);
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "b") {
      e.preventDefault();
      App.toggleLeft();
    } else if (e.ctrlKey && e.shiftKey && !e.altKey && k === "b") {
      e.preventDefault();
      App.runTask("build");
    } else if (e.ctrlKey && !e.shiftKey && !e.altKey && k === "j") {
      e.preventDefault();
      if (App.toggleChat) App.toggleChat();
    } else if (e.key === "Escape") {
      if (state.palette) { state.palette = false; App.renderPalette(); }
      else if (state.outlineOpen) { state.outlineOpen = false; App.renderOutlinePop(); }
      else if (state.leftOverlayOpen) { state.leftOverlayOpen = false; App.renderLayout(); }
      else if (state.editMode) { state.editMode = false; App.renderCode(); }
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
      if (it) { if (!it.keep) state.palette = false; it.act(); App.renderPalette(); }
    }
  });

  App.init();
})(globalThis);
