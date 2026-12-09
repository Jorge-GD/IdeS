(function (root) {
  "use strict";

  const App = root.IdeApp;
  const C = App.C;
  const $ = App.$;
  const state = App.state;

  App.refreshSkills = async function () {
    try {
      const data = await App.apiJson("/api/skills");
      state.skills = data.skills || [];
    } catch (_) {
      state.skills = [];
    }
  };

  App.refreshContext = async function (repoId) {
    const [ctx, pend] = await Promise.all([
      App.apiJson(`/api/agent/context?repo=${encodeURIComponent(repoId)}`),
      App.apiJson(`/api/handoff/pending?repo=${encodeURIComponent(repoId)}`),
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
      App.renderTop();
      App.renderCenter();
      if (state.docView) {
        App.renderCode();
      }
    }
  };

  App.refreshTasks = async function (repoId) {
    const data = await App.apiJson(`/api/tasks?repo=${encodeURIComponent(repoId)}`);
    state.tasksByRepo[repoId] = data.tasks || [];
    const sig = C.guardianServiceSignature(state.guardian, state.tasksByRepo[repoId]);
    await checkServicePorts(repoId);
    state.lastPortCheckSigByRepo[repoId] = sig;
    if (repoId === state.repo) {
      App.renderTaskButtons();
      App.renderTaskRunStatus();
      App.renderGuardianSection();
      App.renderStatus();
    }
  };

  async function checkServicePorts(repoId) {
    const tasks = state.tasksByRepo[repoId] || [];
    for (const t of tasks) {
      if (t.kind === "service" && t.port > 0) {
        try {
          state.portChecks[`${repoId}:${t.port}`] = await App.apiJson(`/api/guardian/port?port=${t.port}`);
        } catch (_) {
        }
      }
    }
  }

  App.refreshGuardianAndStatus = async function () {
    try {
      const [g, st] = await Promise.all([
        App.apiJson("/api/guardian/status"),
        App.apiJson("/api/status"),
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
      App.renderGuardianSection();
      App.renderStatus();
      if (App.renderVeredictoPanel) App.renderVeredictoPanel();
    } catch (_) {
    }
  };

  function syncAgentSelectors(ctx) {
    const prefs = C.loadAgentPrefs(localStorage, state.repo);
    const modelSel = $("modelSelect");
    const effortSel = $("effortSelect");
    const skillSel = $("skillSelect");

    if (modelSel) {
      const models = Array.isArray(ctx.availableModels) ? [...ctx.availableModels] : [];
      if (prefs.model && !models.includes(prefs.model)) models.push(prefs.model);
      const opts = [`<option value="">modelo: defecto</option>`];
      for (const m of models) {
        opts.push(`<option value="${C.escapeHtml(m)}">${C.escapeHtml(m)}</option>`);
      }
      modelSel.innerHTML = opts.join("");
      modelSel.value = prefs.model || (models.includes(ctx.model) ? ctx.model : "");
    }

    if (effortSel) {
      const efforts = Array.isArray(ctx.availableEfforts) && ctx.availableEfforts.length
        ? ctx.availableEfforts
        : ["low", "medium", "high", "xhigh"];
      const opts = `<option value="">esfuerzo: auto</option>`
        + efforts.map((ef) => `<option value="${C.escapeHtml(ef)}">${C.escapeHtml(ef)}</option>`).join("");
      effortSel.innerHTML = opts;
      effortSel.value = prefs.effort || ctx.effort || "";
    }

    if (skillSel) {
      const list = state.skills || [];
      const opts = [`<option value="none">skill: ninguna</option>`];
      for (const s of list) {
        opts.push(`<option value="${C.escapeHtml(s.id)}">skill: ${C.escapeHtml(s.id)}</option>`);
      }
      skillSel.innerHTML = opts.join("");
      const writeChecked = $("writeModeChk") ? $("writeModeChk").checked : false;
      skillSel.value = C.resolveUiSkillValue(prefs, ctx, writeChecked, list);
    }
  }

  function saveSelectorPrefs() {
    if (!state.repo) return;
    C.saveAgentPrefs(localStorage, state.repo, {
      model: $("modelSelect") ? $("modelSelect").value : "",
      effort: $("effortSelect") ? $("effortSelect").value : "",
      skill: $("skillSelect") ? $("skillSelect").value : "",
    });
  }

  // Un clic, una tarea: lanzar, el test que decide y los rechazos del servidor los lleva arreglo.js.
  App.sendChat = async function () {
    const repoId = state.repo;
    const input = $("chatInput");
    const text = input.value.trim();
    if (!repoId || !text) return;
    const aceptada = await App.arreglo.lanzar({ tarea: text, test: App.arreglo.testElegido() });
    if (aceptada && repoId === state.repo) {
      input.value = "";
      input.style.height = "auto";
      syncPrimaryButtons();
    }
  };

  App.triggerHandoffUpdate = async function () {
    const repoId = state.repo;
    if (!repoId) return;
    App.setBanner("");
    try {
      const res = await App.apiJson(`/api/handoff/update?repo=${encodeURIComponent(repoId)}`, { method: "POST" });
      state.activeAskByRepo[repoId] = {
        runId: res.runId,
        promptText: "",
        offset: 0,
        streamText: "",
        kind: "handoff-update",
      };
      App.renderCenter();
      scrollChatBottom();
      pollAgentRun(repoId, res.runId);
    } catch (err) {
      App.setBanner(err.status === 409 ? `Ocupado (409): ${err.message}` : `Error al cerrar tarea: ${err.message}`);
    }
  };

  App.cancelActiveAsk = async function () {
    const repoId = state.repo;
    const active = state.activeAskByRepo[repoId];
    if (!active || !active.runId) return;
    try {
      await App.apiJson(`/api/agent/runs/${encodeURIComponent(active.runId)}/cancel`, { method: "POST" });
    } catch (err) {
      App.setBanner(`No se pudo cancelar: ${err.message}`);
    }
  };

  function appendLiveAgentChunk(repoId, chunk, wasTruncated) {
    if (repoId !== state.repo) return;
    const active = state.activeAskByRepo[repoId];
    if (!active) return;
    const cl = $("chatList");
    const pre = $("liveStreamPre");
    const wait = $("liveStreamWait");
    if (!cl || !pre) {
      App.renderCenter();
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
      const snap = await App.apiJson(`/api/agent/runs/${encodeURIComponent(runId)}/output?offset=${active.offset}`);
      let bounded = { text: active.streamText, truncated: false, appended: "" };
      if (snap.text) {
        bounded = C.appendBoundedText(active.streamText, snap.text, C.MAX_LIVE_STREAM_CHARS);
        active.streamText = bounded.text;
      }
      active.offset = snap.nextOffset;
      if (snap.done) {
        const kind = active.kind;
        delete state.activeAskByRepo[repoId];
        if (kind === "ask") {
          App.arreglo.alTerminar(repoId, snap, active);
        }
        if (kind === "ask" && snap.status === "completed") {
          state.lastMetricsByRepo[repoId] = snap;
        }
        if (snap.status === "cancelled") {
          App.setBanner("Ejecución cancelada.", repoId);
        } else {
          const errBanner = C.formatAgentErrorBanner(snap);
          if (errBanner) {
            App.setBanner(errBanner, repoId);
          }
        }
        await App.refreshContext(repoId);
        if (App.refreshGitStatus) {
          await App.refreshGitStatus(repoId);
        }
        if (snap.resultado && App.refreshVeredicto) {
          await App.refreshVeredicto(repoId);
        }
        // R5-8: lo que el servidor guarda (o ya no guarda: «Cerrar tarea», cancelada) manda sobre lo que quedo en la pagina
        await App.arreglo.leerUltimo(repoId);
        if (repoId === state.repo) {
          App.renderCenter();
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
      App.setBanner(`Error leyendo salida del agente: ${err.message}`, repoId);
      if (repoId === state.repo) {
        App.renderCenter();
      }
    }
  }

  App.startNewChat = async function () {
    if (!state.repo) return;
    try {
      await App.apiJson(`/api/agent/chat/new?repo=${encodeURIComponent(state.repo)}`, { method: "POST" });
      delete state.lastMetricsByRepo[state.repo];
      await App.refreshContext(state.repo);
      App.setBanner("");
    } catch (err) {
      App.setBanner(`Nuevo chat: ${err.message}`);
    }
  };

  async function decideHandoff(apply) {
    const repoId = state.repo;
    if (!repoId) return;
    try {
      const endpoint = apply ? "/api/handoff/pending/apply" : "/api/handoff/pending/discard";
      await App.apiJson(`${endpoint}?repo=${encodeURIComponent(repoId)}`, { method: "POST" });
      state.diffDecisionByRepo[repoId] = apply ? "applied" : "discarded";
      state.diffExpanded = false;
      await App.refreshContext(repoId);
      App.renderTop();
      App.renderCenter();
      if (state.docView === "handoff") {
        App.renderCode();
      }
    } catch (err) {
      App.setBanner(`Error handoff: ${err.message}`);
    }
  }

  App.runTask = async function (taskName) {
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
      const res = await App.apiJson(`/api/tasks/run?${params.toString()}`, { method: "POST" });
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
      App.renderTaskRunStatus();
      if (App.setBottomPanel) App.setBottomPanel(false, "salida");
      await App.refreshGuardianAndStatus();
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
      App.renderTaskRunStatus();
    }
  };

  async function pollTaskRun(repoId, runId) {
    const st = state.activeTaskByRepo[repoId];
    if (!st || st.runId !== runId) return;
    try {
      const snap = await App.apiJson(`/api/tasks/runs/${encodeURIComponent(runId)}/output?offset=${st.offset}`);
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
        App.renderTaskRunStatus(snap.text || "", bounded.truncated);
      }
      if (!snap.done) {
        setTimeout(() => pollTaskRun(repoId, runId), 500);
      } else {
        await App.refreshGuardianAndStatus();
      }
    } catch (err) {
      st.pollErrors = (st.pollErrors || 0) + 1;
      if (C.shouldAbortPolling(st.pollErrors, 5)) {
        st.done = true;
        st.queued = false;
        st.status = "error";
        st.message = `Error consultando tarea tras ${st.pollErrors} intentos: ${err.message}`;
        if (repoId === state.repo) {
          App.renderTaskRunStatus();
        }
        return;
      }
      const delay = C.computePollBackoffMs(st.pollErrors, 500, 8000);
      st.message = `Error de red (${st.pollErrors}/5), reintentando en ${delay} ms…`;
      if (repoId === state.repo) {
        App.renderTaskRunStatus();
      }
      setTimeout(() => pollTaskRun(repoId, runId), delay);
    }
  }

  App.stopCurrentTask = async function () {
    const repoId = state.repo;
    const active = state.activeTaskByRepo[repoId];
    if (!active || !active.runId) return;
    try {
      await App.apiJson(`/api/tasks/stop?runId=${encodeURIComponent(active.runId)}`, { method: "POST" });
      await App.refreshGuardianAndStatus();
    } catch (err) {
      App.setBanner(`Parar tarea: ${err.message}`);
    }
  };

  App.renderTaskButtons = function () {
    const tasks = state.tasksByRepo[state.repo] || [];
    $("taskBtns").innerHTML = tasks.length
      ? tasks.map((t) => `<button data-task="${C.escapeHtml(t.name)}" type="button" title="${C.escapeHtml(t.cmd || t.steps.join(","))}">${C.escapeHtml(t.name)}</button>`).join("")
      : `<span class="task-msg">(sin tareas en tareas.properties)</span>`;
  };

  App.renderTaskRunStatus = function (appendedChunk, wasTruncated) {
    const activeTask = state.activeTaskByRepo[state.repo];
    const running = activeTask && !activeTask.done;
    $("stopTaskBtn").classList.toggle("hidden", !running);
    if (running) {
      $("stopTaskBtn").textContent = `Parar ${activeTask.task}`;
    }
    $("taskFeedback").textContent = activeTask ? activeTask.message : "Listo";
    const logEl = $("taskOutputPre") || $("taskLog");
    const logBar = $("taskLogBar");
    const errBtn = $("sendTaskErrBtn");
    const expBtn = $("expandTaskLogBtn");
    if (!logEl) return;
    if (activeTask && activeTask.log) {
      if (logBar) logBar.classList.remove("hidden");
      if (expBtn) expBtn.textContent = state.taskLogExpanded ? "Contraer" : "Ampliar";
      const hasErr = activeTask.status === "failed" || activeTask.status === "error"
        || /(\[ERROR\]|BUILD FAILURE|Exception|AssertionError)/i.test(activeTask.log);
      if (errBtn) errBtn.classList.toggle("hidden", !hasErr);

      const scrollBox = $("bpBody") || logEl;
      const sameRun = logEl.dataset.repo === state.repo && logEl.dataset.runId === (activeTask.runId || "");
      const atBottom = !sameRun || C.isScrolledNearBottom(scrollBox.scrollTop, scrollBox.clientHeight, scrollBox.scrollHeight);
      if (sameRun && !wasTruncated && appendedChunk) {
        logEl.insertAdjacentHTML("beforeend", C.renderMessageTextWithRefs(appendedChunk));
      } else if (!sameRun || wasTruncated || appendedChunk === undefined) {
        logEl.innerHTML = C.renderMessageTextWithRefs(activeTask.log);
        logEl.dataset.repo = state.repo;
        logEl.dataset.runId = activeTask.runId || "";
      }
      if (atBottom) {
        scrollBox.scrollTop = scrollBox.scrollHeight;
      }
    } else {
      logEl.innerHTML = "";
      delete logEl.dataset.repo;
      delete logEl.dataset.runId;
      if (logBar) logBar.classList.add("hidden");
      if (errBtn) errBtn.classList.add("hidden");
    }
  };

  if ($("taskOutputPre")) {
    $("taskOutputPre").onclick = (e) => {
      const ref = e.target.closest(".ref");
      if (!ref) return;
      App.openFile(ref.dataset.file, Number(ref.dataset.line || 1), Number(ref.dataset.col || 1));
    };
  }
  if ($("taskLog")) {
    $("taskLog").onclick = (e) => {
      const ref = e.target.closest(".ref");
      if (!ref) return;
      App.openFile(ref.dataset.file, Number(ref.dataset.line || 1), Number(ref.dataset.col || 1));
    };
  }
  if ($("expandTaskLogBtn")) {
    $("expandTaskLogBtn").onclick = () => {
      state.taskLogExpanded = !state.taskLogExpanded;
      App.renderTaskRunStatus();
    };
  }
  if ($("sendTaskErrBtn")) {
    $("sendTaskErrBtn").onclick = () => {
      const activeTask = state.activeTaskByRepo[state.repo];
      if (!activeTask || !activeTask.log) return;
      const snippet = C.extractTaskErrorSnippet(activeTask.log);
      if (!snippet) return;
      const ta = $("chatInput");
      const prefix = `Error en tarea \`${activeTask.task}\`:\n\`\`\`\n${snippet}\n\`\`\``;
      ta.value = ta.value.trim() ? `${ta.value.trim()}\n\n${prefix}` : prefix;
      ta.focus();
    };
  }

  App.renderGuardianSection = function () {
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
  };

  function renderHandoffCardHtml() {
    const pend = App.currentPending();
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
    const pend = App.currentPending().pending;
    const hasIn = $("chatInput").value.trim().length > 0;
    $("sendBtn").classList.toggle("btn-p", !active && (!pend || hasIn));
    App.arreglo.pintarCampo();
    $("cancelAskBtn").classList.toggle("hidden", !active || Boolean(active.pendiente));
    $("closeTaskBtn").disabled = Boolean(active);
    const ap = $("applyDiff");
    if (ap) ap.classList.toggle("btn-p", pend && !hasIn);
  }

  function checkStickyHandoff() {
    const card = $("handoffCard");
    if (!App.currentPending().pending || !card) {
      $("stickyHandoff").classList.add("hidden");
      return;
    }
    const cr = card.getBoundingClientRect();
    const lr = $("chatList").getBoundingClientRect();
    $("stickyHandoff").classList.toggle("hidden", !(cr.bottom < lr.top + 8 || cr.top > lr.bottom - 8));
  }

  App.renderCenter = function () {
    const ctx = App.currentContext();
    const pend = App.currentPending().pending;
    const gTitle = `${ctx.globalUpdatedAt ? ctx.globalUpdatedAt + "\n" : ""}${String(ctx.globalInstructions || "").split("\n").slice(0, 3).join("\n")}`;
    const rTitle = `${ctx.repoInstructionsUpdatedAt ? ctx.repoInstructionsUpdatedAt + "\n" : ""}${String(ctx.repoInstructions || "").split("\n").slice(0, 3).join("\n")}`;
    const hTitle = `${ctx.handoffUpdatedAt ? ctx.handoffUpdatedAt + "\n" : ""}${String(ctx.handoff || "").split("\n").slice(0, 3).join("\n")}`;

    const tTitle = `${ctx.tasksUpdatedAt ? ctx.tasksUpdatedAt + "\n" : ""}${String(ctx.tasksContent || "").split("\n").slice(0, 3).join("\n")}`;

    $("instChips").innerHTML = `
      <button class="ichip ${state.docView === "global" ? "active" : ""}" data-doc="global" type="button" title="${C.escapeHtml(gTitle)}">global.md</button>
      <button class="ichip ${state.docView === "repo" ? "active" : ""}" data-doc="repo" type="button" title="${C.escapeHtml(rTitle)}">instrucciones.md</button>
      <button class="ichip ${state.docView === "handoff" ? "active" : ""}" data-doc="handoff" type="button" title="${C.escapeHtml(hTitle)}">handoff.md${pend ? '<span class="dot" aria-label="Propuesta pendiente"></span>' : ""}</button>
      <button class="ichip ${state.docView === "tasks" ? "active" : ""}" data-doc="tasks" type="button" title="${C.escapeHtml(tTitle)}">tareas.properties</button>`;

    const modelName = ctx.model || (App.currentRepoObj() && App.currentRepoObj().model) || "";
    $("agentModel").textContent = modelName;
    $("agentModel").title = modelName;
    syncAgentSelectors(ctx);

    const turns = ctx.chat || [];
    const active = state.activeAskByRepo[state.repo];
    const cardHtml = renderHandoffCardHtml();
    const lastMetrics = state.lastMetricsByRepo[state.repo];
    const metricsStr = (!active && lastMetrics) ? C.formatAgentMetrics(lastMetrics) : "";
    const blocks = [];

    turns.forEach((t, idx) => {
      const isLast = idx === turns.length - 1 && !active;
      blocks.push(`<div class="msg user"><div class="msg-role">Usuario</div><p class="msg-body">${C.renderMessageTextWithRefs(t.user)}</p></div>`);
      const mHtml = isLast && metricsStr ? `<div class="turn-metrics">${C.escapeHtml(metricsStr)}</div>` : "";
      blocks.push(`<div class="msg agent"><div class="msg-role">Agente</div><p class="msg-body">${C.renderMessageTextWithRefs(t.assistant)}</p>${mHtml}${isLast ? cardHtml : ""}</div>`);
    });

    if (active) {
      if (active.promptText) {
        blocks.push(`<div class="msg user"><div class="msg-role">Usuario</div><p class="msg-body">${C.renderMessageTextWithRefs(active.promptText)}</p></div>`);
      }
      const intento = active.kind === "ask" && active.intento > 0 ? ` · intento ${active.intento}` : "";
      const label = active.kind === "handoff-update" ? "Actualizando handoff…" : `Agente trabajando…${intento}`;
      const hasStream = Boolean(active.streamText);
      const liveBody = `<pre class="stream-pre${hasStream ? "" : " hidden"}" id="liveStreamPre">${hasStream ? C.renderMessageTextWithRefs(active.streamText) : ""}</pre>`
        + `<p class="msg-body${hasStream ? " hidden" : ""}" id="liveStreamWait" style="color:var(--fg2)">Esperando salida…</p>`;
      blocks.push(`<div class="msg agent"><div class="msg-role"><span>${label}</span></div>${liveBody}</div>`);
    } else if (turns.length === 0 && cardHtml) {
      blocks.push(`<div class="msg agent"><div class="msg-role">Handoff</div>${cardHtml}</div>`);
    }

    const resultado = active ? "" : App.arreglo.tarjetaHtml();
    if (resultado) blocks.push(resultado);

    if (blocks.length === 0) {
      blocks.push(`<div class="chat-empty">Sin mensajes en esta conversación. Escribe una pregunta o usa «Ir a… Ctrl+K».</div>`);
    }

    $("chatList").innerHTML = `<div class="chat-inner">${blocks.join("")}</div>`;
    syncPrimaryButtons();
    checkStickyHandoff();
  };

  function scrollChatBottom() {
    const cl = $("chatList");
    if (cl) cl.scrollTop = cl.scrollHeight;
  }

  $("instChips").onclick = (e) => {
    const b = e.target.closest("[data-doc]");
    if (b) App.openDoc(b.dataset.doc);
  };
  if ($("reopenCodeBtn")) {
    $("reopenCodeBtn").onclick = () => {
      state.codeOpen = true;
      App.saveCurrentSession();
      App.renderLayout();
      App.renderCode();
    };
  }
  $("chatList").onscroll = checkStickyHandoff;
  $("chatList").onclick = (e) => {
    if (App.arreglo.onChatClick(e)) return;
    const ref = e.target.closest(".ref");
    if (ref) { App.openFile(ref.dataset.file, Number(ref.dataset.line), Number(ref.dataset.col || 1)); return; }
    if (e.target.id === "applyDiff") { decideHandoff(true); return; }
    if (e.target.id === "discardDiff") { decideHandoff(false); return; }
    if (e.target.id === "viewHandoffBtn") { App.openDoc("handoff"); return; }
    if (e.target.id === "moreDiffBtn") { state.diffExpanded = true; App.renderCenter(); }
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
    if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); App.sendChat(); }
  };
  $("sendBtn").onclick = App.sendChat;
  $("cancelAskBtn").onclick = App.cancelActiveAsk;
  $("closeTaskBtn").onclick = App.triggerHandoffUpdate;
  $("newChatBtn").onclick = App.startNewChat;
  if ($("modelSelect")) $("modelSelect").onchange = saveSelectorPrefs;
  if ($("effortSelect")) $("effortSelect").onchange = saveSelectorPrefs;
  if ($("skillSelect")) $("skillSelect").onchange = saveSelectorPrefs;
  if ($("writeModeChk")) {
    $("writeModeChk").onchange = () => {
      syncAgentSelectors(App.currentContext());
      App.arreglo.pintarCampo();
    };
  }
  App.pollAgentRun = pollAgentRun;
  App.scrollChatBottom = scrollChatBottom;
})(globalThis);
