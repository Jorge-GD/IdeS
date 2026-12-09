(function (root) {
  "use strict";

  const App = root.IdeApp;
  const C = App.C;
  const $ = App.$;
  const state = App.state;

  App.setRightView = function (view) {
    state.rightView = view || "code";
    const isCode = state.rightView === "code";
    const isDiff = state.rightView === "diff";
    const isMapa = state.rightView === "mapa";
    const isEntrega = state.rightView === "entrega";
    $("codeWrap").classList.toggle("hidden", !isCode || state.editMode);
    $("codeEdit").classList.toggle("hidden", !isCode || !state.editMode);
    $("gitDiffWrap").classList.toggle("hidden", !isDiff);
    $("mapaWrap").classList.toggle("hidden", !isMapa);
    if ($("entregaWrap")) $("entregaWrap").classList.toggle("hidden", !isEntrega);
    $("editBtn").classList.toggle("hidden", !isCode);
    $("saveBtn").classList.toggle("hidden", !isCode);
    if ($("deleteFileBtn")) {
      $("deleteFileBtn").classList.toggle("hidden", !isCode || !state.file || !!state.docView);
    }
    if ($("runTestBtn")) {
      $("runTestBtn").classList.toggle("hidden", !isCode || !App.currentTestTarget);
    }
    if ($("dirtyPill")) {
      $("dirtyPill").classList.toggle("hidden", !isCode || !state.dirty);
    }
    if (App.renderBreadcrumbs) {
      App.renderBreadcrumbs();
    }
  };

  App.updateGitButton = function () {
    const btn = $("openDiffBtn");
    if (!btn) return;
    const gs = state.gitStatusByRepo[state.repo];
    if (!gs || !gs.gitRepo) {
      btn.textContent = "Diff";
      btn.classList.remove("has-delta");
      return;
    }
    const deltaCount = gs.snapshot && gs.snapshot.hasSnapshot ? gs.snapshot.changedCount : 0;
    const total = Array.isArray(gs.files) ? gs.files.length : 0;
    if (deltaCount > 0) {
      btn.textContent = `Diff (${deltaCount})`;
      btn.classList.add("has-delta");
    } else if (total > 0) {
      btn.textContent = `Diff (${total})`;
      btn.classList.remove("has-delta");
    } else {
      btn.textContent = "Diff";
      btn.classList.remove("has-delta");
    }
  };

  App.renderVeredictoPanel = function () {
    const vState = state.veredictoByRepo[state.repo];
    const verifying = Boolean(state.verifyingByRepo[state.repo]);
    const repoObj = App.currentRepoObj ? App.currentRepoObj() : null;
    const vm = C.buildVeredictoViewModel(vState && vState.parteA, vState && vState.veredicto, {
      verifying,
      guardian: state.guardian,
      repo: state.repo,
      repoPath: repoObj ? repoObj.path : "",
    });

    if ($("probBadge")) {
      $("probBadge").className = `bp-badge ${vm.tone}`;
      $("probBadge").textContent = vm.badge;
    }
    if ($("bpSummary")) {
      $("bpSummary").textContent = (verifying && vm.waitingExternalMaven)
        ? vm.msg
        : (vm.time ? `${vm.pill} · ${vm.counts} · ${vm.time}` : `${vm.pill} · ${vm.counts}`);
    }
    if ($("pPill")) {
      $("pPill").className = `v-chip ${vm.tone}`;
      $("pPill").textContent = vm.pill;
    }
    if ($("pMsg")) {
      $("pMsg").className = `prob-msg ${vm.tone}`;
      $("pMsg").textContent = vm.msg;
    }
    if ($("pCounts")) $("pCounts").textContent = vm.counts;
    if ($("pTime")) $("pTime").textContent = vm.time || "";
    if ($("pStale")) $("pStale").classList.toggle("hidden", !vm.stale);
    if ($("verifyBtn")) {
      $("verifyBtn").disabled = verifying;
      $("verifyBtn").textContent = verifying ? "Verificando…" : "Verificar";
    }
    if ($("topVerdictBtn")) {
      $("topVerdictBtn").className = `v-chip ${vm.tone}`;
      $("topVerdictBtn").textContent = vm.topText;
    }
    if ($("diffVerifyBtn")) {
      $("diffVerifyBtn").disabled = verifying;
      $("diffVerifyBtn").textContent = verifying ? "Verificando…" : "Verificar";
    }
    const list = $("pList");
    if (list) {
      if (!vm.details.length) {
        list.innerHTML = "";
      } else {
        list.innerHTML = vm.details.map((d) => {
          const codeCls = d.tone === "st-err" ? "st-err" : (d.tone === "st-warn" ? "st-warn" : "");
          const codeHtml = `<span class="v-code ${codeCls}">${C.escapeHtml(d.code)}</span>`;
          // A1c: cada test en rojo trae «Arreglar con este test»; rellena el campo del chat y no lanza nada
          const spec = d.code === "FALLO" && window.IdeArreglo ? window.IdeArreglo.especificacionDe(d.test, d.file) : "";
          const arreglar = spec
            ? `<button class="btn-sm prob-fix" type="button" data-arreglar="${C.escapeHtml(spec)}" title="Rellena «Test que decide» con ${C.escapeHtml(spec)} y no lanza nada">Arreglar con este test</button>`
            : "";
          if (d.file && d.line > 0) {
            const refLabel = `${d.file}:${d.line}`;
            const base = d.file.split("/").pop();
            let rest = String(d.text || "").replace(refLabel, "");
            if (base) {
              const escBase = base.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
              rest = rest
                .replace(new RegExp(`${escBase}:\\[${d.line},\\d+\\]`), "")
                .replace(new RegExp(`${escBase}:${d.line}(?!\\d)`), "");
            }
            rest = rest.trim();
            return `<div class="prob-row">${codeHtml}`
              + `<button class="ref" type="button" data-file="${C.escapeHtml(d.file)}" data-line="${d.line}">${C.escapeHtml(refLabel)}</button>`
              + (rest ? `<span class="v-errline">${C.escapeHtml(rest)}</span>` : "")
              + arreglar
              + `</div>`;
          }
          return `<div class="prob-row">${codeHtml}<span class="v-errline">${C.escapeHtml(d.text)}</span>${arreglar}</div>`;
        }).join("");
      }
    }
    if (App.arreglo) App.arreglo.pintarCampo();
    return vm;
  };

  App.refreshVeredicto = async function (repoId) {
    const targetRepo = repoId || state.repo;
    if (!targetRepo) return null;
    try {
      const res = await App.apiJson(`/api/git/veredicto?repo=${encodeURIComponent(targetRepo)}`);
      state.veredictoByRepo[targetRepo] = {
        parteA: res,
        veredicto: res.veredicto || null,
      };
      if (targetRepo === state.repo) {
        const vm = App.renderVeredictoPanel();
        App.renderStatus();
        if (vm.autoOpen && App.setBottomPanel) {
          App.setBottomPanel(false, "problemas");
        }
      }
      return res;
    } catch (_) {
      return null;
    }
  };

  App.runVerificar = async function () {
    const targetRepo = state.repo;
    if (!targetRepo || state.verifyingByRepo[targetRepo]) return;
    if (App.notifyVerifyStart) {
      App.notifyVerifyStart(targetRepo);
    } else {
      App.setBanner("", targetRepo);
    }
    state.verifyingByRepo[targetRepo] = true;
    App.renderVeredictoPanel();
    App.renderStatus();
    if (App.refreshGuardianAndStatus) {
      App.refreshGuardianAndStatus();
    }
    const pollTimer = App.refreshGuardianAndStatus
      ? setInterval(() => {
          if (state.verifyingByRepo[targetRepo]) {
            App.refreshGuardianAndStatus();
          }
        }, 1500)
      : null;
    try {
      const res = await App.apiJson(`/api/git/verificar?repo=${encodeURIComponent(targetRepo)}`, { method: "POST" });
      const prev = state.veredictoByRepo[targetRepo] || {};
      state.veredictoByRepo[targetRepo] = {
        parteA: prev.parteA || { hasFoto: true, warnings: [] },
        veredicto: res.veredicto || null,
      };
      state.verifyingByRepo[targetRepo] = false;
      if (targetRepo === state.repo) {
        const vm = App.renderVeredictoPanel();
        App.renderStatus();
        if (vm.autoOpen && App.setBottomPanel) {
          App.setBottomPanel(false, "problemas");
        }
      }
      await App.refreshVeredicto(targetRepo);
      if (App.refreshPrepush) {
        await App.refreshPrepush(targetRepo);
      }
    } catch (err) {
      state.verifyingByRepo[targetRepo] = false;
      App.setBanner(`Verificar: ${err.message}`, targetRepo);
      if (targetRepo === state.repo) {
        App.renderVeredictoPanel();
        App.renderStatus();
      }
    } finally {
      if (pollTimer) {
        clearInterval(pollTimer);
      }
    }
  };

  App.refreshGitStatus = async function (repoId) {
    const targetRepo = repoId || state.repo;
    if (!targetRepo) return null;
    try {
      const res = await App.apiJson(`/api/git/status?repo=${encodeURIComponent(targetRepo)}`);
      state.gitStatusByRepo[targetRepo] = res;
      if (targetRepo === state.repo) {
        App.updateGitButton();
        App.renderTreeSection();
      }
      return res;
    } catch (_) {
      return null;
    }
  };

  App.captureGitSnapshot = async function () {
    if (!state.repo) return;
    try {
      await App.apiJson(`/api/git/snapshot?repo=${encodeURIComponent(state.repo)}`, { method: "POST" });
      await App.refreshGitStatus(state.repo);
      if (state.rightView === "diff") {
        await App.openGitDiff(state.diffFile || state.file, "snapshot");
      }
    } catch (err) {
      App.setBanner(`No se pudo crear snapshot: ${err.message}`);
    }
  };

  App.openGitDiff = async function (relPath, mode) {
    if (!state.repo) return;
    state.codeOpen = true;
    App.renderLayout();
    App.setRightView("diff");

    const gs = (await App.refreshGitStatus(state.repo)) || state.gitStatusByRepo[state.repo];
    const files = gs && Array.isArray(gs.files) ? gs.files : [];
    let targetPath = relPath || state.diffFile || state.file || "";
    if (!targetPath || (files.length && !files.some((f) => f.path === targetPath))) {
      const deltaFirst = files.find((f) => f.inSnapshotDelta);
      targetPath = deltaFirst ? deltaFirst.path : (files[0] ? files[0].path : targetPath);
    }
    state.diffFile = targetPath;
    const hasSnap = !!(gs && gs.snapshot && gs.snapshot.hasSnapshot);
    const activeMode = mode || (hasSnap ? "snapshot" : "head");
    state.diffMode = activeMode;
    if (App.renderBreadcrumbs) {
      App.renderBreadcrumbs();
    }

    const wrap = $("gitDiffWrap");
    if (!gs || !gs.gitRepo) {
      wrap.innerHTML = `<div class="empty-box"><p>Este repositorio no es un repositorio Git.</p><button class="btn-sm" id="diffBackBtn" type="button">Volver al código</button></div>`;
      $("diffBackBtn").onclick = () => App.setRightView("code");
      return;
    }
    if (!targetPath) {
      wrap.innerHTML = `<div class="empty-box"><p>Working tree limpio en <strong>${C.escapeHtml(gs.branch || "HEAD")}</strong>.</p><div class="ed-acts"><button class="btn-sm" id="diffSnapBtn" type="button">Nuevo snapshot</button><button class="btn-sm" id="diffBackBtn" type="button">Volver al código</button></div></div>`;
      $("diffBackBtn").onclick = () => App.setRightView("code");
      $("diffSnapBtn").onclick = () => App.captureGitSnapshot();
      return;
    }

    wrap.innerHTML = `<div class="empty-box">Cargando diff de ${C.escapeHtml(targetPath)}…</div>`;
    try {
      const diffRes = await App.apiJson(
        `/api/git/diff?repo=${encodeURIComponent(state.repo)}&path=${encodeURIComponent(targetPath)}&mode=${encodeURIComponent(activeMode)}`
      );
      renderDiffView(gs, files, targetPath, diffRes);
    } catch (err) {
      wrap.innerHTML = `<div class="empty-box"><p>Error cargando diff: ${C.escapeHtml(err.message)}</p><button class="btn-sm" id="diffBackBtn" type="button">Volver al código</button></div>`;
      $("diffBackBtn").onclick = () => App.setRightView("code");
    }
  };

  function renderDiffView(gs, files, targetPath, diffRes) {
    const wrap = $("gitDiffWrap");
    const hasSnap = !!(gs.snapshot && gs.snapshot.hasSnapshot);
    const rows = C.buildSideBySideDiff(diffRes.diff || "");

    const fileChips = files.map((f) => {
      const active = f.path === targetPath ? " active" : "";
      const delta = f.inSnapshotDelta ? " delta" : "";
      return `<button class="diff-file-chip${active}${delta}" type="button" data-diff-path="${C.escapeHtml(f.path)}"><span class="git-badge git-${C.escapeHtml(f.code)}">${C.escapeHtml(f.code)}</span> ${C.escapeHtml(f.path)}</button>`;
    }).join("");

    const tableHtml = C.renderSideBySideDiffTableHtml(rows, diffRes.mode);

    wrap.innerHTML =
      `<div class="diff-bar">` +
        `<div class="diff-bar-l">` +
          `<span class="tag">${C.escapeHtml(gs.branch || "HEAD")}</span>` +
          (hasSnap ? `<span class="tag tag-ok">Snapshot (${gs.snapshot.changedCount})</span>` : `<span class="tag">Sin snapshot</span>`) +
          `<button class="v-chip st-neutral" id="topVerdictBtn" type="button" title="Abrir o alternar panel de problemas">Sin verificar</button>` +
          `<button class="btn-sm${diffRes.mode === "snapshot" ? " active" : ""}" id="diffModeSnap" type="button"${hasSnap ? "" : " disabled"}>Snapshot</button>` +
          `<button class="btn-sm${diffRes.mode === "head" ? " active" : ""}" id="diffModeHead" type="button">HEAD</button>` +
        `</div>` +
        `<div class="diff-bar-r">` +
          `<button class="btn-sm" id="diffVerifyBtn" type="button">Verificar</button>` +
          `<button class="btn-sm" id="diffSnapNew" type="button">Nuevo snapshot</button>` +
          (hasSnap ? `<button class="btn-sm" id="diffAccFile" type="button">Aceptar fichero</button>` : "") +
          (hasSnap ? `<button class="btn-sm btn-danger" id="diffDiscFile" type="button">Descartar fichero</button>` : "") +
          (hasSnap ? `<button class="btn-sm" id="diffAccAll" type="button">Aceptar todo</button>` : "") +
          (hasSnap ? `<button class="btn-sm btn-danger" id="diffDiscAll" type="button">Descartar todo</button>` : "") +
          `<button class="btn-sm" id="diffBackCode" type="button">Código</button>` +
        `</div>` +
      `</div>` +
      (fileChips ? `<div class="diff-files">${fileChips}</div>` : "") +
      `<div class="diff-table-wrap">${tableHtml}</div>`;

    if (App.renderBreadcrumbs) App.renderBreadcrumbs();

    wrap.querySelectorAll("[data-diff-path]").forEach((btn) => {
      btn.onclick = () => App.openGitDiff(btn.getAttribute("data-diff-path"), diffRes.mode);
    });
    if ($("diffModeSnap")) $("diffModeSnap").onclick = () => App.openGitDiff(targetPath, "snapshot");
    $("diffModeHead").onclick = () => App.openGitDiff(targetPath, "head");
    $("diffSnapNew").onclick = () => App.captureGitSnapshot();
    $("diffBackCode").onclick = () => App.setRightView("code");
    if ($("diffAccFile")) $("diffAccFile").onclick = () => runGitAction("accept", targetPath);
    if ($("diffDiscFile")) $("diffDiscFile").onclick = () => runGitAction("discard", targetPath);
    if ($("diffAccAll")) $("diffAccAll").onclick = () => runGitAction("accept", "");
    if ($("diffDiscAll")) $("diffDiscAll").onclick = () => runGitAction("discard", "");
    if ($("topVerdictBtn")) $("topVerdictBtn").onclick = () => App.toggleProblemasPanel && App.toggleProblemasPanel();
    if ($("diffVerifyBtn")) $("diffVerifyBtn").onclick = () => App.runVerificar && App.runVerificar();
    App.renderVeredictoPanel();
  }

  async function runGitAction(action, relPath) {
    if (!state.repo) return;
    if (action === "discard") {
      const msg = relPath ? `¿Descartar los cambios de ${relPath}?` : "¿Descartar TODOS los cambios respecto al snapshot?";
      if (!confirm(msg)) return;
    }
    const q = `repo=${encodeURIComponent(state.repo)}` + (relPath ? `&path=${encodeURIComponent(relPath)}` : "");
    try {
      const res = await App.apiJson(`/api/git/${action}?${q}`, { method: "POST" });
      state.dirCache = {};
      await App.loadDir(state.repo, "");
      await App.refreshGitStatus(state.repo);
      await App.refreshVeredicto(state.repo);
      if (App.notifyFotoDecided) {
        const stillActive = Boolean(res.snapshot && res.snapshot.hasSnapshot && res.snapshot.changedCount > 0 && relPath);
        App.notifyFotoDecided(stillActive, state.repo);
      }
      if (state.file && Array.isArray(res.affectedPaths) && res.affectedPaths.includes(state.file)) {
        await App.openFile(state.file, state.hlLine, state.col, true);
      }
      if (action === "accept" || action === "discard") {
        await App.openGitDiff(relPath ? "" : "", state.diffMode);
      }
    } catch (err) {
      App.setBanner(`Error en git ${action}: ${err.message}`);
    }
  }

  App.openMapaView = async function (opts) {
    if (!state.repo) return;
    const o = opts || {};
    state.codeOpen = true;
    App.renderLayout();
    App.setRightView("mapa");
    const wrap = $("mapaWrap");
    wrap.innerHTML = `<div class="empty-box">Calculando mapa de llamadas…</div>`;

    const params = new URLSearchParams();
    params.set("repo", state.repo);
    if (o.from && o.to) {
      params.set("from", o.from);
      params.set("to", o.to);
    } else if (o.spec) {
      params.set("spec", o.spec);
    } else if (state.file) {
      params.set("file", state.file);
      params.set("line", String(state.hlLine || 1));
    } else {
      wrap.innerHTML = `<div class="empty-box"><p>Abre un fichero Java o indica un método (Clase.metodo) para ver el mapa.</p><button class="btn-sm" id="mapaBackBtn" type="button">Código</button></div>`;
      $("mapaBackBtn").onclick = () => App.setRightView("code");
      return;
    }

    try {
      const data = await App.apiJson(`/api/nav/mapa?${params.toString()}`);
      renderMapaView(data);
    } catch (err) {
      wrap.innerHTML = `<div class="empty-box"><p>No se pudo cargar el mapa: ${C.escapeHtml(err.message)}</p><button class="btn-sm" id="mapaBackBtn" type="button">Código</button></div>`;
      $("mapaBackBtn").onclick = () => App.setRightView("code");
    }
  };

  function renderMapaMethodList(items, emptyText) {
    if (!items || !items.length) {
      return `<p class="mapa-empty">${C.escapeHtml(emptyText)}</p>`;
    }
    return items.map((m) => {
      const badge = m.certain ? "" : `<span class="tag" title="Arista posible (dinámica o sobrecarga)">?</span>`;
      return `<div class="mapa-item">` +
        `<button class="mapa-jump" type="button" data-file="${C.escapeHtml(m.path)}" data-line="${m.line}">${C.escapeHtml(m.label)} <span class="mapa-loc">${C.escapeHtml(m.path)}:${m.line}</span></button>` +
        `${badge}` +
        `<button class="btn-ghost btn-sm mapa-center-btn" type="button" data-spec="${C.escapeHtml(m.label)}" title="Centrar mapa aquí">⌖</button>` +
        `</div>`;
    }).join("");
  }

  function renderMapaView(data) {
    const wrap = $("mapaWrap");
    const seedSpec = data.spec || (data.seeds && data.seeds[0] ? data.seeds[0].label : "");
    const header =
      `<div class="diff-bar">` +
        `<div class="diff-bar-l">` +
          `<input class="in-txt mapa-in" id="mapaSpecIn" type="text" value="${C.escapeHtml(seedSpec)}" placeholder="Clase.metodo">` +
          `<button class="btn-sm" id="mapaGoBtn" type="button">Buscar</button>` +
          `<input class="in-txt mapa-in" id="mapaToIn" type="text" placeholder="Camino hasta… (Clase.metodo)">` +
          `<button class="btn-sm" id="mapaPathBtn" type="button">Camino</button>` +
        `</div>` +
        `<div class="diff-bar-r">` +
          (data.mode === "neighborhood" && data.found ? `<button class="btn-sm" id="mapaSendAgentBtn" type="button">Enviar vecindario al agente</button>` : "") +
          `<button class="btn-sm" id="mapaBackCode" type="button">Código</button>` +
        `</div>` +
      `</div>`;

    if (data.mode === "path") {
      const body = data.found
        ? `<div class="mapa-col"><h4>Camino (${C.escapeHtml(data.from)} → ${C.escapeHtml(data.to)})</h4>${renderMapaMethodList(data.steps, "Sin camino")}</div>`
        : `<div class="empty-box">No hay camino de ${C.escapeHtml(data.from)} a ${C.escapeHtml(data.to)}.</div>`;
      wrap.innerHTML = header + `<div class="mapa-path-wrap">${body}</div>`;
    } else if (!data.found) {
      wrap.innerHTML = header + `<div class="empty-box">No se encontró ningún método Java en esa posición o especificación.</div>`;
    } else {
      const testsHtml = (data.tests && data.tests.length)
        ? data.tests.map((t) =>
            `<div class="mapa-item">` +
              `<button class="mapa-jump" type="button" data-file="${C.escapeHtml(t.path)}" data-line="${t.line}">${C.escapeHtml(t.name)}</button>` +
              `<button class="btn-sm mapa-run-test" type="button" data-test="${C.escapeHtml(t.name)}" title="Ejecutar test">▶</button>` +
            `</div>`
          ).join("")
        : `<p class="mapa-empty">Ningún test detectado.</p>`;

      wrap.innerHTML = header +
        `<div class="mapa-grid">` +
          `<div class="mapa-col"><h4>Llamadores (${(data.callers || []).length})</h4>${renderMapaMethodList(data.callers, "Sin llamadores")}</div>` +
          `<div class="mapa-col">` +
            `<h4>Centro</h4>${renderMapaMethodList(data.seeds, "—")}` +
            `<h4>Impacto (2 saltos: ${(data.impactCallers || []).length})</h4>${renderMapaMethodList(data.impactCallers, "Sin impacto adicional")}` +
            `<h4>Tests afectados (${(data.tests || []).length})</h4>${testsHtml}` +
          `</div>` +
          `<div class="mapa-col"><h4>Llamados (${(data.callees || []).length})</h4>${renderMapaMethodList(data.callees, "Sin llamados")}</div>` +
        `</div>`;
    }

    $("mapaBackCode").onclick = () => App.setRightView("code");
    $("mapaGoBtn").onclick = () => App.openMapaView({ spec: $("mapaSpecIn").value.trim() });
    $("mapaPathBtn").onclick = () => {
      const from = $("mapaSpecIn").value.trim();
      const to = $("mapaToIn").value.trim();
      if (from && to) App.openMapaView({ from, to });
    };
    if ($("mapaSendAgentBtn")) {
      $("mapaSendAgentBtn").onclick = () => {
        const prompt = C.formatMapaPrompt(data);
        if (!prompt) return;
        const ta = $("chatInput");
        ta.value = ta.value.trim() ? `${ta.value.trim()}\n\n${prompt}` : prompt;
        ta.focus();
      };
    }
    wrap.querySelectorAll(".mapa-jump").forEach((btn) => {
      btn.onclick = () => App.openFile(btn.getAttribute("data-file"), Number(btn.getAttribute("data-line") || 1), 1);
    });
    wrap.querySelectorAll(".mapa-center-btn").forEach((btn) => {
      btn.onclick = () => App.openMapaView({ spec: btn.getAttribute("data-spec") });
    });
    wrap.querySelectorAll(".mapa-run-test").forEach((btn) => {
      btn.onclick = () => App.runQuickTest(btn.getAttribute("data-test"));
    });
  }
})(window);
