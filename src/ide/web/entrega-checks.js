(function (root) {
  "use strict";

  // Paso «PR y checks» de la vista Entrega (M2): rojos y pendientes arriba con sus líneas clave,
  // el resto en una línea, «Volver a mirar» y repinte cada 60 s solo con el paso abierto y pendientes.

  const App = root.IdeApp;
  const C = App.C;
  const E = root.IdeEntrega;
  const $ = App.$;
  const state = App.state;
  const esc = C.escapeHtml;

  function linesHtml(lines) {
    return lines.map((l) => (l.clave ? `<span class="log-hl">${esc(l.texto)}</span>` : esc(l.texto))).join("\n");
  }

  function atencionHtml(a) {
    const chip = a.kind === "rojo"
      ? `<span class="chk-st err">ROJO</span>`
      : a.kind === "pendiente"
        ? `<span class="chk-st warn">PENDIENTE</span>`
        : `<span class="chk-st warn">SIN CLASIFICAR</span>`;
    const link = a.link ? `<a href="${esc(a.link)}" target="_blank" rel="noopener noreferrer">Abrir en GitHub</a>` : "";
    const log = a.lineas.length
      ? `<div class="log-box"><pre class="log-pre">${linesHtml(a.lineas)}</pre>` +
          (a.masLineas.length
            ? `<details><summary>${a.masLineas.length} líneas más (${a.totalLines} en total)</summary><pre class="log-pre">${linesHtml(a.masLineas)}</pre></details>`
            : "") +
        `</div>`
      : "";
    return `<div class="pr-card chk-att ${a.kind}">` +
      `<div class="pr-card-h"><span class="env-meta">${chip}<strong class="mono">${esc(a.name)}</strong>` +
        (a.workflow ? `<span class="env-dim">${esc(a.workflow)}</span>` : "") + `</span>${link}</div>` +
      log +
    `</div>`;
  }

  function restoHtml(checks, cls, etiqueta) {
    return checks.map((c) =>
      `<div class="chk-rest-row"><span class="chk-st ${cls}">${etiqueta}</span><span class="mono">${esc(c.name)}</span>` +
        (c.workflow ? `<span class="env-dim">${esc(c.workflow)}</span>` : "") + `</div>`).join("");
  }

  function render(rd) {
    if (!rd.checks) {
      return {
        title: "PR y checks",
        actions: [{ id: "checksRefreshBtn", label: "Volver a mirar" }],
        body: `<div class="empty-box">${esc(rd.checksError || "Mirando los checks…")}</div>`,
        bind: () => bind(rd),
      };
    }
    const vm = E.buildChecksViewModel(rd.checks);
    const aviso = vm.aviso ? `<div class="banner-box ${esc(vm.aviso.tone)}" role="status">${esc(vm.aviso.texto)}</div>` : "";
    const pr = vm.pr
      ? `<div class="pr-card"><div class="pr-card-h"><span class="env-meta">` +
          `<span class="pr-card-t">PR #${vm.pr.numero}</span>` +
          (vm.pr.borrador ? `<span class="tag">borrador</span>` : "") +
          (vm.pr.base ? `<span class="env-dim">→ ${esc(vm.pr.base)}</span>` : "") + `</span>` +
          (vm.pr.url ? `<a href="${esc(vm.pr.url)}" target="_blank" rel="noopener noreferrer">Abrir en GitHub</a>` : "") + `</div>` +
          `<div>${esc(vm.pr.titulo)}</div></div>`
      : "";
    const faltan = vm.faltan.length
      ? `<div class="banner-box err">${vm.faltan.map((m) => `<div><strong>Falta el check ${esc(m.name)}.</strong> ${esc(m.hint)}</div>`).join("")}</div>`
      : "";
    const resto = vm.lineaResto
      ? `<details class="chk-rest"${rd.checksRestOpen ? " open" : ""}><summary>${esc(vm.lineaResto)}</summary>` +
          restoHtml(vm.restoPasan, "ok", "PASA") + restoHtml(vm.restoSaltados, "warn", "SALTADO") + `</details>`
      : "";
    return {
      title: "PR y checks",
      tag: rd.checks.branch,
      chip: vm.chip,
      actions: [{ id: "checksRefreshBtn", label: rd.checksLoading ? "Mirando…" : "Volver a mirar" }],
      body: aviso + pr + faltan + vm.atencion.map(atencionHtml).join("") + resto,
      bind: () => bind(rd),
    };
  }

  function bind(rd) {
    const rest = document.querySelector("#entregaWrap .chk-rest");
    if (rest) rest.ontoggle = () => { rd.checksRestOpen = rest.open; };
    const btn = $("checksRefreshBtn");
    if (!btn) return;
    btn.disabled = rd.checksLoading;
    btn.onclick = () => App.refreshChecks(state.repo);
  }

  App.refreshChecks = async function (repoId) {
    const target = repoId || state.repo;
    if (!target) return null;
    const rd = App.entregaData(target);
    if (rd.checksLoading) return rd.checks;
    rd.checksLoading = true;
    if (target === state.repo) App.renderEntregaStep("checks");
    try {
      rd.checks = await App.apiJson(`/api/pr/checks?repo=${encodeURIComponent(target)}`);
      rd.checksError = "";
    } catch (err) {
      rd.checks = null;
      rd.checksError = `No se pudieron leer los checks: ${err.message}`;
    }
    rd.checksLoading = false;
    if (target === state.repo) App.renderEntregaStep("checks");
    return rd.checks;
  };

  App.entregaSteps.checks = { render, onOpen: (rd) => App.refreshChecks(state.repo) };

  setInterval(() => {
    if (!state.repo) return;
    const rd = App.entregaData();
    const vm = rd.checks ? E.buildChecksViewModel(rd.checks) : null;
    const stepOpen = state.rightView === "entrega" && state.entrega.step === "checks";
    if (E.shouldAutoRefresh({ stepOpen, vm })) App.refreshChecks(state.repo);
  }, E.CHECKS_REFRESH_MS);
})(globalThis);
