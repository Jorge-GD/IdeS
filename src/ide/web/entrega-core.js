(function (root) {
  "use strict";

  // Modelos puros de la vista Entrega (segunda pieza): Enviar, PR y checks y Sonar.
  // Reciben el JSON que dan los puntos HTTP y devuelven lo que pinta entrega.js. Sin DOM.

  const C = typeof module === "object" && module.exports ? require("./core.js") : root.IdeCore;

  const MAX_LINEAS_LOG = 12;
  const CHECKS_REFRESH_MS = 60000;

  // ---------------------------------------------------------------- Enviar

  const MOTIVOS = {
    protegida: "La rama es una de las protegidas: desde aquí no se envía.",
    hash: "La rama ha cambiado desde que la viste. Pulsa «Volver a comprobar» y repite.",
    confirmar: "Hay comprobaciones mal. Revisa la lista y pulsa «Enviar igualmente» si quieres seguir.",
    vacia: "Marca al menos un fichero y escribe el mensaje del commit.",
    remoto: "El remoto no es válido o falta. Elige uno de la lista.",
    pr_existe: "Esta rama ya tiene una PR abierta.",
    credenciales: "Git pide usuario y clave. Haz un push una vez en tu terminal y vuelve aquí.",
    sin_subir: "Hay commits sin subir. Haz push primero.",
    fichero: "Algún fichero marcado no tiene cambios o no se puede commitear. Vuelve a comprobar la lista.",
    fallo_git: "Git no ha podido hacerlo. Mira su salida.",
    fallo_gh: "gh no ha podido crear la PR. Mira su salida.",
    agente: "Esta ventana corre bajo un agente: no puede enviar nada.",
    sin_rama: "No hay ninguna rama que subir (HEAD suelto). Crea o elige una rama y vuelve a comprobar.",
  };
  const MOTIVO_DESCONOCIDO = "No se ha podido hacer. Vuelve a comprobar y repite.";
  const MOTIVOS_CON_SALIDA = new Set(["fallo_git", "fallo_gh", "credenciales", "remoto"]);

  function motivoFrase(motivo) {
    return MOTIVOS[String(motivo || "")] || MOTIVO_DESCONOCIDO;
  }

  function splitCommit(line) {
    const text = String(line || "");
    const i = text.indexOf(" ");
    return i < 0 ? { hash: text, subject: "" } : { hash: text.slice(0, i), subject: text.slice(i + 1) };
  }

  // Contra que se cuentan los commits (lo decide el nucleo): la rama del remoto, la base o nada.
  function resumenDeCommits(modo, n) {
    if (modo === "remoto" || modo === "base") {
      if (n === 0) return "Ningún commit sale";
      return n === 1 ? "1 commit que sale" : `${n} commits que salen`;
    }
    if (n === 0) return "La rama no tiene commits";
    return n === 1 ? "Último commit de la rama (no se sabe si sale)" : `Últimos ${n} commits de la rama (no se sabe cuáles salen)`;
  }

  function frenteDeCommits(modo, frente) {
    if (modo === "remoto") return `frente a ${frente}`;
    if (modo === "base") return `frente a ${frente} (la rama aún no está en el remoto)`;
    return "sin rama base ni rama en el remoto con la que comparar";
  }

  function bloqueoSinCommits(modo) {
    if (modo === "remoto") return "No hay commits que enviar: la rama ya está en el remoto.";
    if (modo === "base") return "No hay commits propios que enviar.";
    return "No hay commits que enviar.";
  }

  // R5-14: la PR en borrador se crea sobre lo que ya está en el remoto. Solo vale con la rama allí (modo «remoto»)
  // y sin commits que salgan; lo demás lo rechazaría el servidor con «sin_subir».
  function bloqueoDeCrear(modo, commits) {
    if (modo !== "remoto") return "La rama no está en el remoto: haz push primero.";
    if (commits > 0) return "Hay commits sin enviar: haz push primero.";
    return "";
  }

  function buildEnvioViewModel(envio, opts) {
    const e = envio || {};
    const sentHash = String((opts && opts.sentHash) || "");
    const head = String(e.headSha || "");
    const remotes = Array.isArray(e.remotes) ? e.remotes.map(String) : [];
    const commits = (Array.isArray(e.commits) ? e.commits : []).map(splitCommit);
    const commitsModo = String(e.commitsModo || "");
    const branch = String(e.branch || "");
    const protegida = Boolean(e.protectedBranch);
    const sinRemoto = remotes.length === 0;
    const enviado = head !== "" && sentHash === head;
    let bloqueoPush = "";
    // R5-6: sin rama no hay push; la frase la pone el servidor
    const fraseSinRama = e.ramaSuelta ? String(e.ramaSueltaMotivo || "") || MOTIVOS.sin_rama : "";
    if (fraseSinRama) bloqueoPush = fraseSinRama;
    else if (protegida) bloqueoPush = `La rama «${branch}» es una de las protegidas: desde aquí no se envía.`;
    else if (sinRemoto) bloqueoPush = "El repositorio no tiene remoto: añade uno con git remote add.";
    else if (enviado) bloqueoPush = "Este commit ya está enviado.";
    else if (commits.length === 0) bloqueoPush = bloqueoSinCommits(commitsModo);
    // R6-2: sin rama la PR tampoco se puede crear, y «haz push primero» no se puede cumplir: se dice lo mismo que en el push
    const bloqueoCrear = fraseSinRama || bloqueoDeCrear(commitsModo, commits.length);
    return {
      repo: String(e.repo || ""),
      branch,
      base: String(e.baseBranch || ""),
      head,
      hashCorto: head.slice(0, 7),
      remote: String(e.remote || ""),
      remotes,
      elegirRemoto: remotes.length > 1,
      sinRemoto,
      protegida,
      enviado,
      commits,
      resumenCommits: resumenDeCommits(commitsModo, commits.length),
      frenteCommits: frenteDeCommits(commitsModo, String(e.commitsFrente || "")),
      files: Array.isArray(e.files) ? e.files.map(String) : [],
      mal: (Array.isArray(e.pr1Mal) ? e.pr1Mal : []).map((m) => ({
        id: String(m.id || ""),
        nombre: C.PREPUSH_NOMBRES[m.id] || String(m.id || ""),
        detalle: String(m.detalle || ""),
        loc: C.parsePrepushLocation(m.ubicacion),
      })),
      get needsConfirm() { return this.mal.length > 0; },
      bloqueoPush,
      canPush: bloqueoPush === "",
      bloqueoCrear,
      canCrear: bloqueoCrear === "",
      tituloPropuesto: String(e.tituloPropuesto || ""),
      cuerpoPropuesto: String(e.cuerpoPropuesto || ""),
    };
  }

  function remoteToUse(vm, chosen) {
    return String(chosen || vm.remote || "");
  }

  function canPushWith(vm, chosen) {
    if (!vm.canPush) return false;
    const remote = remoteToUse(vm, chosen);
    return vm.elegirRemoto ? vm.remotes.includes(remote) : true;
  }

  function commitBody(files, message) {
    const list = (Array.isArray(files) ? files : []).map(String);
    const msg = String(message || "").trim();
    if (!msg || list.length === 0) return null;
    if (list.some((f) => f.trim() === "" || f === "." || f === "./" || f === "..")) return null;
    return { message: msg, files: list };
  }

  function pushBody(vm, chosenRemote, confirmarMal) {
    return { visto: vm.head, remoto: remoteToUse(vm, chosenRemote), confirmarMal: Boolean(confirmarMal) };
  }

  function crearBody(vm, titulo, cuerpo) {
    return { visto: vm.head, titulo: String(titulo || ""), cuerpo: String(cuerpo || "") };
  }

  function actionOutcome(kind, res, ctx) {
    const r = res || {};
    const motivo = String(r.motivo || "");
    const salida = String(r.salida || "").trim();
    const url = (/https?:\/\/[^\s"')]+/.exec(salida) || [""])[0];
    if (r.hecho) {
      const anterior = kind === "crear" ? (/^La PR anterior .*$/m.exec(salida) || [""])[0] : "";
      const texto = kind === "commit"
        ? "Commit hecho."
        : kind === "push"
          ? `Enviado a ${(ctx && ctx.remote) || "el remoto"}.`
          : `PR en borrador creada.${anterior ? ` ${anterior}` : ""}`;
      return { ok: true, texto, detalle: kind === "crear" ? "" : salida, url: kind === "crear" ? url : "", motivo: "", pedirConfirmar: false, recargar: true };
    }
    return {
      ok: false,
      texto: motivoFrase(motivo),
      detalle: MOTIVOS_CON_SALIDA.has(motivo) ? salida : "",
      url: motivo === "pr_existe" ? url : "",
      motivo,
      pedirConfirmar: motivo === "confirmar",
      recargar: motivo === "hash" || motivo === "fichero",
    };
  }

  // C1: tras una acción de «Antes del push». El push deja la vista donde está y lleva el foco al paso 3
  // (la PR en borrador); solo pasa a «PR y checks» si la rama ya tiene una PR abierta. Crear la PR
  // (o que ya existiera) lleva a verla. Cualquier fallo se queda donde está.
  function pasoTrasAccion(kind, out, checks) {
    const quieto = { paso: "prepush", foco: "" };
    const o = out || {};
    if (kind === "crear") return o.ok || o.motivo === "pr_existe" ? { paso: "checks", foco: "" } : quieto;
    if (kind !== "push" || !o.ok) return quieto;
    const hayPr = Boolean(checks && checks.ghAvailable !== false && checks.hasPr);
    return hayPr ? { paso: "checks", foco: "" } : { paso: "prepush", foco: "pr" };
  }

  // C6: lo hecho en una rama (resultados, hash enviado, borrador, checks y lo leído de ella) no vale para otra.
  const AVISO_RAMA = "Has cambiado de rama: vuelve a comprobar.";

  function olvidarResultados(rd) {
    rd.msg = {};
    rd.sentHash = "";
    rd.confirmando = false;
    rd.checks = null;
    rd.checksError = "";
    rd.envio = null;
    rd.envioError = "";
    rd.draft.titulo = null;
    rd.draft.cuerpo = null;
    rd.draft.remote = "";
  }

  // Apunta la rama que ve la vista (con su repo) y, si es otra que la de antes, olvida lo hecho.
  // Una rama vacía es que git no la dio: no se sabe, no se olvida nada.
  function observarRama(rd, repo, branch) {
    const rama = String(branch || "");
    if (!rama) return false;
    const clave = `${repo}\n${rama}`;
    const cambio = Boolean(rd.ramaVista) && rd.ramaVista !== clave;
    rd.ramaVista = clave;
    if (cambio) olvidarResultados(rd);
    return cambio;
  }

  // ---------------------------------------------------------------- PR y checks (M2)

  const CLAVE_RE = /\b(ERROR|FAIL(?:ED|URE)?|Exception|AssertionError)\b|error:/;

  function chipFor(estado, ghAvailable) {
    if (ghAvailable === false) return { texto: "GH", tone: "st-err" };
    switch (estado) {
      case "VERDE": return { texto: "VERDE", tone: "st-verde" };
      case "ROJO": return { texto: "ROJO", tone: "st-err" };
      case "PENDIENTE": return { texto: "PENDIENTE", tone: "st-warn" };
      case "SIN_CLASIFICAR": return { texto: "SIN CLASIFICAR", tone: "st-warn" };
      case "SIN_CHECKS": return { texto: "SIN CHECKS", tone: "st-warn" };
      case "FALTA_CHECK": return { texto: "FALTA CHECK", tone: "st-err" };
      default: return { texto: "SIN PR", tone: "" };
    }
  }

  function buildChecksViewModel(raw) {
    const r = raw || {};
    const all = Array.isArray(r.checks) ? r.checks : [];
    const logs = new Map((Array.isArray(r.failedLogs) ? r.failedLogs : []).map((l) => [l.checkName, l]));
    const rojos = [];
    const pendientes = [];
    const sinClasificar = [];
    const pasan = [];
    const saltados = [];
    for (const c of all) {
      const bucket = String(c.bucket || "").toLowerCase();
      if (bucket === "pass") pasan.push(c);
      else if (bucket === "skipping") saltados.push(c);
      else if (bucket === "pending") pendientes.push(c);
      else if (bucket === "fail" || bucket === "cancel") rojos.push(c);
      else sinClasificar.push(c);
    }
    const entry = (c, kind) => {
      const log = logs.get(c.name);
      const lines = log ? log.lines.map((t) => ({ texto: String(t), clave: CLAVE_RE.test(t) })) : [];
      return {
        name: String(c.name || ""),
        workflow: String(c.workflow || ""),
        link: /^https?:\/\//.test(String(c.link || "")) ? String(c.link) : "",
        kind,
        lineas: lines.slice(0, MAX_LINEAS_LOG),
        masLineas: lines.slice(MAX_LINEAS_LOG),
        totalLines: log ? log.totalLines : 0,
      };
    };
    const atencion = rojos.map((c) => entry(c, "rojo"))
      .concat(pendientes.map((c) => entry(c, "pendiente")))
      .concat(sinClasificar.map((c) => entry(c, "sin_clasificar")));
    const estado = String(r.estado || "SIN_PR");
    const ghAvailable = r.ghAvailable !== false;
    const chip = chipFor(estado, ghAvailable);
    const resto = [];
    if (pasan.length) resto.push(`${pasan.length} pasan`);
    if (saltados.length) resto.push(`${saltados.length} saltados`);
    const nombrado = (c) => ({ name: String(c.name || ""), workflow: String(c.workflow || "") });
    const faltan = (Array.isArray(r.missingChecks) ? r.missingChecks : []).map((m) => ({ name: String(m.name || ""), hint: String(m.hint || "") }));

    let aviso = null;
    if (!ghAvailable) aviso = { tone: "err", texto: String(r.ghError || "gh no está disponible.") };
    else if (estado === "SIN_PR") aviso = { tone: "info", texto: "Esta rama no tiene PR todavía. Créala en borrador desde «Antes del push»." };
    else if (estado === "SIN_CHECKS") aviso = { tone: "warn", texto: "La PR no tiene checks: sin checks todavía. Vuelve a mirar en un rato." };

    let badge = chip.texto;
    let cls = "warn";
    if (!ghAvailable) cls = "err";
    else if (estado === "VERDE") { badge = `${pasan.length}/${pasan.length}`; cls = "ok"; }
    else if (estado === "ROJO") { badge = `${rojos.length} ROJO${rojos.length > 1 ? "S" : ""}`; cls = "err"; }
    else if (estado === "PENDIENTE") badge = "PEND";
    else if (estado === "SIN_CLASIFICAR") badge = "SIN CLASIF.";
    else if (estado === "FALTA_CHECK") { badge = "FALTA"; cls = "err"; }
    else if (estado === "SIN_PR") cls = "";

    let sub = "";
    if (!ghAvailable) sub = "gh no disponible";
    else if (estado === "SIN_PR") sub = "esta rama no tiene PR";
    else if (estado === "ROJO") sub = `${rojos[0].name} fallido`;
    else if (estado === "PENDIENTE") sub = `${pendientes.length} pendiente${pendientes.length > 1 ? "s" : ""}`;
    else if (estado === "SIN_CLASIFICAR") sub = `${sinClasificar.length} sin clasificar`;
    else if (estado === "SIN_CHECKS") sub = "sin checks todavía";
    else if (estado === "FALTA_CHECK") sub = faltan.length ? `falta ${faltan[0].name}` : "falta un check";
    else sub = `PR #${r.prNumber || ""}${r.draft ? " · borrador" : ""}`;

    return {
      estado,
      chip,
      aviso,
      pr: r.hasPr ? {
        numero: Number(r.prNumber || 0),
        titulo: String(r.prTitle || ""),
        url: /^https?:\/\//.test(String(r.prUrl || "")) ? String(r.prUrl) : "",
        borrador: Boolean(r.draft),
        base: String(r.baseBranch || ""),
      } : null,
      atencion,
      pasan: pasan.length,
      saltados: saltados.length,
      restoPasan: pasan.map(nombrado),
      restoSaltados: saltados.map(nombrado),
      lineaResto: resto.join(" · "),
      faltan,
      hasPending: pendientes.length > 0,
      badge,
      cls,
      sub,
    };
  }

  function shouldAutoRefresh(o) {
    return Boolean(o && o.stepOpen && o.vm && o.vm.hasPending);
  }

  // ---------------------------------------------------------------- Sonar (M3 a M5)

  const GRAVEDADES = ["BLOCKER", "CRITICAL", "MAJOR", "MINOR", "INFO"];

  // La fecha ya viene validada del núcleo (ISO) o vacía; vacía es «sin fecha legible».
  function formatDateEs(iso) {
    const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(String(iso || ""));
    return m ? `${m[3]}/${m[2]}/${m[1]}` : "";
  }

  function pct(n) {
    return `${Number(n || 0).toFixed(1).replace(".", ",")} %`;
  }

  function capitalize(text) {
    const t = String(text || "").trim();
    return t ? t[0].toUpperCase() + t.slice(1) : "";
  }

  function buildSonarViewModel(raw) {
    const r = raw || {};
    if (!r.loaded) {
      return { loaded: false, badge: "SIN CARGAR", cls: "", sub: "Carga el Excel de Sonar" };
    }
    const fecha = formatDateEs(r.analysisDateIso);
    const fechaLegible = fecha !== "";
    // Sin fecha el núcleo no cuenta nada: el 0 que trae no es una medida, así que no se enseña.
    const cambiados = fechaLegible ? Number(r.ficherosCambiadosTrasFecha || 0) : null;
    const viejo = Boolean(r.pareceViejo);
    const base = fechaLegible
      ? `El análisis es del ${fecha} y ${cambiados} ficheros han cambiado después.`
      : "El análisis viene sin fecha legible: no se sabe cuántos ficheros han cambiado después.";
    const total = Number(r.totalFiltradas || 0);
    const noCuadran = Number(r.noCuadran || 0);
    return {
      loaded: true,
      archivo: String(r.sourceFile || ""),
      fecha,
      fechaLegible,
      ficherosCambiados: cambiados,
      viejo,
      aviso: viejo ? `${base} ${capitalize(r.avisoViejo)}` : "",
      resumen: base,
      total,
      noCuadran,
      porcentaje: pct(r.porcentajeNoCuadran),
      porTipo: r.porTipo || {},
      porGravedad: r.porGravedad || {},
      reglas: Array.isArray(r.issuesByRule) ? r.issuesByRule : [],
      badge: viejo ? pct(r.porcentajeNoCuadran) : "AL DÍA",
      cls: viejo ? "err" : "ok",
      sub: viejo ? `${noCuadran} de ${total} no cuadran` : String(r.sourceFile || ""),
    };
  }

  // El nombre del fichero elegido viaja como un parámetro más: es solo texto para enseñar, nunca una ruta.
  function sonarUploadUrl(repo, fileName) {
    return `/api/sonar/cargar?repo=${encodeURIComponent(repo)}&filename=${encodeURIComponent(String(fileName || ""))}`;
  }

  function sonarIndex(raw) {
    const rows = (raw && Array.isArray(raw.rows) ? raw.rows : []).map((row) => ({
      row,
      hay: `${row.message} ${row.path} ${row.family}`.toLowerCase(),
    }));
    return { rows };
  }

  function sonarGroups(index, filtro) {
    const f = filtro || {};
    const texto = String(f.texto || "").trim().toLowerCase();
    const byFamily = f.vista === "familia";
    const groups = new Map();
    let total = 0;
    for (const item of index.rows) {
      const row = item.row;
      if (f.tipo && row.issueType !== f.tipo) continue;
      if (f.gravedad && row.severity !== f.gravedad) continue;
      if (texto && !item.hay.includes(texto)) continue;
      const key = (byFamily ? row.family : row.path) || "(sin fichero)";
      let g = groups.get(key);
      if (!g) {
        g = { key, total: 0, noCuadran: 0, rows: [] };
        groups.set(key, g);
      }
      g.total++;
      if (!row.cuadra) g.noCuadran++;
      g.rows.push(row);
      total++;
    }
    const list = Array.from(groups.values()).sort((a, b) => b.total - a.total || (a.key < b.key ? -1 : 1));
    return { total, groups: list, noCuadran: list.reduce((a, g) => a + g.noCuadran, 0) };
  }

  function sonarFilterOptions(raw) {
    const r = raw || {};
    const gravedades = Object.keys(r.porGravedad || {}).sort((a, b) => GRAVEDADES.indexOf(a) - GRAVEDADES.indexOf(b));
    return { tipos: Object.keys(r.porTipo || {}).sort(), gravedades };
  }

  function sonarRowView(row) {
    const path = String(row.path || "");
    const name = path.split("/").pop() || "(sin fichero)";
    const line = Number(row.line || 0);
    const falta = row.motivo === "el fichero no está";
    return {
      label: line > 0 ? `${name}:${line}` : name,
      title: line > 0 ? `${path}:${line}` : path,
      file: path,
      line: line > 0 ? line : 1,
      clickable: path !== "" && !falta,
      cuadra: Boolean(row.cuadra),
      motivo: row.cuadra ? "" : String(row.motivo || ""),
      severity: String(row.severity || ""),
      issueType: String(row.issueType || ""),
      message: String(row.message || ""),
    };
  }

  // ---------------------------------------------------------------- pasos

  function buildStepsViewModel(o) {
    const pre = o.prepush;
    const chk = o.checks;
    const son = o.sonar;
    return [
      { id: "prepush", name: "Antes del push", sub: pre ? pre.summary : (o.olvidado ? "Vuelve a comprobar" : "Comprobando…"), badge: pre ? pre.badge : (o.olvidado ? "SIN MIRAR" : "…"), cls: pre ? pre.stepCls : "" },
      { id: "checks", name: "PR y checks", sub: chk ? chk.sub : "Pulsa para mirar", badge: chk ? chk.badge : "SIN MIRAR", cls: chk ? chk.cls : "" },
      { id: "sonar", name: "Sonar", sub: son ? son.sub : "Comprobando…", badge: son ? son.badge : "…", cls: son ? son.cls : "" },
    ].map((s) => Object.assign(s, { active: s.id === o.active }));
  }

  const api = {
    MAX_LINEAS_LOG,
    CHECKS_REFRESH_MS,
    motivoFrase,
    buildEnvioViewModel,
    canPushWith,
    commitBody,
    pushBody,
    crearBody,
    actionOutcome,
    AVISO_RAMA,
    pasoTrasAccion,
    olvidarResultados,
    observarRama,
    buildChecksViewModel,
    shouldAutoRefresh,
    buildSonarViewModel,
    sonarUploadUrl,
    sonarIndex,
    sonarGroups,
    sonarFilterOptions,
    sonarRowView,
    buildStepsViewModel,
  };

  if (typeof module === "object" && module.exports) {
    module.exports = api;
  }
  root.IdeEntrega = api;
})(typeof globalThis !== "undefined" ? globalThis : this);
