(function (root) {
  "use strict";

  const App = root.IdeApp;
  const C = App.C;
  const E = root.IdeEntrega;
  const $ = App.$;
  const state = App.state;
  const esc = C.escapeHtml;

  // Estado de la vista por repositorio. Cada paso se registra en App.entregaSteps con
  // render(rd) -> {title, tag, chip, actions, body, bind(wrap, rd)} y, opcional, onOpen(rd).
  state.entrega = { step: "prepush", byRepo: {} };
  App.entregaSteps = {};

  App.entregaData = function (repoId) {
    const id = repoId || state.repo;
    if (!state.entrega.byRepo[id]) {
      state.entrega.byRepo[id] = {
        envio: null,
        envioError: "",
        checks: null,
        checksError: "",
        checksLoading: false,
        sonar: null,
        sonarIdx: null,
        ramaVista: "",
        avisoRama: "",
        focoPaso3: false,
        sentHash: "",
        draft: { message: "", files: {}, remote: "", titulo: null, cuerpo: null },
        msg: {},
        busy: "",
        confirmando: false,
        sonarUi: { vista: "fichero", tipo: "", gravedad: "", texto: "", open: {}, error: "", cargando: false },
      };
    }
    return state.entrega.byRepo[id];
  };

  App.entregaPost = function (path, options) {
    return App.apiJson(`${path}?repo=${encodeURIComponent(state.repo)}`, Object.assign({ method: "POST" }, options));
  };

  function postJson(path, body) {
    return App.entregaPost(path, {
      headers: { "Content-Type": "application/json; charset=utf-8" },
      body: JSON.stringify(body),
    });
  }

  function copyText(text, btn, originalLabel) {
    const val = String(text || "");
    const done = () => {
      if (!btn) return;
      btn.textContent = "Copiado";
      setTimeout(() => { btn.textContent = originalLabel; }, 1200);
    };
    if (navigator.clipboard && typeof navigator.clipboard.writeText === "function") {
      navigator.clipboard.writeText(val).then(done).catch(() => fallbackCopy(val, done));
    } else {
      fallbackCopy(val, done);
    }
  }

  function fallbackCopy(val, done) {
    try {
      const ta = document.createElement("textarea");
      ta.value = val;
      ta.style.position = "fixed";
      ta.style.opacity = "0";
      document.body.appendChild(ta);
      ta.select();
      document.execCommand("copy");
      ta.remove();
      done();
    } catch (_) {}
  }

  // ---------------------------------------------------------------- barra lateral y pasos

  App.setLeftView = function (view) {
    state.leftView = view === "entrega" ? "entrega" : "files";
    const isEntrega = state.leftView === "entrega";
    if ($("viewFilesBtn")) $("viewFilesBtn").classList.toggle("active", !isEntrega);
    if ($("viewEntregaBtn")) $("viewEntregaBtn").classList.toggle("active", isEntrega);
    if ($("sideFilesWrap")) $("sideFilesWrap").classList.toggle("hidden", isEntrega);
    if ($("sideEntrega")) $("sideEntrega").classList.toggle("hidden", !isEntrega);
    if (isEntrega) {
      App.renderEntregaSidebar();
    }
  };

  App.renderEntregaSidebar = function () {
    const list = $("entregaStepsList");
    if (!list || !state.repo) return;
    const rd = App.entregaData();
    const raw = state.prepushByRepo[state.repo];
    const steps = E.buildStepsViewModel({
      prepush: raw ? C.buildPrepushViewModel(raw) : null,
      checks: rd.checks ? E.buildChecksViewModel(rd.checks) : null,
      sonar: rd.sonar ? E.buildSonarViewModel(rd.sonar) : null,
      active: state.entrega.step,
      olvidado: Boolean(rd.avisoRama),
    });
    list.innerHTML = steps.map((s) =>
      `<button class="step-item ${s.active ? "active" : ""}" type="button" data-step="${esc(s.id)}">` +
        `<div class="step-l"><span class="step-name">${esc(s.name)}</span><span class="step-sub">${esc(s.sub)}</span></div>` +
        `<span class="step-badge ${esc(s.cls)}">${esc(s.badge)}</span>` +
      `</button>`).join("");
    list.querySelectorAll(".step-item").forEach((btn) => {
      btn.onclick = () => App.openEntregaStep(btn.getAttribute("data-step"));
    });
  };

  // Repinta la vista solo si ese paso es el que se ve; si no, solo la barra lateral.
  App.renderEntregaStep = function (id) {
    if (state.rightView === "entrega" && state.entrega.step === id) {
      App.renderEntrega();
    } else if (state.leftView === "entrega") {
      App.renderEntregaSidebar();
    }
  };

  // C6: al entrar en un paso se relee la rama. Si cambió, el paso no se carga solo: se avisa y espera a «Volver a comprobar».
  App.openEntregaStep = async function (id) {
    state.entrega.step = App.entregaSteps[id] ? id : "prepush";
    App.renderEntrega();
    if ((await App.checkBranch(state.repo)).cambio) return;
    const step = App.entregaSteps[state.entrega.step];
    if (step.onOpen) await step.onOpen(App.entregaData());
  };

  function headerHtml(h) {
    return `<div class="diff-bar">` +
      `<div class="diff-bar-l">` +
        `<span class="pr-card-t">${esc(h.title)}</span>` +
        (h.tag ? `<span class="tag">${esc(h.tag)}</span>` : "") +
        (h.chip ? `<span class="v-chip ${esc(h.chip.tone)}">${esc(h.chip.texto)}</span>` : "") +
      `</div>` +
      `<div class="diff-bar-r">` +
        h.actions.map((a) => `<button class="btn-sm" id="${esc(a.id)}" type="button">${esc(a.label)}</button>`).join("") +
        `<button class="btn-sm" id="entregaBackCodeBtn" type="button">Código</button>` +
      `</div>` +
    `</div>`;
  }

  const NOMBRES_PASO = { prepush: "Antes del push", checks: "PR y checks", sonar: "Sonar" };
  App.entregaPasoNombre = () => NOMBRES_PASO[state.entrega.step];

  App.renderEntrega = function () {
    App.renderEntregaSidebar();
    const wrap = $("entregaWrap");
    if (!wrap) return;
    if (!state.repo) {
      wrap.innerHTML = `<div class="empty-box">Selecciona un repositorio.</div>`;
      return;
    }
    const rd = App.entregaData();
    const before = wrap.querySelector(".entrega-body");
    const scrollTop = before && before.dataset.step === state.entrega.step ? before.scrollTop : 0;
    const view = App.entregaSteps[state.entrega.step].render(rd);
    const avisoRama = rd.avisoRama ? `<div class="banner-box warn" id="avisoRama" role="status">${esc(rd.avisoRama)}</div>` : "";
    wrap.innerHTML = headerHtml(view) + `<div class="entrega-body" data-step="${esc(state.entrega.step)}">${avisoRama}${view.body}</div>`;
    wrap.querySelector(".entrega-body").scrollTop = scrollTop;
    if (App.renderBreadcrumbs) App.renderBreadcrumbs();
    $("entregaBackCodeBtn").onclick = () => App.setRightView("code");
    view.bind(wrap, rd);
    wrap.querySelectorAll(".entrega-ref").forEach((btn) => {
      btn.onclick = () => {
        const file = btn.getAttribute("data-file");
        const line = Number(btn.getAttribute("data-line") || 1);
        if (file) App.openFile(file, line, 1);
      };
    });
  };

  // ---------------------------------------------------------------- paso 1: Antes del push

  function refHtml(loc) {
    return loc
      ? `<button class="ref entrega-ref" type="button" data-file="${esc(loc.file)}" data-line="${loc.line}" title="${esc(loc.full)}">${esc(loc.label)}</button>`
      : "";
  }

  function msgHtml(out, busyText) {
    if (busyText) return `<div class="env-msg">${esc(busyText)}</div>`;
    if (!out) return "";
    const link = out.url ? ` <a href="${esc(out.url)}" target="_blank" rel="noopener noreferrer">${esc(out.url)}</a>` : "";
    const salida = out.detalle
      ? `<details class="env-out"><summary>Salida</summary><pre class="pr-pre">${esc(out.detalle)}</pre></details>`
      : "";
    return `<div class="env-msg ${out.ok ? "ok" : "err"}" role="status">${esc(out.texto)}${link}${salida}</div>`;
  }

  function selectedFiles(rd, vm) {
    return vm.files.filter((f) => rd.draft.files[f]);
  }

  function enviarHtml(rd, vm) {
    const d = rd.draft;
    const sel = selectedFiles(rd, vm);
    const canCommit = !rd.busy && E.commitBody(sel, d.message) !== null;
    const remoteNow = d.remote || vm.remote;
    const fileRows = vm.files.map((f) =>
      `<label class="file-row"><input type="checkbox" data-file="${esc(f)}" ${d.files[f] ? "checked" : ""}><span class="mono">${esc(f)}</span></label>`).join("");
    const commitsHtml = vm.commits.map((c) => `<div><span class="commit-h">${esc(c.hash)}</span> ${esc(c.subject)}</div>`).join("");
    const remoteHtml = vm.elegirRemoto
      ? `<select class="head-sel" id="remoteSel" aria-label="Remoto">` +
          `<option value="">Elige remoto…</option>` +
          vm.remotes.map((r) => `<option value="${esc(r)}" ${r === remoteNow ? "selected" : ""}>${esc(r)}</option>`).join("") +
        `</select>`
      : (vm.remote ? `<span class="tag">${esc(vm.remote)}</span>` : "");
    const canPush = !rd.busy && E.canPushWith(vm, d.remote);
    const pushLabel = vm.enviado
      ? `Enviado ✓ ${esc(vm.hashCorto)}`
      : `Push${remoteNow ? ` a ${esc(remoteNow)}` : ""}`;
    const confirmHtml = rd.confirmando && vm.needsConfirm
      ? `<div class="confirm-card">` +
          `<div class="pr-card-h"><span class="pr-card-t">Hay comprobaciones mal</span><span class="v-chip st-err">${vm.mal.length} MAL</span></div>` +
          vm.mal.map((m) => `<div class="env-mal-row"><strong>${esc(m.nombre)}</strong> ${esc(m.detalle)} ${refHtml(m.loc)}</div>`).join("") +
          `<div class="env-row"><button class="btn-sm" id="pushCancelBtn" type="button">Cancelar</button>` +
          `<button class="btn-sm btn-danger" id="pushForceBtn" type="button" ${rd.busy ? "disabled" : ""}>Enviar igualmente</button></div>` +
        `</div>`
      : "";
    const titulo = d.titulo === null ? vm.tituloPropuesto : d.titulo;
    const cuerpo = d.cuerpo === null ? vm.cuerpoPropuesto : d.cuerpo;
    return `<div class="pr-card" id="enviarCard">` +
      `<div class="pr-card-h"><span class="pr-card-t">Enviar</span>` +
        `<span class="env-meta"><span class="tag">${esc(vm.branch)}</span>${vm.base ? `<span class="env-dim">→ ${esc(vm.base)}</span>` : ""}<span class="tag">${esc(vm.hashCorto)}</span></span>` +
      `</div>` +
      `<div class="env-sec">` +
        `<div class="env-h"><span class="env-t">1 · Commit</span><span class="env-dim">${vm.files.length ? `${vm.files.length} fichero${vm.files.length > 1 ? "s" : ""} con cambios` : "sin cambios pendientes"}</span>` +
          (vm.files.length ? `<button class="btn-sm" id="markAllBtn" type="button">Marcar todos</button>` : "") + `</div>` +
        (vm.files.length ? `<div class="file-list">${fileRows}</div>` : "") +
        `<div class="env-row"><input class="in-txt env-grow" id="commitMsg" type="text" placeholder="Mensaje del commit" aria-label="Mensaje del commit" value="${esc(d.message)}">` +
          `<button class="btn-sm" id="commitBtn" type="button" ${canCommit ? "" : "disabled"}>Commit</button></div>` +
        msgHtml(rd.msg.commit, rd.busy === "commit" ? "Haciendo el commit…" : "") +
      `</div>` +
      `<div class="env-sec">` +
        `<div class="env-h"><span class="env-t">2 · Push</span><span class="env-dim">${esc(vm.resumenCommits)}</span></div>` +
        `<div class="env-dim">${esc(vm.frenteCommits)}</div>` +
        (commitsHtml ? `<div class="commit-list">${commitsHtml}</div>` : "") +
        `<div class="env-row">${remoteHtml}<button class="btn-sm btn-p" id="pushBtn" type="button" ${canPush ? "" : "disabled"}>${pushLabel}</button></div>` +
        (vm.bloqueoPush && !vm.enviado ? `<div class="env-dim">${esc(vm.bloqueoPush)}</div>` : "") +
        confirmHtml +
        msgHtml(rd.msg.push, rd.busy === "push" ? "Enviando…" : "") +
      `</div>` +
      `<div class="env-sec${rd.focoPaso3 ? " env-foco" : ""}" id="envioPaso3" tabindex="-1">` +
        `<div class="env-h"><span class="env-t">3 · PR en borrador</span>` +
          (vm.base ? `<span class="env-dim">contra ${esc(vm.base)}</span>` : "") + `</div>` +
        `<div class="env-row"><input class="in-txt env-grow" id="prTitle" type="text" placeholder="Título de la PR" aria-label="Título de la PR" value="${esc(titulo)}">` +
          `<button class="btn-sm" id="copyPrTitleBtn" type="button">Copiar título</button></div>` +
        `<textarea class="in-txt env-body" id="prBody" rows="4" aria-label="Cuerpo de la PR" spellcheck="false">${esc(cuerpo)}</textarea>` +
        `<div class="env-row"><button class="btn-sm btn-p" id="crearBtn" type="button" ${vm.canCrear ? "" : `title="${esc(vm.bloqueoCrear)}" `}${rd.busy || !vm.canCrear ? "disabled" : ""}>Crear PR en borrador</button>` +
          `<button class="btn-sm" id="copyPrBodyBtn" type="button">Copiar cuerpo</button></div>` +
        (vm.canCrear ? "" : `<div class="env-dim" id="crearBloqueo">${esc(vm.bloqueoCrear)}</div>`) +
        msgHtml(rd.msg.crear, rd.busy === "crear" ? "Creando la PR…" : "") +
      `</div>` +
    `</div>`;
  }

  function renderPrepush(rd) {
    const raw = state.prepushByRepo[state.repo];
    if (!raw) {
      const sinMirar = Boolean(rd.avisoRama);
      return {
        title: "Antes del push",
        actions: sinMirar ? [{ id: "entregaRefreshBtn", label: "Volver a comprobar" }] : [],
        body: `<div class="empty-box">${sinMirar ? "Sin comprobar: pulsa «Volver a comprobar»." : "Comprobando estado antes del push…"}</div>`,
        bind: () => bindPrepush(rd, null),
      };
    }
    const vm = C.buildPrepushViewModel(raw);
    const configBanner = vm.showConfigExample
      ? `<div class="banner-box">` +
          `<div class="pr-card-h">` +
            `<strong>Sin .idefalso/pr.properties en este repositorio</strong>` +
            `<button class="btn-sm" id="copyExamplePropsBtn" type="button">Copiar ejemplo</button>` +
          `</div>` +
          `<div>Crea <code>.idefalso/pr.properties</code> para activar las comprobaciones de rama, cobertura, puertas, marcadores, parent y marca de título:</div>` +
          `<pre class="pr-pre">${esc(C.EXAMPLE_PR_PROPERTIES)}</pre>` +
        `</div>`
      : "";
    const rows = vm.checks.map((c) => {
      const act = c.accion === "verificar" ? `<button class="btn-sm" type="button" data-act="verificar">Verificar</button>` : "";
      return `<div class="chk-row ${c.rowCls}">` +
        `<span class="chk-st ${c.cls}">${esc(c.lbl)}</span>` +
        `<span class="chk-nm">${esc(c.nombre)}</span>` +
        `<span class="chk-det" title="${esc(c.detalle)}">${esc(c.texto)}</span>` +
        act + refHtml(c.loc) +
      `</div>`;
    }).join("");
    const envio = rd.envio ? E.buildEnvioViewModel(rd.envio, { sentHash: rd.sentHash }) : null;
    const enviar = envio
      ? enviarHtml(rd, envio)
      : `<div class="pr-card"><span class="pr-card-t">Enviar</span><div class="env-dim">${esc(rd.envioError || (rd.avisoRama ? "Sin comprobar." : "Mirando lo que se va a enviar…"))}</div></div>`;
    return {
      title: "Antes del push",
      tag: vm.branch,
      chip: { texto: vm.badge, tone: vm.tone },
      actions: [{ id: "entregaRefreshBtn", label: "Volver a comprobar" }],
      body: `${configBanner}<div class="pr-card"><div class="chk-list">${rows}</div></div>${enviar}`,
      bind: (wrap) => bindPrepush(rd, envio),
    };
  }

  function bindPrepush(rd, envio) {
    if ($("entregaRefreshBtn")) {
      $("entregaRefreshBtn").onclick = () => {
        App.refreshPrepush(state.repo);
        App.refreshEnvio(state.repo);
      };
    }
    if ($("copyExamplePropsBtn")) {
      $("copyExamplePropsBtn").onclick = () => copyText(C.EXAMPLE_PR_PROPERTIES, $("copyExamplePropsBtn"), "Copiar ejemplo");
    }
    document.querySelectorAll("#entregaWrap [data-act=verificar]").forEach((b) => {
      b.onclick = () => App.runVerificar && App.runVerificar();
    });
    if (!envio) return;
    const d = rd.draft;
    const refreshCommitBtn = () => {
      $("commitBtn").disabled = !!rd.busy || E.commitBody(selectedFiles(rd, envio), d.message) === null;
    };
    document.querySelectorAll("#enviarCard input[type=checkbox]").forEach((cb) => {
      cb.onchange = () => {
        d.files[cb.getAttribute("data-file")] = cb.checked;
        refreshCommitBtn();
      };
    });
    if ($("markAllBtn")) {
      $("markAllBtn").onclick = () => {
        envio.files.forEach((f) => { d.files[f] = true; });
        App.renderEntrega();
      };
    }
    $("commitMsg").oninput = (ev) => { d.message = ev.target.value; refreshCommitBtn(); };
    $("commitBtn").onclick = () => doCommit(rd, envio);
    if ($("remoteSel")) {
      $("remoteSel").onchange = (ev) => { d.remote = ev.target.value; App.renderEntrega(); };
    }
    $("pushBtn").onclick = () => doPush(rd, envio, false);
    if ($("pushForceBtn")) $("pushForceBtn").onclick = () => doPush(rd, envio, true);
    if ($("pushCancelBtn")) $("pushCancelBtn").onclick = () => { rd.confirmando = false; App.renderEntrega(); };
    $("prTitle").oninput = (ev) => { d.titulo = ev.target.value; };
    $("prBody").oninput = (ev) => { d.cuerpo = ev.target.value; };
    $("copyPrTitleBtn").onclick = () => copyText($("prTitle").value, $("copyPrTitleBtn"), "Copiar título");
    $("copyPrBodyBtn").onclick = () => copyText($("prBody").value, $("copyPrBodyBtn"), "Copiar cuerpo");
    $("crearBtn").onclick = () => doCrear(rd, envio);
    if (rd.focoPaso3) {
      rd.focoPaso3 = false;
      const paso3 = $("envioPaso3");
      if (paso3) {
        paso3.focus({ preventScroll: true });
        paso3.scrollIntoView({ block: "nearest" });
      }
    }
  }

  async function runAction(rd, kind, call, ctx) {
    rd.busy = kind;
    rd.msg[kind] = null;
    App.renderEntrega();
    let out;
    try {
      out = E.actionOutcome(kind, await call(), ctx);
    } catch (err) {
      out = { ok: false, texto: `No se pudo: ${err.message}`, detalle: "", url: "", motivo: "", pedirConfirmar: false, recargar: false };
    }
    rd.busy = "";
    rd.msg[kind] = out;
    return out;
  }

  async function doCommit(rd, envio) {
    const body = E.commitBody(selectedFiles(rd, envio), rd.draft.message);
    if (!body || rd.busy) return;
    const out = await runAction(rd, "commit", () => postJson("/api/pr/commit", body));
    if (out.ok) {
      rd.draft.message = "";
      rd.draft.files = {};
    }
    await refreshAfter(out);
  }

  async function doPush(rd, envio, confirmarMal) {
    if (rd.busy || !E.canPushWith(envio, rd.draft.remote)) return;
    if (envio.needsConfirm && !confirmarMal) {
      rd.confirmando = true;
      App.renderEntrega();
      return;
    }
    rd.confirmando = false;
    const body = E.pushBody(envio, rd.draft.remote, confirmarMal);
    const out = await runAction(rd, "push", () => postJson("/api/pr/push", body), { remote: body.remoto });
    if (out.ok) rd.sentHash = envio.head;
    if (out.pedirConfirmar) rd.confirmando = true;
    await refreshAfter(out);
    await seguirTras("push", out, rd);
  }

  async function doCrear(rd, envio) {
    if (rd.busy) return;
    const d = rd.draft;
    const body = E.crearBody(envio,
      d.titulo === null ? envio.tituloPropuesto : d.titulo,
      d.cuerpo === null ? envio.cuerpoPropuesto : d.cuerpo);
    const out = await runAction(rd, "crear", () => postJson("/api/pr/crear", body));
    if (out.ok) rd.checks = null;
    await refreshAfter(out);
    await seguirTras("crear", out, rd);
  }

  // C1: el push se queda y lleva el foco al paso 3 (o ya a «PR y checks» si hay PR abierta); crear la PR lleva a verla.
  // Solo si el usuario sigue en «Antes del push» de ese repo: no se le arrastra desde otro paso.
  async function seguirTras(kind, out, rd) {
    const repo = state.repo;
    const sigueAqui = () => state.repo === repo && state.rightView === "entrega" && state.entrega.step === "prepush";
    if (!sigueAqui()) return;
    const checks = kind === "push" && out.ok && App.refreshChecks ? await App.refreshChecks(repo) : null;
    if (!sigueAqui()) return;
    const next = E.pasoTrasAccion(kind, out, checks);
    if (next.paso !== state.entrega.step) {
      await App.openEntregaStep(next.paso);
    } else if (next.foco === "pr") {
      rd.focoPaso3 = true;
      App.renderEntrega();
    }
  }

  App.entregaAcciones = { commit: doCommit, push: doPush, crear: doCrear };

  async function refreshAfter(out) {
    if (out.recargar) {
      await Promise.all([
        App.refreshEnvio(state.repo),
        App.refreshPrepush(state.repo),
        App.refreshGitStatus ? App.refreshGitStatus(state.repo) : Promise.resolve(),
      ]);
    }
    App.renderEntrega();
  }

  // Al entrar en este paso se carga lo que falte (por ejemplo, si la primera lectura falló) y siempre se vuelve a
  // leer lo que sale (R5-11): un commit hecho fuera de la ventana cambia ese resultado sin avisar. Con el aviso de
  // rama cambiada no se carga nada solo: lo pide el usuario.
  async function openPrepush(rd) {
    if (rd.avisoRama) return;
    const loads = [App.refreshEnvio(state.repo)];
    if (!state.prepushByRepo[state.repo]) loads.push(App.refreshPrepush(state.repo));
    await Promise.all(loads);
  }

  App.entregaSteps.prepush = { render: renderPrepush, onOpen: openPrepush };

  // ---------------------------------------------------------------- carga de datos

  // C6: la rama se relee al entrar en un paso y al volver el foco a la ventana. Lo hecho en una rama
  // (resultados de los botones, hash enviado, borrador de la PR y sus checks) no vale para otra rama ni para
  // otro repo: si cambió, se olvida, se dice y la barra de abajo enseña la rama de ahora. Con cambio, nada
  // se vuelve a cargar solo: el usuario pulsa «Volver a comprobar».
  let ramaEnVuelo = null;

  App.checkBranch = function (repoId) {
    if (ramaEnVuelo) return ramaEnVuelo;
    ramaEnVuelo = leerRamas(repoId || state.repo).finally(() => { ramaEnVuelo = null; });
    return ramaEnVuelo;
  };

  async function leerRamas(target) {
    if (!target) return { cambio: false };
    App.entregaData(target);
    try {
      await App.refreshRepos();
    } catch (_) {
      return { cambio: false };
    }
    let cambio = false;
    for (const [id, rd] of Object.entries(state.entrega.byRepo)) {
      const repo = state.repos.find((r) => r.id === id);
      if (!repo || !E.observarRama(rd, id, repo.branch)) continue;
      delete state.prepushByRepo[id];
      rd.avisoRama = E.AVISO_RAMA;
      if (id === target) cambio = true;
    }
    if (App.renderStatus) App.renderStatus();
    if (cambio) {
      if (App.renderCenter) App.renderCenter();
      App.renderEntregaStep(state.entrega.step);
    }
    return { cambio };
  }

  // R5-11: con la misma rama y el paso «Antes del push» a la vista, también se vuelve a leer lo que sale: un commit
  // hecho en la terminal cambia la HEAD sin cambiar la rama. Con el aviso de rama o una acción en curso, no se toca.
  App.onFocusBack = async function () {
    const repo = state.repo;
    const res = await App.checkBranch(repo);
    const rd = repo ? App.entregaData(repo) : null;
    const mirando = state.rightView === "entrega" && state.entrega.step === "prepush";
    if (!res.cambio && rd && mirando && !rd.avisoRama && !rd.busy) await App.refreshEnvio(repo);
    return res;
  };

  // Lo hecho en una rama no vale para otra: la tarjeta enseña lo que se va a enviar ahora.
  function forgetOtherBranch(rd, envio) {
    E.observarRama(rd, envio.repo, envio.branch);
  }

  function resultsRead(rd) {
    rd.avisoRama = "";
  }

  App.refreshEnvio = async function (repoId) {
    const target = repoId || state.repo;
    if (!target) return null;
    const rd = App.entregaData(target);
    const antes = rd.envio;
    let igual = false;
    try {
      const envio = await App.apiJson(`/api/pr/envio?repo=${encodeURIComponent(target)}`);
      igual = Boolean(antes) && JSON.stringify(antes) === JSON.stringify(envio);
      forgetOtherBranch(rd, envio);
      resultsRead(rd);
      rd.envio = envio;
      rd.envioError = "";
      const names = new Set(rd.envio.files || []);
      Object.keys(rd.draft.files).forEach((f) => { if (!names.has(f)) delete rd.draft.files[f]; });
    } catch (err) {
      rd.envio = null;
      rd.envioError = `No se pudo leer lo que se va a enviar: ${err.message}`;
    }
    // Sin nada nuevo no se repinta: al volver el foco la tarjeta sigue como estaba, con el cursor donde lo dejó el usuario.
    if (target === state.repo && !igual) App.renderEntregaStep("prepush");
    return rd.envio;
  };

  App.refreshPrepush = async function (repoId) {
    const targetRepo = repoId || state.repo;
    if (!targetRepo) return null;
    try {
      const res = await App.apiJson(`/api/pr/prepush?repo=${encodeURIComponent(targetRepo)}`);
      state.prepushByRepo[targetRepo] = res;
      resultsRead(App.entregaData(targetRepo));
      if (targetRepo === state.repo) App.renderEntregaStep("prepush");
      return res;
    } catch (err) {
      if (targetRepo === state.repo && state.rightView === "entrega" && state.entrega.step === "prepush" && $("entregaWrap")) {
        $("entregaWrap").innerHTML = `<div class="empty-box">No se pudo comprobar: ${esc(err.message)}</div>`;
      }
      return null;
    }
  };

  App.openEntregaView = async function () {
    if (!state.repo) return;
    state.codeOpen = true;
    App.setLeftView("entrega");
    App.renderLayout();
    App.setRightView("entrega");
    App.renderEntrega();
    if ((await App.checkBranch(state.repo)).cambio) return;
    const loads = [App.refreshPrepush(state.repo)];
    if (App.refreshSonar) loads.push(App.refreshSonar(state.repo));
    await Promise.all(loads);
    const step = App.entregaSteps[state.entrega.step];
    if (step.onOpen) await step.onOpen(App.entregaData());
  };

  if ($("viewFilesBtn")) {
    $("viewFilesBtn").onclick = () => {
      App.setLeftView("files");
      if (state.rightView === "entrega") {
        App.setRightView("code");
      }
    };
  }
  if ($("viewEntregaBtn")) {
    $("viewEntregaBtn").onclick = () => App.openEntregaView();
  }
  if ($("collapseEntregaBtn")) {
    $("collapseEntregaBtn").onclick = () => App.toggleLeft();
  }
  if (typeof window !== "undefined" && window.addEventListener) {
    window.addEventListener("focus", () => App.onFocusBack());
    document.addEventListener("visibilitychange", () => { if (!document.hidden) App.onFocusBack(); });
  }
})(globalThis);
