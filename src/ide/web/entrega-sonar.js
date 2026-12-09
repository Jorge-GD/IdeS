(function (root) {
  "use strict";

  // Paso «Sonar» de la vista Entrega (M3 a M5): carga del Excel por botón o arrastrando,
  // fecha del análisis y ficheros cambiados después, grupos por fichero o por familia con
  // cuántos no cuadran, filtros por tipo, gravedad y texto, y cada fila abre el fichero en su línea.

  const App = root.IdeApp;
  const C = App.C;
  const E = root.IdeEntrega;
  const $ = App.$;
  const state = App.state;
  const esc = C.escapeHtml;

  function rowHtml(row) {
    const v = E.sonarRowView(row);
    const ref = `<button class="ref srow-ref" type="button" data-file="${esc(v.file)}" data-line="${v.line}" title="${esc(v.title)}" ${v.clickable ? "" : "disabled"}>${esc(v.label)}</button>`;
    return `<div class="srow ${v.cuadra ? "" : "bad"}">` +
      `<span class="sev sev-${esc(v.severity.toLowerCase())}">${esc(v.severity)}</span>${ref}` +
      `<span class="srow-msg">${esc(v.message)}</span>` +
      (v.motivo ? `<span class="srow-why">${esc(v.motivo)}</span>` : "") +
    `</div>`;
  }

  function groupHtml(g, ui) {
    const open = Boolean(ui.open[`${ui.vista}|${g.key}`]);
    return `<div class="sg ${open ? "open" : ""}">` +
      `<button class="sg-h" type="button" data-key="${esc(g.key)}" aria-expanded="${open}">` +
        `<span class="sg-caret">${open ? "▾" : "▸"}</span>` +
        `<span class="sg-k">${esc(g.key)}</span>` +
        `<span class="sg-n">${g.total}</span>` +
        (g.noCuadran ? `<span class="sg-bad">${g.noCuadran} no cuadra${g.noCuadran === 1 ? "" : "n"}</span>` : "") +
      `</button>` +
      (open ? `<div class="sg-rows">${g.rows.map(rowHtml).join("")}</div>` : "") +
    `</div>`;
  }

  // Solo repinta la lista y el contador: así escribir en el filtro no pierde el foco ni repinta la página.
  function renderList(rd) {
    const list = $("sonarList");
    if (!list || !rd.sonarIdx) return;
    const ui = rd.sonarUi;
    const res = E.sonarGroups(rd.sonarIdx, ui);
    list.innerHTML = res.groups.length
      ? res.groups.map((g) => groupHtml(g, ui)).join("")
      : `<div class="env-dim">Ningún hallazgo con ese filtro.</div>`;
    $("sonarCount").textContent = `${res.total} hallazgo${res.total === 1 ? "" : "s"} en ${res.groups.length} grupo${res.groups.length === 1 ? "" : "s"} · ${res.noCuadran} no cuadra${res.noCuadran === 1 ? "" : "n"}`;
  }

  function optionsHtml(values, current, all) {
    return `<option value="">${all}</option>` + values.map((v) => `<option value="${esc(v)}" ${v === current ? "selected" : ""}>${esc(v)}</option>`).join("");
  }

  function dropzoneHtml(rd) {
    return `<div class="sonar-drop" id="sonarDrop">` +
      `<div>Arrastra aquí el Excel de Sonar (.xlsx) o pulsa «Cargar Excel».</div>` +
      `<button class="btn-sm btn-p" id="sonarPickBtn" type="button" ${rd.sonarUi.cargando ? "disabled" : ""}>${rd.sonarUi.cargando ? "Cargando…" : "Cargar Excel"}</button>` +
    `</div>`;
  }

  function render(rd) {
    const ui = rd.sonarUi;
    const vm = E.buildSonarViewModel(rd.sonar);
    const err = ui.error ? `<div class="banner-box err" role="alert">${esc(ui.error)}</div>` : "";
    const picker = `<input type="file" id="sonarFile" accept=".xlsx" class="hidden" aria-label="Excel de Sonar">`;
    const actions = [{ id: "sonarHeadBtn", label: ui.cargando ? "Cargando…" : "Cargar Excel" }];
    if (!vm.loaded) {
      return { title: "Sonar", actions, body: `${picker}${err}${dropzoneHtml(rd)}`, bind: () => bind(rd) };
    }
    const opts = E.sonarFilterOptions(rd.sonar);
    const aviso = vm.viejo ? `<div class="banner-box warn" role="status">${esc(vm.aviso)}</div>` : "";
    const reglas = vm.reglas.length
      ? `<details class="pr-card sonar-rules"><summary>Issues by Rule · ${vm.reglas.length} regla${vm.reglas.length === 1 ? "" : "s"}</summary>` +
          `<table class="sonar-table"><thead><tr><th>Regla</th><th>Hallazgos</th></tr></thead><tbody>` +
          vm.reglas.map((r) => `<tr><td class="mono">${esc(r.ruleName)}</td><td>${r.count}</td></tr>`).join("") +
          `</tbody></table></details>`
      : "";
    const body =
      `${picker}${err}${aviso}` +
      `<div class="pr-card">` +
        `<div class="env-dim">Fichero: <span class="mono">${esc(vm.archivo)}</span></div>` +
        (vm.viejo ? "" : `<div class="env-dim">${esc(vm.resumen)}</div>`) +
        `<div class="env-dim">${vm.total} hallazgos leídos · ${vm.noCuadran} no cuadran con el código (${esc(vm.porcentaje)}).</div>` +
        `<div class="sonar-filters">` +
          `<span class="seg" role="group" aria-label="Agrupar por">` +
            `<button class="seg-btn ${ui.vista === "fichero" ? "active" : ""}" type="button" data-vista="fichero">Por fichero</button>` +
            `<button class="seg-btn ${ui.vista === "familia" ? "active" : ""}" type="button" data-vista="familia">Por familia</button>` +
          `</span>` +
          `<select class="head-sel" id="sonarTipo" aria-label="Tipo">${optionsHtml(opts.tipos, ui.tipo, "Todos los tipos")}</select>` +
          `<select class="head-sel" id="sonarGrav" aria-label="Gravedad">${optionsHtml(opts.gravedades, ui.gravedad, "Todas las gravedades")}</select>` +
          `<input class="in-txt env-grow" id="sonarTexto" type="search" placeholder="Filtrar por texto, fichero o familia" aria-label="Filtrar por texto" value="${esc(ui.texto)}">` +
        `</div>` +
        `<div class="env-dim" id="sonarCount"></div>` +
        `<div class="sonar-list" id="sonarList"></div>` +
      `</div>` +
      reglas;
    return { title: "Sonar", chip: { texto: vm.badge, tone: vm.cls === "ok" ? "st-verde" : "st-err" }, actions, body, bind: () => bind(rd) };
  }

  function bind(rd) {
    const ui = rd.sonarUi;
    const pick = () => $("sonarFile").click();
    $("sonarHeadBtn").onclick = pick;
    if ($("sonarPickBtn")) $("sonarPickBtn").onclick = pick;
    $("sonarFile").onchange = (ev) => {
      const file = ev.target.files[0];
      ev.target.value = "";
      if (file) App.cargarSonar(file);
    };
    if (!$("sonarList")) return;
    document.querySelectorAll("#entregaWrap .seg-btn[data-vista]").forEach((b) => {
      b.onclick = () => { ui.vista = b.getAttribute("data-vista"); App.renderEntrega(); };
    });
    $("sonarTipo").onchange = (ev) => { ui.tipo = ev.target.value; renderList(rd); };
    $("sonarGrav").onchange = (ev) => { ui.gravedad = ev.target.value; renderList(rd); };
    $("sonarTexto").oninput = (ev) => { ui.texto = ev.target.value; renderList(rd); };
    $("sonarList").onclick = (ev) => {
      const ref = ev.target.closest(".srow-ref");
      if (ref) {
        if (!ref.disabled) App.openFile(ref.getAttribute("data-file"), Number(ref.getAttribute("data-line") || 1), 1);
        return;
      }
      const head = ev.target.closest(".sg-h");
      if (!head) return;
      const key = `${ui.vista}|${head.getAttribute("data-key")}`;
      ui.open[key] = !ui.open[key];
      renderList(rd);
    };
    renderList(rd);
  }

  App.refreshSonar = async function (repoId) {
    const target = repoId || state.repo;
    if (!target) return null;
    const rd = App.entregaData(target);
    try {
      rd.sonar = await App.apiJson(`/api/sonar?repo=${encodeURIComponent(target)}`);
      rd.sonarIdx = rd.sonar.loaded ? E.sonarIndex(rd.sonar) : null;
    } catch (err) {
      rd.sonar = null;
      rd.sonarIdx = null;
      rd.sonarUi.error = `No se pudo leer el informe de Sonar: ${err.message}`;
    }
    if (target === state.repo) App.renderEntregaStep("sonar");
    return rd.sonar;
  };

  App.cargarSonar = async function (file) {
    const rd = App.entregaData();
    if (rd.sonarUi.cargando) return;
    rd.sonarUi.cargando = true;
    rd.sonarUi.error = "";
    App.renderEntregaStep("sonar");
    try {
      rd.sonar = await App.apiJson(E.sonarUploadUrl(state.repo, file.name), {
        method: "POST",
        headers: { "Content-Type": "application/octet-stream" },
        body: file,
      });
      rd.sonarIdx = E.sonarIndex(rd.sonar);
      rd.sonarUi.open = {};
    } catch (err) {
      rd.sonarUi.error = err.message;
    }
    rd.sonarUi.cargando = false;
    App.renderEntregaStep("sonar");
  };

  App.entregaSteps.sonar = { render };

  const wrap = $("entregaWrap");
  if (wrap) {
    wrap.addEventListener("dragover", (ev) => {
      if (state.entrega.step !== "sonar") return;
      ev.preventDefault();
      wrap.classList.add("dragging");
    });
    wrap.addEventListener("dragleave", () => wrap.classList.remove("dragging"));
    wrap.addEventListener("drop", (ev) => {
      if (state.entrega.step !== "sonar") return;
      ev.preventDefault();
      wrap.classList.remove("dragging");
      const file = ev.dataTransfer && ev.dataTransfer.files[0];
      if (file) App.cargarSonar(file);
    });
  }
})(globalThis);
