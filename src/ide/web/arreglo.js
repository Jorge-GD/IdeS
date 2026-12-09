(function (root) {
  "use strict";

  // A1c en la ventana (maqueta a1-a + «Arreglar con este test» de a1-b): el campo «Test que decide», lanzar,
  // reintentar y la tarjeta del resultado. Aqui no se decide ningun resultado: se pinta lo que devuelve el nucleo
  // por POST /api/agent/ask y GET /api/agent/runs/{id}/output. Lo puro vive en arreglo-core.js.

  const App = root.IdeApp;
  const A = root.IdeArreglo;
  const C = App.C;
  const $ = App.$;
  const state = App.state;

  // por repo: {repo, rama, vm, tarea} (la tarjeta vigente) y el test escrito en el campo
  state.arregloByRepo = {};
  state.testByRepo = {};
  // por repo: hay una tarea de escritura de fuera (la orden u otra ventana), segun el servidor; y el temporizador que sigue mirando
  state.escrituraByRepo = {};
  state.escrituraSondeoByRepo = {};
  const SONDEO_ESCRITURA_MS = 2000;
  // por repo: el texto del aviso «Ocupado» que puso esta vista, para quitarlo solo cuando esa tarea acabe (R5-9)
  state.ocupadoByRepo = {};

  const enc = encodeURIComponent;
  const opcionesPintadas = new WeakMap();

  function almacen() {
    try {
      return root.localStorage || null;
    } catch (_) {
      return null;
    }
  }

  function ramaDe(repoId) {
    const repo = state.repos.find((r) => r.id === repoId);
    return repo ? String(repo.branch || "") : "";
  }

  function testElegido() {
    const campo = $("testInput");
    return String((campo && campo.value) || "").trim();
  }

  function conEscritura() {
    const marca = $("writeModeChk");
    return Boolean(marca && marca.checked);
  }

  function propuestas() {
    const v = state.veredictoByRepo[state.repo];
    return A.proponerTests(v && v.veredicto && v.veredicto.failures);
  }

  // ------------------------------------------------------------------ el campo y el boton de enviar

  // El aviso sin test vive en su propia fila bajo la caja: la caja de la tarea no se toca (T1).
  function pintarCampo() {
    const b = A.botonEnvio({
      write: conEscritura(),
      test: testElegido(),
      activo: Boolean(state.activeAskByRepo[state.repo]),
      escritura: Boolean(state.escrituraByRepo[state.repo]),
    });
    const puerta = $("testGate");
    if (puerta) {
      puerta.classList.toggle("hidden", !b.mostrarCampo);
      puerta.classList.toggle("is-warn", b.avisoSinTest);
    }
    const aviso = $("sinTestWarn");
    if (aviso) {
      aviso.textContent = A.AVISO_SIN_TEST;
      aviso.classList.toggle("hidden", !b.avisoSinTest);
    }
    const lista = $("testList");
    if (lista) {
      const opciones = A.opcionesHtml(propuestas(), C.escapeHtml);
      if (opcionesPintadas.get(lista) !== opciones) {
        lista.innerHTML = opciones;
        opcionesPintadas.set(lista, opciones);
      }
    }
    const envio = $("sendBtn");
    if (envio) {
      envio.textContent = b.etiqueta;
      envio.disabled = b.disabled;
      envio.title = b.title;
      envio.classList.toggle("btn-warn", b.tono === "warn");
      if (b.tono === "warn") envio.classList.remove("btn-p");
    }
    return b;
  }

  function alEscribirTest() {
    state.testByRepo[state.repo] = testElegido();
    pintarCampo();
  }

  // «Arreglar con este test» (en Problemas): rellena el campo y lleva el foco a la caja. No lanza nada.
  function arreglarCon(spec) {
    const repoId = state.repo;
    if (!repoId || !spec) return;
    const campo = $("testInput");
    if (campo) campo.value = spec;
    state.testByRepo[repoId] = spec;
    const marca = $("writeModeChk");
    if (marca && !marca.checked) {
      marca.checked = true;
      if (typeof marca.onchange === "function") marca.onchange();
    }
    pintarCampo();
    if (App.toggleChat) App.toggleChat(false);
    const caja = $("chatInput");
    if (caja && caja.focus) caja.focus();
  }

  function onProblemasClick(ev) {
    const boton = ev.target.closest("[data-arreglar]");
    if (!boton) return false;
    arreglarCon(boton.dataset.arreglar);
    return true;
  }

  // ------------------------------------------------------------------ una tarea de escritura de fuera (W1)

  // Si hay una tarea de escritura de fuera en el repo lo dice el servidor, leyendo el mismo cerrojo que da el 409.
  // Se lee al cargar el repo, al volver el foco y tras un 409; mientras dura se vuelve a mirar y, cuando acaba, el boton vuelve.
  // Con la tarea propia en marcha no hay nada que leer: el cerrojo es suyo y el boton ya dice «Trabajando…».
  async function leerEscritura(repoId) {
    if (!repoId) return;
    let enCurso = false;
    if (!state.activeAskByRepo[repoId]) {
      try {
        const res = await App.apiJson(`/api/agent/escritura?repo=${enc(repoId)}`);
        enCurso = Boolean(res && res.enCurso) && !state.activeAskByRepo[repoId];
        if (!res || !res.enCurso) quitarAvisoOcupado(repoId);
      } catch (_) {
        // no se sabe: no se apaga nada ni se molesta, pero si ya estaba apagado se sigue mirando
        vigilarEscritura(repoId, Boolean(state.escrituraByRepo[repoId]));
        return;
      }
    }
    const antes = Boolean(state.escrituraByRepo[repoId]);
    state.escrituraByRepo[repoId] = enCurso;
    vigilarEscritura(repoId, enCurso);
    // R5-10: con una tarea de escritura de fuera en marcha no hay tarjeta (el servidor borro el resultado al lanzarla);
    // al acabar se pide el que dejo.
    if (enCurso) delete state.arregloByRepo[repoId];
    else if (antes) await leerUltimo(repoId);
    if (antes !== enCurso && repoId === state.repo) {
      pintarCampo();
      App.renderCenter();
    }
  }

  // El aviso «Ocupado» dura lo que la tarea: lo pone esta funcion y lo quita la lectura que dice que ya no hay tarea
  // (o, con la tarea propia, su final). Si entre medias salio otro aviso, ese no se toca.
  function avisarOcupado(repoId, texto) {
    state.ocupadoByRepo[repoId] = texto;
    App.setBanner(texto, repoId);
  }

  function quitarAvisoOcupado(repoId) {
    const texto = state.ocupadoByRepo[repoId];
    if (texto === undefined) return;
    delete state.ocupadoByRepo[repoId];
    if (state.bannerByRepo[repoId] === texto) App.setBanner("", repoId);
  }

  function vigilarEscritura(repoId, activo) {
    clearTimeout(state.escrituraSondeoByRepo[repoId]);
    if (!activo) {
      delete state.escrituraSondeoByRepo[repoId];
      return;
    }
    const timer = setTimeout(() => {
      if (state.escrituraSondeoByRepo[repoId] === timer) leerEscritura(repoId);
    }, SONDEO_ESCRITURA_MS);
    if (timer && timer.unref) timer.unref();
    state.escrituraSondeoByRepo[repoId] = timer;
  }

  function alVolverElFoco() {
    return leerEscritura(state.repo);
  }

  // ------------------------------------------------------------------ lanzar (W1, W3, W5)

  function opcionesDeLaCaja() {
    const valor = (id) => ($(id) ? $(id).value : "");
    return { model: valor("modelSelect"), effort: valor("effortSelect"), skill: valor("skillSelect") };
  }

  function seguir(repoId, run) {
    state.activeAskByRepo[repoId] = {
      runId: run.runId,
      promptText: run.promptText,
      tarea: run.tarea,
      offset: 0,
      streamText: "",
      kind: "ask",
      test: run.test,
      intento: run.intento || 0,
      rama: run.rama,
    };
    A.guardarRun(almacen(), repoId, { runId: run.runId, tarea: run.tarea, test: run.test, intento: run.intento });
    App.renderCenter();
    if (App.scrollChatBottom) App.scrollChatBottom();
    App.pollAgentRun(repoId, run.runId);
  }

  // Un clic, una tarea: la tarea queda «en marcha» desde el clic y no desde la respuesta, asi el segundo clic
  // (o Intro) la encuentra ocupada. Si el servidor rechaza, se quita y se dice con su frase.
  // opciones: {tarea, test, lanzarIgual, reintentar}. Devuelve true si el servidor la acepto.
  async function lanzar(o) {
    const repoId = state.repo;
    if (!repoId) return false;
    const enMarcha = state.activeAskByRepo[repoId];
    if (enMarcha) {
      if (!enMarcha.pendiente) App.setBanner("Ya hay una consulta en curso para este repositorio (409).");
      return false;
    }
    if (state.escrituraByRepo[repoId]) {
      avisarOcupado(repoId, `Ocupado: ${A.ESCRITURA_EN_CURSO}`);
      return false;
    }
    const reintentar = Boolean(o.reintentar);
    const write = reintentar || o.lanzarIgual ? true : conEscritura();
    const test = reintentar ? "" : String(o.test || "").trim();
    const tarea = String(o.tarea || "");
    const rama = ramaDe(repoId);
    const activa = {
      runId: "", pendiente: true, promptText: reintentar ? "Reintentar con el fallo" : tarea, tarea,
      offset: 0, streamText: "", kind: "ask", test, intento: 0, rama,
    };
    const tarjetaPrevia = state.arregloByRepo[repoId];
    state.activeAskByRepo[repoId] = activa;
    delete state.arregloByRepo[repoId];
    App.setBanner("");
    App.renderCenter();
    try {
      const q = C.buildAskQuery(repoId, Object.assign(opcionesDeLaCaja(), { write, test, lanzarIgual: o.lanzarIgual, reintentar }));
      const res = await App.apiJson(`/api/agent/ask?${q}`, {
        method: "POST",
        headers: { "Content-Type": "text/plain; charset=utf-8" },
        body: reintentar ? "" : tarea,
      });
      if (res.fotoWarning && App.setFotoWarning) {
        App.setFotoWarning(C.formatFotoWarningBanner(res.fotoWarning), repoId);
      }
      seguir(repoId, { runId: res.runId, promptText: activa.promptText, tarea, test: String(res.test || test), intento: Number(res.intento) || 0, rama });
      return true;
    } catch (err) {
      delete state.activeAskByRepo[repoId];
      if (tarjetaPrevia) state.arregloByRepo[repoId] = tarjetaPrevia;
      if (err.status === 409) avisarOcupado(repoId, A.frasePorRechazo(err));
      else App.setBanner(A.frasePorRechazo(err), repoId);
      const yaTrabaja = err.status === 409 ? A.runIdDelConflicto(err.message) : "";
      if (yaTrabaja) {
        // la tarea que ya esta trabajando es la que se sigue; no sabemos su texto y no se inventa
        seguir(repoId, { runId: yaTrabaja, promptText: "", tarea: "", test: "", intento: 0, rama });
      } else {
        // un 409 sin run es una tarea de fuera: se mira para que el boton lo diga sin esperar al foco
        if (err.status === 409) await leerEscritura(repoId);
        App.renderCenter();
      }
      return false;
    }
  }

  // ------------------------------------------------------------------ la tarjeta del resultado

  // R5-8: el servidor guarda el ultimo resultado de cada repo, con su rama y su hora. Se pide al entrar en el repo, al
  // recargar y al acabar una tarea. Lo que dice el servidor manda; si no contesta, se deja lo que hay. La tarjeta que
  // esta misma pagina acaba de producir, si es la misma que la del servidor, se queda como esta (con su tarea y sin hora).
  // Con una tarea en marcha en el repo (la propia o una de fuera) no hay resultado que enseñar: ni se pide ni se pinta.
  const hayTarea = (repoId) => Boolean(state.activeAskByRepo[repoId] || state.escrituraByRepo[repoId]);

  async function leerUltimo(repoId) {
    if (!repoId || hayTarea(repoId)) return;
    let res;
    try {
      res = await App.apiJson(`/api/agent/ultimo?repo=${enc(repoId)}`);
    } catch (_) {
      return;
    }
    if (hayTarea(repoId)) return;
    const vm = res && res.hay ? A.tarjeta(res) : null;
    const antes = state.arregloByRepo[repoId];
    if (!vm) {
      delete state.arregloByRepo[repoId];
      return;
    }
    if (antes && !antes.hora && JSON.stringify(antes.vm) === JSON.stringify(vm)) return;
    state.arregloByRepo[repoId] = { repo: repoId, rama: String(res.rama || ""), vm, tarea: "", hora: String(res.hora || "") };
  }

  function alTerminar(repoId, snap, activa) {
    A.borrarRun(almacen(), repoId);
    quitarAvisoOcupado(repoId);
    const vm = A.tarjeta(snap);
    if (!vm) {
      delete state.arregloByRepo[repoId];
      return;
    }
    const a = activa || {};
    state.arregloByRepo[repoId] = {
      repo: repoId,
      rama: a.rama == null ? ramaDe(repoId) : String(a.rama),
      vm,
      tarea: String(a.tarea || a.promptText || ""),
      hora: "",
    };
  }

  // W2: la tarjeta de antes no se enseña si cambio la rama ni si cambio el repo.
  function tarjetaHtml() {
    const entrada = state.arregloByRepo[state.repo];
    if (!entrada) return "";
    if (!A.tarjetaVigente(entrada, state.repo, ramaDe(state.repo))) {
      delete state.arregloByRepo[state.repo];
      return "";
    }
    return A.tarjetaHtml(entrada.vm, C.escapeHtml, entrada.hora);
  }

  function alRefrescarRepos() {
    let cambio = false;
    for (const [id, entrada] of Object.entries(state.arregloByRepo)) {
      if (!A.tarjetaVigente(entrada, id, ramaDe(id))) {
        delete state.arregloByRepo[id];
        cambio = true;
      }
    }
    if (cambio) App.renderCenter();
  }

  // Solo se ofrece con el agente lanzado (R5-13): pregunta y deshace lo que ha hecho. Sin agente, la tarjeta dice «Cerrar».
  async function descartar() {
    const repoId = state.repo;
    if (!state.arregloByRepo[repoId]) return;
    if (!root.confirm("¿Descartar los cambios que ha hecho el agente? Se vuelve a como estaba antes de lanzarlo.")) return;
    try {
      const res = await App.apiJson(`/api/git/discard?repo=${enc(repoId)}`, { method: "POST" });
      state.dirCache = {};
      await App.loadDir(repoId, "");
      if (App.refreshGitStatus) await App.refreshGitStatus(repoId);
      if (App.refreshVeredicto) await App.refreshVeredicto(repoId);
      if (App.notifyFotoDecided) App.notifyFotoDecided(false, repoId);
      if (state.file && Array.isArray(res.affectedPaths) && res.affectedPaths.includes(state.file)) {
        await App.openFile(state.file, state.hlLine, state.col, true);
      }
    } catch (err) {
      App.setBanner(`No se pudo descartar: ${err.message}`, repoId);
      return;
    }
    cerrar(repoId);
  }

  function cerrar(repoId = state.repo) {
    delete state.arregloByRepo[repoId];
    App.renderCenter();
  }

  // «Cerrar»: la tarjeta se va y el servidor olvida el resultado. Si no lo olvida, se queda: saldria otra vez al volver.
  async function cerrarTarjeta() {
    const repoId = state.repo;
    try {
      await App.apiJson(`/api/agent/ultimo?repo=${enc(repoId)}`, { method: "DELETE" });
    } catch (err) {
      App.setBanner(`No se pudo cerrar: ${err.message}`, repoId);
      return;
    }
    cerrar(repoId);
  }

  // «Ir a Antes del push»: solo lleva a mirar. Lo anterior a la tarea no vale, asi que se vuelve a leer.
  async function irAPrepush() {
    const repoId = state.repo;
    if (!repoId) return;
    await App.openEntregaView();
    await App.openEntregaStep("prepush");
    await Promise.all([App.refreshPrepush(repoId), App.refreshEnvio(repoId)]);
  }

  async function accion(id) {
    const entrada = state.arregloByRepo[state.repo];
    if (!entrada) return false;
    switch (id) {
      case "reintentar":
        return lanzar({ reintentar: true, tarea: entrada.tarea });
      case "lanzarIgual": {
        // una tarjeta que vuelve del servidor no trae la tarea (el servidor no la guarda): se usa la de la caja
        const tarea = entrada.tarea || String(($("chatInput") && $("chatInput").value) || "").trim();
        if (!tarea) {
          App.setBanner("Escribe la tarea en la caja de abajo para lanzarla igual.", state.repo);
          return false;
        }
        return lanzar({ tarea, test: entrada.vm.test, lanzarIgual: true });
      }
      case "descartar":
        return descartar();
      case "cerrar":
        return cerrarTarjeta();
      case "irAPrepush":
        return irAPrepush();
      default:
        return false;
    }
  }

  function onChatClick(ev) {
    const boton = ev.target.closest("[data-arreglo]");
    if (!boton) return false;
    accion(boton.dataset.arreglo);
    return true;
  }

  // ------------------------------------------------------------------ cambio de repo y recarga (W2, W3)

  // Un run que dejo la pagina anterior: si el servidor lo sigue trabajando se vuelve a mirar (con su test y su intento);
  // si ya acabo, no se adopta: lo viejo no debe parecer el resultado de ahora (el resultado lo da leerUltimo).
  async function retomarRun(repoId) {
    const run = A.leerRun(almacen(), repoId);
    if (!run) return;
    try {
      const snap = await App.apiJson(`/api/agent/runs/${enc(run.runId)}/output?offset=0`);
      if (snap && snap.done === false && !state.activeAskByRepo[repoId]) {
        if (run.test) {
          state.testByRepo[repoId] = run.test;
          const campo = $("testInput");
          if (campo && repoId === state.repo) campo.value = run.test;
        }
        seguir(repoId, { runId: run.runId, promptText: run.tarea, tarea: run.tarea, test: run.test, intento: run.intento, rama: ramaDe(repoId) });
      } else {
        A.borrarRun(almacen(), repoId);
      }
    } catch (err) {
      if (err.status === 404) A.borrarRun(almacen(), repoId);
    }
  }

  // Al entrar en un repo (y al recargar): la tarjeta de otro repo se va, el campo recupera su test y, si el servidor sigue
  // con una tarea de este repo, se ve «trabajando» en vez de dejar lanzar otra. Si no, se pide el ultimo resultado (R5-8).
  async function alCambiarRepo(repoId) {
    for (const id of Object.keys(state.arregloByRepo)) {
      if (id !== repoId) delete state.arregloByRepo[id];
    }
    const campo = $("testInput");
    if (campo) campo.value = state.testByRepo[repoId] || "";
    pintarCampo();
    await leerEscritura(repoId);
    if (!state.activeAskByRepo[repoId]) await retomarRun(repoId);
    await leerUltimo(repoId);
  }

  App.arreglo = {
    pintarCampo,
    alEscribirTest,
    arreglarCon,
    onProblemasClick,
    lanzar,
    testElegido,
    alTerminar,
    tarjetaHtml,
    alRefrescarRepos,
    accion,
    onChatClick,
    alCambiarRepo,
    leerUltimo,
    leerEscritura,
    alVolverElFoco,
  };

  const campoTest = $("testInput");
  if (campoTest && campoTest.addEventListener) {
    campoTest.addEventListener("input", alEscribirTest);
    campoTest.addEventListener("change", alEscribirTest);
    campoTest.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        if ($("chatInput")) $("chatInput").focus();
      }
    });
  }
  if (typeof root.addEventListener === "function") root.addEventListener("focus", alVolverElFoco);
  if (root.document && typeof root.document.addEventListener === "function") {
    root.document.addEventListener("visibilitychange", () => { if (!root.document.hidden) alVolverElFoco(); });
  }
  const listaProblemas = $("pList");
  if (listaProblemas && listaProblemas.addEventListener) {
    listaProblemas.addEventListener("click", onProblemasClick);
  }
})(globalThis);
