"use strict";

// Vista Entrega, segunda pieza (D2). Los JSON de tests/web/fixtures los generan los nucleos reales:
//   java tests/WebScenario.java ... --fixtures tests/web/fixtures   (ver la cabecera de tests/WebScenario.java)

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const zlib = require("node:zlib");
const core = require("../../src/ide/web/core.js");
const E = require("../../src/ide/web/entrega-core.js");

const FX = path.join(__dirname, "fixtures");
const fx = (name) => JSON.parse(fs.readFileSync(path.join(FX, `${name}.json`), "utf8"));
const fxGz = (name) => JSON.parse(zlib.gunzipSync(fs.readFileSync(path.join(FX, `${name}.json.gz`))).toString("utf8"));

// ------------------------------------------------------------------ V1 a V4: Antes del push

test("V1: las comprobaciones salen con nombres para leer y no con su id interno", () => {
  const vm = core.buildPrepushViewModel(fx("prepush-mal"));
  assert.deepEqual(vm.checks.map((c) => c.nombre), [
    "Veredicto de la última tarea", "Rama y árbol", "Tests", "Cobertura",
    "Tests quitados o apagados", "Marcadores prohibidos", "Parent del pom", "Título de la PR",
  ]);
  assert.deepEqual(vm.checks.map((c) => c.id), [
    "veredicto", "rama", "tests", "cobertura", "puertas", "marcadores", "parent", "titulo",
  ]);
});

test("V2: la tarjeta da las tres cuentas: bien, mal y sin medir", () => {
  const raw = fx("prepush-mal");
  const vm = core.buildPrepushViewModel(raw);
  const n = (st) => raw.checks.filter((c) => c.estado === st).length;
  assert.equal(vm.summary, `${n("BIEN")} bien · ${n("MAL")} mal · ${n("SIN_MEDIR")} sin medir`);
  assert.ok(n("BIEN") > 0 && n("MAL") > 0 && n("SIN_MEDIR") > 0, "el JSON real trae los tres estados");
  assert.equal(vm.badge, `${n("MAL")} MAL`);
  const sinConfig = core.buildPrepushViewModel(fx("prepush-sin-config"));
  assert.match(sinConfig.summary, /^\d+ bien · 0 mal · \d+ sin medir$/);
});

test("V3: cada sin medir dice que hacer, con su boton si lo hay, y la jerga queda en el tooltip", () => {
  const vm = core.buildPrepushViewModel(fx("prepush-mal"));
  const veredicto = vm.checks.find((c) => c.id === "veredicto");
  assert.equal(veredicto.estado, "SIN_MEDIR");
  assert.equal(veredicto.pista, "Pulsa Verificar");
  assert.equal(veredicto.accion, "verificar");
  assert.match(veredicto.detalle, /veredicto\.properties/);
  assert.doesNotMatch(veredicto.texto, /veredicto\.properties/);
  assert.equal(veredicto.texto, "Pulsa Verificar");

  const sin = core.buildPrepushViewModel(fx("prepush-sin-config"));
  for (const id of ["tests", "cobertura"]) {
    const c = sin.checks.find((x) => x.id === id);
    assert.equal(c.estado, "SIN_MEDIR");
    assert.equal(c.pista, "Pasa los tests con cobertura");
    assert.equal(c.accion, "");
  }
  for (const c of sin.checks.filter((x) => x.estado === "SIN_MEDIR")) {
    assert.ok(c.pista.length > 0, `${c.id} sin medir debe decir que hacer`);
  }
  for (const c of vm.checks.filter((x) => x.estado !== "SIN_MEDIR")) {
    assert.equal(c.pista, "", `${c.id} con estado ${c.estado} no lleva pista`);
    assert.equal(c.texto, c.detalle);
  }
});

test("V4: con la rama sin commits propios no propone titulo y lo dice", () => {
  const raw = fx("prepush-sin-commits");
  assert.equal(raw.hasOwnCommits, false);
  const vm = core.buildPrepushViewModel(raw);
  assert.equal(vm.sinCommitsPropios, true);
  assert.equal(vm.tituloPropuesto, "");
  const titulo = vm.checks.find((c) => c.id === "titulo");
  assert.equal(titulo.estado, "SIN_MEDIR");
  assert.equal(titulo.pista, "Haz un commit en la rama");
  assert.equal(core.buildPrepushViewModel(fx("prepush-mal")).sinCommitsPropios, false);
});

// ------------------------------------------------------------------ Enviar

test("Enviar: el modelo enseña rama, remoto, commits y ficheros del JSON real", () => {
  const raw = fx("envio-sucio");
  const vm = E.buildEnvioViewModel(raw, { sentHash: "" });
  assert.equal(vm.branch, "feat/retry-invoice");
  assert.equal(vm.remote, "origin");
  assert.equal(vm.base, "main");
  assert.equal(vm.hashCorto, raw.headSha.slice(0, 7));
  assert.deepEqual(vm.commits.map((c) => c.subject), ["feat: reintento de facturas"]);
  assert.equal(vm.commits[0].hash, raw.headSha.slice(0, 7));
  assert.deepEqual(vm.files, raw.files);
  assert.ok(vm.files.includes("NOTAS.md"));
  assert.deepEqual(vm.mal.map((m) => m.nombre), ["Rama y árbol", "Tests quitados o apagados", "Marcadores prohibidos"]);
  assert.equal(vm.needsConfirm, true);
  assert.equal(vm.canPush, true);
  assert.equal(vm.elegirRemoto, false);
});

test("TP3 y R3-4: el paso Push cuenta los commits que salen y dice contra que", () => {
  const sucio = E.buildEnvioViewModel(fx("envio-sucio"), { sentHash: "" });
  assert.equal(sucio.resumenCommits, "1 commit que sale");
  assert.equal(sucio.frenteCommits, "frente a origin/main (la rama aún no está en el remoto)");
  const tras = E.buildEnvioViewModel(fx("envio-tras-commit"), { sentHash: "" });
  assert.equal(tras.resumenCommits, "2 commits que salen");
  const subida = E.buildEnvioViewModel(fx("envio-tras-push"), { sentHash: "" });
  assert.equal(subida.commits.length, 0);
  assert.equal(subida.resumenCommits, "Ningún commit sale");
  assert.equal(subida.frenteCommits, "frente a origin/feat/retry-invoice");
  assert.equal(subida.bloqueoPush, "No hay commits que enviar: la rama ya está en el remoto.");
  const sin = E.buildEnvioViewModel(fx("envio-sin-remoto"), { sentHash: "" });
  assert.equal(sin.resumenCommits, "Últimos 2 commits de la rama (no se sabe cuáles salen)");
  assert.equal(sin.frenteCommits, "sin rama base ni rama en el remoto con la que comparar");
  assert.doesNotMatch(sin.resumenCommits, /que salen?$/);
});

test("Enviar: la ventana manda la lista marcada y nunca el punto", () => {
  const raw = fx("envio-sucio");
  assert.deepEqual(E.commitBody(["README.md", "NOTAS.md"], "  mi mensaje "), { message: "mi mensaje", files: ["README.md", "NOTAS.md"] });
  assert.equal(E.commitBody([], "mensaje"), null);
  assert.equal(E.commitBody(["README.md"], "   "), null);
  assert.equal(E.commitBody(["."], "mensaje"), null);
  assert.equal(E.commitBody(["README.md", "."], "mensaje"), null);
  assert.equal(E.commitBody(["./"], "mensaje"), null);
  assert.ok(raw.files.every((f) => f !== "." && f !== "./"));
});

test("Enviar: el push manda el hash que vio el usuario y el segundo clic manda confirmarMal", () => {
  const vm = E.buildEnvioViewModel(fx("envio-sucio"), { sentHash: "" });
  assert.deepEqual(E.pushBody(vm, "", false), { visto: fx("envio-sucio").headSha, remoto: "origin", confirmarMal: false });
  assert.deepEqual(E.pushBody(vm, "", true), { visto: fx("envio-sucio").headSha, remoto: "origin", confirmarMal: true });
  assert.deepEqual(E.crearBody(vm, "T", "C"), { visto: fx("envio-sucio").headSha, titulo: "T", cuerpo: "C" });
});

test("Enviar: tras un push, el mismo hash queda enviado y no se ofrece otra vez", () => {
  const raw = fx("envio-tras-commit");
  const antes = E.buildEnvioViewModel(raw, { sentHash: "" });
  assert.equal(antes.canPush, true);
  assert.equal(antes.enviado, false);
  const despues = E.buildEnvioViewModel(raw, { sentHash: raw.headSha });
  assert.equal(despues.enviado, true);
  assert.equal(despues.canPush, false);
  const recargado = E.buildEnvioViewModel(fx("envio-tras-push"), { sentHash: "" });
  assert.equal(recargado.canPush, false, "con la rama ya en el remoto no queda nada que enviar");
});

test("Enviar: con dos remotos se elige de la lista y sin elegir no hay push", () => {
  const raw = fx("envio-dos-remotos");
  const vm = E.buildEnvioViewModel(raw, { sentHash: "" });
  assert.deepEqual(vm.remotes, ["origin", "upstream"]);
  assert.equal(vm.elegirRemoto, true);
  assert.equal(vm.remote, "");
  assert.equal(E.canPushWith(vm, ""), false);
  assert.equal(E.canPushWith(vm, "upstream"), true);
  assert.equal(E.canPushWith(vm, "--force"), false, "solo vale un remoto de la lista");
  assert.deepEqual(E.pushBody(vm, "upstream", false), { visto: raw.headSha, remoto: "upstream", confirmarMal: false });
});

test("Enviar: rama protegida y repo sin remoto no dejan enviar y dicen por que", () => {
  const prot = E.buildEnvioViewModel(fx("envio-protegida"), { sentHash: "" });
  assert.equal(prot.protegida, true);
  assert.equal(prot.canPush, false);
  assert.match(prot.bloqueoPush, /protegida/);
  const sin = E.buildEnvioViewModel(fx("envio-sin-remoto"), { sentHash: "" });
  assert.equal(sin.sinRemoto, true);
  assert.equal(sin.canPush, false);
  assert.match(sin.bloqueoPush, /remoto/);
});

test("Motivos: cada motivo real tiene su frase y la frase no enseña el codigo", () => {
  const motivos = ["protegida", "hash", "confirmar", "vacia", "remoto", "pr_existe", "credenciales", "sin_subir", "fichero", "fallo_git", "fallo_gh"];
  const vistos = new Set();
  for (const f of fs.readdirSync(FX).filter((n) => /^(commit|push|crear)-.*\.json$/.test(n))) {
    const r = JSON.parse(fs.readFileSync(path.join(FX, f), "utf8"));
    if (r.motivo) vistos.add(r.motivo);
  }
  for (const m of motivos) {
    assert.ok(vistos.has(m), `el nucleo real da el motivo ${m} en algun fixture`);
    const frase = E.motivoFrase(m);
    assert.ok(frase.length > 10, `frase para ${m}`);
    assert.doesNotMatch(frase, /_|motivo|[\[\]()]/, `la frase de ${m} no enseña el codigo`);
    assert.notEqual(frase, m);
  }
  for (const m of vistos) assert.ok(E.motivoFrase(m).length > 10, `motivo ${m} sin frase`);
  assert.ok(E.motivoFrase("algo_nuevo").length > 10, "un motivo desconocido tambien sale en frase");
  assert.ok(!E.motivoFrase("algo_nuevo").includes("algo_nuevo"), "un motivo nuevo no enseña su codigo");
});

test("Resultado de una accion: ok, frase por motivo, enlace de la PR y salida solo donde ayuda", () => {
  const ok = E.actionOutcome("push", fx("push-ok"), { remote: "origin" });
  assert.equal(ok.ok, true);
  assert.match(ok.texto, /origin/);
  const hash = E.actionOutcome("push", fx("push-hash"));
  assert.equal(hash.ok, false);
  assert.equal(hash.texto, E.motivoFrase("hash"));
  assert.equal(hash.pedirConfirmar, false);
  const conf = E.actionOutcome("push", fx("push-confirmar"));
  assert.equal(conf.pedirConfirmar, true);
  const crear = E.actionOutcome("crear", fx("crear-ok"));
  assert.equal(crear.ok, true);
  assert.equal(crear.url, "https://example.invalid/pr/88");
  const existe = E.actionOutcome("crear", fx("crear-pr-existe"));
  assert.equal(existe.ok, false);
  assert.equal(existe.url, "https://example.invalid/pr/44");
  const git = E.actionOutcome("push", fx("push-fallo-git"));
  assert.match(git.detalle, /rechazado por el servidor de prueba/);
  const cred = E.actionOutcome("push", fx("push-credenciales"));
  assert.equal(cred.texto, E.motivoFrase("credenciales"));
  const commit = E.actionOutcome("commit", fx("commit-ok"));
  assert.equal(commit.ok, true);
  assert.equal(commit.recargar, true);
  const fichero = E.actionOutcome("commit", fx("commit-fichero"));
  assert.equal(fichero.texto, E.motivoFrase("fichero"));
});

// ------------------------------------------------------------------ PR y checks (M2)

test("M2: 26 checks con uno en rojo: el rojo primero con sus lineas clave y el resto en una linea con su cuenta", () => {
  const raw = fx("checks-26-rojo");
  assert.equal(raw.checks.length, 26);
  const vm = E.buildChecksViewModel(raw);
  assert.equal(vm.chip.texto, "ROJO");
  assert.equal(vm.atencion.length, 1);
  assert.equal(vm.atencion[0].name, "ci-build-fail");
  assert.equal(vm.atencion[0].kind, "rojo");
  assert.equal(vm.pasan, 19);
  assert.equal(vm.saltados, 6);
  assert.equal(vm.lineaResto, "19 pasan · 6 saltados");
  const log = vm.atencion[0];
  assert.equal(log.lineas.length, E.MAX_LINEAS_LOG);
  assert.equal(log.lineas.length + log.masLineas.length, raw.failedLogs[0].lines.length);
  assert.ok(log.lineas.some((l) => l.clave && /InvoiceRetryTest\.reintenta:28/.test(l.texto)), "marca las lineas clave");
  assert.equal(vm.hasPending, false);
  assert.equal(vm.badge, "1 ROJO");
});

test("M2: los rojos van antes que los pendientes y los pendientes antes que lo que pasa", () => {
  const rojo = fx("checks-26-rojo");
  const pend = fx("checks-pendientes");
  const mezcla = Object.assign({}, rojo, {
    estado: "ROJO",
    checks: [...pend.checks, ...rojo.checks.slice().reverse()],
  });
  const vm = E.buildChecksViewModel(mezcla);
  assert.deepEqual(vm.atencion.map((c) => c.kind), ["rojo", "pendiente", "pendiente"]);
  assert.equal(vm.atencion[0].name, "ci-build-fail");
  assert.equal(vm.pasan, 19 + pend.checks.filter((c) => c.bucket === "pass").length);
});

test("M2: pendientes se ven primero, se cuentan y piden refresco solo con el paso abierto", () => {
  const vm = E.buildChecksViewModel(fx("checks-pendientes"));
  assert.equal(vm.chip.texto, "PENDIENTE");
  assert.deepEqual(vm.atencion.map((c) => c.name), ["sec-scan", "deploy-preview"]);
  assert.equal(vm.hasPending, true);
  assert.equal(E.shouldAutoRefresh({ stepOpen: true, vm }), true);
  assert.equal(E.shouldAutoRefresh({ stepOpen: false, vm }), false);
  assert.equal(E.shouldAutoRefresh({ stepOpen: true, vm: E.buildChecksViewModel(fx("checks-verde")) }), false);
  assert.equal(E.shouldAutoRefresh({ stepOpen: true, vm: E.buildChecksViewModel(fx("checks-26-rojo")) }), false);
  assert.equal(E.shouldAutoRefresh({ stepOpen: true, vm: null }), false);
  assert.equal(E.CHECKS_REFRESH_MS, 60000);
});

test("M2: verde, sin PR, sin checks todavia y gh sin sesion se dicen en una frase", () => {
  const verde = E.buildChecksViewModel(fx("checks-verde"));
  assert.equal(verde.atencion.length, 0);
  assert.equal(verde.lineaResto, "3 pasan");
  assert.equal(verde.badge, "3/3");
  assert.equal(verde.pr.numero, 44);
  assert.equal(verde.pr.borrador, true);
  const sinPr = E.buildChecksViewModel(fx("checks-sin-pr"));
  assert.equal(sinPr.chip.texto, "SIN PR");
  assert.match(sinPr.aviso.texto, /no tiene PR/);
  const sinChecks = E.buildChecksViewModel(fx("checks-sin-checks"));
  assert.equal(sinChecks.chip.texto, "SIN CHECKS");
  assert.match(sinChecks.aviso.texto, /sin checks todavía/);
  const noGh = E.buildChecksViewModel(fx("checks-gh-sin-sesion"));
  assert.equal(noGh.chip.texto, "GH");
  assert.match(noGh.aviso.texto, /gh auth login/);
});

test("TP10: un check sin bucket o con uno desconocido no cuenta como verde: se enseña como sin clasificar", () => {
  const base = fx("checks-verde");
  const raw = Object.assign({}, base, {
    estado: "SIN_CLASIFICAR",
    checks: [
      { name: "ci-build", state: "SUCCESS", bucket: "pass", workflow: "CI", link: "" },
      { name: "sin-bucket", state: "FAILURE", workflow: "X", link: "" },
      { name: "bucket-raro", state: "SUCCESS", bucket: "mystery", workflow: "X", link: "" },
    ],
    failedLogs: [],
  });
  const vm = E.buildChecksViewModel(raw);
  assert.equal(vm.chip.texto, "SIN CLASIFICAR");
  assert.deepEqual(vm.atencion.map((c) => [c.name, c.kind]), [["sin-bucket", "sin_clasificar"], ["bucket-raro", "sin_clasificar"]]);
  assert.equal(vm.pasan, 1);
  assert.notEqual(vm.cls, "ok");
  assert.match(vm.sub, /sin clasificar/);
});

test("TP8: un check en rojo que no es de Actions enseña su aviso en lugar de un log", () => {
  const raw = Object.assign({}, fx("checks-26-rojo"), {
    checks: [{ name: "Sonar", state: "FAILURE", bucket: "fail", workflow: "", link: "https://sonar.example.invalid/x" }],
    failedLogs: [{ checkName: "Sonar", runId: "", savedPath: "", totalLines: 0, lines: ["este check no es de Actions: ábrelo en su enlace"] }],
  });
  const vm = E.buildChecksViewModel(raw);
  assert.equal(vm.atencion[0].lineas[0].texto, "este check no es de Actions: ábrelo en su enlace");
  assert.equal(vm.atencion[0].link, "https://sonar.example.invalid/x");
});

test("TP11: la PR creada tras una cerrada o fusionada lo dice junto al aviso de creada", () => {
  const out = E.actionOutcome("crear", {
    hecho: true, motivo: "",
    salida: "La PR anterior (#52) estaba fusionada: esta es una nueva.\nhttps://example.invalid/pr/53",
  });
  assert.equal(out.ok, true);
  assert.match(out.texto, /PR en borrador creada\./);
  assert.match(out.texto, /La PR anterior \(#52\) estaba fusionada/);
  assert.equal(out.url, "https://example.invalid/pr/53");
  assert.equal(E.actionOutcome("crear", fx("crear-ok")).texto, "PR en borrador creada.");
});

// ------------------------------------------------------------------ Sonar (M3 a M5)

test("Sonar sin cargar: lo dice y deja cargar", () => {
  const vm = E.buildSonarViewModel(fx("sonar-no-cargado"));
  assert.equal(vm.loaded, false);
  assert.equal(vm.badge, "SIN CARGAR");
});

test("R3-2: la vista manda el nombre del fichero elegido, como texto codificado, y el informe lo enseña", () => {
  const url = E.sonarUploadUrl("demo", "informe ñ & más.xlsx");
  const u = new URL(url, "http://localhost");
  assert.equal(u.pathname, "/api/sonar/cargar");
  assert.equal(u.searchParams.get("repo"), "demo");
  assert.equal(u.searchParams.get("filename"), "informe ñ & más.xlsx");
  // un nombre con barras sigue siendo un parámetro: no cambia la ruta ni añade otros
  const raro = new URL(E.sonarUploadUrl("demo", "../../x.xlsx?repo=otro"), "http://localhost");
  assert.equal(raro.pathname, "/api/sonar/cargar");
  assert.equal(raro.searchParams.get("repo"), "demo");
  assert.equal(raro.searchParams.get("filename"), "../../x.xlsx?repo=otro");
  const raw = fxGz("sonar-1615");
  assert.equal(E.buildSonarViewModel(raw).archivo, raw.sourceFile);
  assert.notEqual(raw.sourceFile, "fichero.xlsx");
});

test("R3-3: el resumen de cada paso del lateral se parte en líneas y nunca se corta con puntos suspensivos", () => {
  // La medida real (scrollWidth <= clientWidth a 1366 y a 1440) se toma en el navegador; aquí se fija la regla.
  const css = fs.readFileSync(path.join(__dirname, "../../src/ide/web/styles.css"), "utf8");
  const regla = /\.step-sub\{([^}]*)\}/.exec(css);
  assert.ok(regla, "debe existir la regla .step-sub");
  assert.doesNotMatch(regla[1], /text-overflow/);
  assert.doesNotMatch(regla[1], /white-space:\s*nowrap/);
  assert.doesNotMatch(regla[1], /overflow:\s*hidden/);
  // button{white-space:nowrap} se hereda: sin esta línea el resumen no se parte aunque no quepa
  assert.match(regla[1], /white-space:\s*normal/);
  assert.match(regla[1], /overflow-wrap:\s*anywhere/);
});

test("M5: la cabecera da la fecha del analisis, los ficheros cambiados despues y el aviso de viejo", () => {
  const raw = fxGz("sonar-1615");
  const vm = E.buildSonarViewModel(raw);
  assert.equal(vm.loaded, true);
  assert.equal(vm.fecha, "20/11/2026");
  assert.equal(vm.ficherosCambiados, raw.ficherosCambiadosTrasFecha);
  assert.equal(raw.pareceViejo, true);
  assert.equal(vm.viejo, true);
  assert.match(vm.aviso, /20\/11\/2026/);
  assert.match(vm.aviso, new RegExp(`${raw.ficherosCambiadosTrasFecha} ficheros`));
  assert.match(vm.aviso, /viejo/i);
  assert.equal(vm.noCuadran, raw.noCuadran);
  assert.equal(vm.total, 1615);
  assert.equal(vm.porcentaje, "26,6 %");
  assert.equal(vm.badge, "26,6 %");
});

test("M3: grupos por fichero y por familia con su cuenta y cuantas no cuadran, que suman el total", () => {
  const raw = fxGz("sonar-1615");
  const idx = E.sonarIndex(raw);
  for (const vista of ["fichero", "familia"]) {
    const g = E.sonarGroups(idx, { vista, tipo: "", gravedad: "", texto: "" });
    assert.equal(g.total, 1615);
    assert.equal(g.groups.reduce((a, x) => a + x.total, 0), 1615);
    assert.equal(g.groups.reduce((a, x) => a + x.noCuadran, 0), raw.noCuadran);
    for (let i = 1; i < g.groups.length; i++) assert.ok(g.groups[i - 1].total >= g.groups[i].total, "de mas a menos");
  }
  const porFichero = E.sonarGroups(idx, { vista: "fichero", tipo: "", gravedad: "", texto: "" });
  assert.equal(porFichero.groups.length, raw.byFile.length);
  const porFamilia = E.sonarGroups(idx, { vista: "familia", tipo: "", gravedad: "", texto: "" });
  assert.equal(porFamilia.groups.length, raw.byFamily.length);
  const top = raw.byFile.slice().sort((a, b) => b.total - a.total)[0];
  assert.equal(porFichero.groups[0].total, top.total);
});

test("M3: el filtro por tipo, gravedad y texto recalcula las cuentas", () => {
  const raw = fxGz("sonar-1615");
  const idx = E.sonarIndex(raw);
  const base = { vista: "fichero", tipo: "", gravedad: "", texto: "" };
  const bug = E.sonarGroups(idx, Object.assign({}, base, { tipo: "BUG" }));
  assert.equal(bug.total, raw.porTipo.BUG);
  const blocker = E.sonarGroups(idx, Object.assign({}, base, { gravedad: "BLOCKER" }));
  assert.equal(blocker.total, raw.porGravedad.BLOCKER);
  const both = E.sonarGroups(idx, Object.assign({}, base, { tipo: "BUG", gravedad: "BLOCKER" }));
  assert.equal(both.total, raw.rows.filter((r) => r.issueType === "BUG" && r.severity === "BLOCKER").length);
  const txt = E.sonarGroups(idx, Object.assign({}, base, { texto: "  SVC1.java " }));
  assert.equal(txt.total, raw.rows.filter((r) => /svc1\.java/i.test(r.path)).length);
  const msg = E.sonarGroups(idx, Object.assign({}, base, { texto: "unused private field" }));
  assert.equal(msg.total, raw.rows.filter((r) => /unused private field/i.test(r.message)).length);
  assert.ok(msg.total > 0 && msg.total < 1615);
  const none = E.sonarGroups(idx, Object.assign({}, base, { texto: "zzz-no-existe" }));
  assert.equal(none.total, 0);
  assert.equal(none.groups.length, 0);
  assert.deepEqual(E.sonarFilterOptions(raw).tipos, ["BUG", "CODE_SMELL", "VULNERABILITY"]);
  assert.deepEqual(E.sonarFilterOptions(raw).gravedades, ["BLOCKER", "CRITICAL", "MAJOR"]);
});

test("M4: la ubicacion es nombre y linea sin partir, con la ruta entera al pasar el raton", () => {
  const raw = fxGz("sonar-1615");
  const row = raw.rows.find((r) => r.line > 0 && r.cuadra);
  const v = E.sonarRowView(row);
  const name = row.path.split("/").pop();
  assert.equal(v.label, `${name}:${row.line}`);
  assert.equal(v.title, `${row.path}:${row.line}`);
  assert.equal(v.clickable, true);
  assert.equal(v.cuadra, true);
  assert.doesNotMatch(v.label, /\s/);
  const missing = raw.rows.find((r) => r.motivo === "el fichero no está");
  assert.ok(missing, "el JSON real trae filas de ficheros que ya no estan");
  assert.equal(E.sonarRowView(missing).clickable, false);
  const rare = raw.rows.find((r) => r.rareLine);
  assert.equal(E.sonarRowView(rare).label, rare.path.split("/").pop());
  const bad = raw.rows.find((r) => !r.cuadra && /^la línea \d+ no existe/.test(r.motivo));
  assert.equal(E.sonarRowView(bad).cuadra, false);
  assert.equal(E.sonarRowView(bad).motivo, bad.motivo);
});

test("Rendimiento del modelo: filtrar 1.615 filas tarda poco por pulsacion", () => {
  const idx = E.sonarIndex(fxGz("sonar-1615"));
  const t0 = process.hrtime.bigint();
  const texto = "remove this unused private field value";
  for (let i = 1; i <= texto.length; i++) {
    E.sonarGroups(idx, { vista: "fichero", tipo: "", gravedad: "", texto: texto.slice(0, i) });
  }
  const ms = Number(process.hrtime.bigint() - t0) / 1e6 / texto.length;
  assert.ok(ms < 20, `cada pulsacion tarda ${ms.toFixed(2)} ms`);
});

// ------------------------------------------------------------------ pasos de la vista

test("Pasos: cada paso lleva su estado y 'Volver a mirar' lo pide quien lo abre", () => {
  const steps = E.buildStepsViewModel({
    prepush: core.buildPrepushViewModel(fx("prepush-mal")),
    checks: E.buildChecksViewModel(fx("checks-26-rojo")),
    sonar: E.buildSonarViewModel(fxGz("sonar-1615")),
    active: "checks",
  });
  assert.deepEqual(steps.map((s) => s.id), ["prepush", "checks", "sonar"]);
  assert.deepEqual(steps.map((s) => s.name), ["Antes del push", "PR y checks", "Sonar"]);
  assert.equal(steps[1].active, true);
  assert.equal(steps[1].badge, "1 ROJO");
  assert.equal(steps[1].cls, "err");
  assert.equal(steps[2].badge, "26,6 %");
  const sinMirar = E.buildStepsViewModel({ prepush: null, checks: null, sonar: null, active: "prepush" });
  assert.deepEqual(sinMirar.map((s) => s.badge), ["…", "SIN MIRAR", "…"]);
  for (const s of steps.concat(sinMirar)) assert.doesNotMatch(s.name + s.sub + s.badge, /\bPR1b?\b|\bPR2\b|\bPR3\b/);
});

// ------------------------------------------------------------------ Ronda 4: E1, E3 y E4

// Carga la vista de verdad (entrega.js y entrega-checks.js) con un App de mentira: sin DOM y con el
// servidor que dice cada test. Así se prueba el código que corre en el navegador, no una copia.
// Se carga una vez (require guarda el módulo); cada test empieza con el estado vacío y su cola de respuestas.
let vistaCargada = null;
function loadEntregaView(responder) {
  if (!vistaCargada) {
    vistaCargada = {
      C: core,
      state: { prepushByRepo: {}, repo: "demo", repos: [], rightView: "entrega" },
      $: () => null,
      apiJson: (url) => vistaCargada.responder(url),
      // como en app.js: la lista de repos con la rama de cada uno, y lo que se repinta
      refreshRepos: async () => { vistaCargada.state.repos = (await vistaCargada.apiJson("/api/repos")).repos; },
      renderStatus: () => { vistaCargada.repintados.push("barra"); },
      renderCenter: () => { vistaCargada.repintados.push("chat"); },
    };
    globalThis.IdeApp = vistaCargada;
    require("../../src/ide/web/entrega.js");
    const realSetInterval = globalThis.setInterval;
    globalThis.setInterval = () => 0;
    try { require("../../src/ide/web/entrega-checks.js"); } finally { globalThis.setInterval = realSetInterval; }
  }
  vistaCargada.responder = responder;
  vistaCargada.state.entrega.byRepo = {};
  vistaCargada.state.entrega.step = "prepush";
  vistaCargada.state.prepushByRepo = {};
  vistaCargada.state.repos = [];
  vistaCargada.repintados = [];
  return vistaCargada;
}

const envioDe = (rama, head, repo = "demo") =>
  Object.assign({}, fx("envio-sucio"), { repo, branch: rama, headSha: head });

test("E1: al cambiar de rama, los resultados, el hash enviado y el borrador de la rama anterior no se enseñan", async () => {
  const respuestas = [];
  const App = loadEntregaView(async () => respuestas.shift());
  const rd = App.entregaData("demo");

  respuestas.push(envioDe("feat/web", "a".repeat(40)));
  await App.refreshEnvio("demo");
  // lo que el usuario hizo en feat/web
  rd.msg.commit = E.actionOutcome("commit", { hecho: true, salida: "" });
  rd.msg.push = E.actionOutcome("push", { hecho: true, salida: "" }, { remote: "origin" });
  rd.msg.crear = E.actionOutcome("crear", { hecho: false, motivo: "pr_existe", salida: "https://example.invalid/pr/7" });
  rd.sentHash = "a".repeat(40);
  rd.draft.titulo = "titulo de feat/web";
  rd.draft.cuerpo = "cuerpo de feat/web";
  rd.confirmando = true;
  rd.checks = fx("checks-verde");

  // otra vuelta a la misma rama: nada se pierde (así sigue el «Commit hecho.» tras refrescar)
  respuestas.push(envioDe("feat/web", "a".repeat(40)));
  await App.refreshEnvio("demo");
  assert.equal(rd.msg.push.texto, "Enviado a origin.");
  assert.equal(rd.draft.titulo, "titulo de feat/web");
  assert.equal(rd.sentHash, "a".repeat(40));

  // desde la terminal: git checkout -b feat/dos y un commit; el usuario vuelve y pulsa «Volver a comprobar»
  respuestas.push(envioDe("feat/dos", "b".repeat(40)));
  await App.refreshEnvio("demo");
  assert.equal(rd.envio.branch, "feat/dos");
  assert.deepEqual(rd.msg, {}, "ni «Commit hecho.» ni «Enviado a origin.» ni «ya tiene una PR»");
  assert.equal(rd.sentHash, "");
  assert.equal(rd.draft.titulo, null, "el titulo vuelve a ser el propuesto");
  assert.equal(rd.draft.cuerpo, null, "el cuerpo vuelve a ser el propuesto");
  assert.equal(rd.confirmando, false);
  assert.equal(rd.checks, null, "los checks eran de la PR de la rama anterior");
  const vm = E.buildEnvioViewModel(rd.envio, { sentHash: rd.sentHash });
  assert.equal(vm.enviado, false);
});

test("E1: un fallo al leer lo que se envía no hace olvidar la rama; el cambio se nota al volver a leer", async () => {
  const respuestas = [];
  const App = loadEntregaView(async () => { const r = respuestas.shift(); if (r instanceof Error) throw r; return r; });
  const rd = App.entregaData("demo");
  respuestas.push(envioDe("feat/web", "a".repeat(40)));
  await App.refreshEnvio("demo");
  rd.msg.push = E.actionOutcome("push", { hecho: true, salida: "" }, { remote: "origin" });
  respuestas.push(new Error("caido"));
  await App.refreshEnvio("demo");
  assert.equal(rd.envio, null);
  assert.equal(rd.msg.push.texto, "Enviado a origin.", "con el servidor caido no se sabe si la rama cambio");
  respuestas.push(envioDe("feat/dos", "b".repeat(40)));
  await App.refreshEnvio("demo");
  assert.deepEqual(rd.msg, {});
});

test("E1: el mismo nombre de rama en otro repo tampoco hereda lo hecho", async () => {
  const respuestas = [];
  const App = loadEntregaView(async () => respuestas.shift());
  const rd = App.entregaData("demo");
  respuestas.push(envioDe("feat/web", "a".repeat(40), "demo"));
  await App.refreshEnvio("demo");
  rd.msg.commit = E.actionOutcome("commit", { hecho: true, salida: "" });
  respuestas.push(envioDe("feat/web", "c".repeat(40), "otro"));
  await App.refreshEnvio("demo");
  assert.deepEqual(rd.msg, {});
});

test("E3: los que pasan y los saltados van contados en una línea que se abre al pulsar y enseña sus nombres", () => {
  const raw = fx("checks-26-rojo");
  const vm = E.buildChecksViewModel(raw);
  assert.equal(vm.lineaResto, "19 pasan · 6 saltados");
  assert.deepEqual(vm.restoPasan.map((c) => c.name), raw.checks.filter((c) => c.bucket === "pass").map((c) => c.name));
  assert.deepEqual(vm.restoSaltados.map((c) => c.name), raw.checks.filter((c) => c.bucket === "skipping").map((c) => c.name));

  const App = loadEntregaView(async () => null);
  const cerrado = App.entregaSteps.checks.render({ checks: raw }).body;
  // details/summary: el summary recibe el foco y se abre con Intro o Espacio, sin JavaScript
  assert.match(cerrado, /<details class="chk-rest">\s*<summary>19 pasan · 6 saltados<\/summary>/);
  assert.doesNotMatch(cerrado, /<details class="chk-rest" open/);
  for (const c of raw.checks.filter((x) => x.bucket === "pass" || x.bucket === "skipping")) {
    assert.ok(cerrado.includes(`>${c.name}<`), `enseña el nombre ${c.name}`);
  }
  // el rojo no se repite en la lista de los que pasan
  assert.equal(cerrado.split(">ci-build-fail<").length - 1, 1);
  // abierto sigue abierto al repintar (cada 60 s o con «Volver a mirar»)
  const abierto = App.entregaSteps.checks.render({ checks: raw, checksRestOpen: true }).body;
  assert.match(abierto, /<details class="chk-rest" open>/);
  // sin nada que contar no hay línea
  const sin = App.entregaSteps.checks.render({ checks: fx("checks-sin-checks") }).body;
  assert.doesNotMatch(sin, /chk-rest/);
});

test("E4: sin fecha legible el informe lo dice y no enseña una cifra de ficheros cambiados que no se midió", () => {
  const raw = Object.assign({}, fxGz("sonar-1615"), {
    analysisDateIso: "", rawDateText: "ayer", ficherosCambiadosTrasFecha: 0, filasEnFicherosCambiados: 0, pareceViejo: false,
  });
  const vm = E.buildSonarViewModel(raw);
  assert.equal(vm.loaded, true);
  assert.equal(vm.fechaLegible, false);
  assert.match(vm.resumen, /sin fecha legible/);
  assert.doesNotMatch(vm.resumen, /\d/, "ninguna cifra");
  assert.equal(vm.ficherosCambiados, null);
  // y si además parece viejo, el aviso sigue sin inventar la cifra
  const viejo = E.buildSonarViewModel(Object.assign({}, raw, { pareceViejo: true, avisoViejo: "el informe parece viejo: haz push" }));
  assert.match(viejo.aviso, /sin fecha legible/);
  assert.match(viejo.aviso, /viejo/i);
  assert.doesNotMatch(viejo.aviso, /\d/, "ninguna cifra");
  // con fecha, la frase de siempre
  const con = E.buildSonarViewModel(fxGz("sonar-1615"));
  assert.equal(con.fechaLegible, true);
  assert.match(con.resumen, /^El análisis es del 20\/11\/2026 y \d+ ficheros han cambiado después\.$/);
});

// ------------------------------------------------------------------ Ronda 5: C1 (tras el push) y C6 (cambio de rama)

// Un servidor de mentira que responde por el principio de la ruta; cada valor puede ser una función.
const enrutar = (tabla) => async (url) => {
  const ruta = Object.keys(tabla).find((p) => url.startsWith(p));
  if (!ruta) throw new Error(`sin respuesta para ${url}`);
  const r = typeof tabla[ruta] === "function" ? tabla[ruta](url) : tabla[ruta];
  if (r instanceof Error) throw r;
  return r;
};
const reposCon = (rama, id = "demo") => ({ repos: [{ id, branch: rama, path: `/x/${id}`, jdk: 21 }] });
const envioSinMal = (rama, head) => Object.assign(envioDe(rama, head), { pr1Mal: [] });

test("C1: tras el push la vista se queda en su paso y lleva el foco al paso 3; solo al crear la PR pasa a PR y checks", () => {
  const ok = (k) => E.actionOutcome(k, { hecho: true, salida: "https://example.invalid/pr/88" });
  assert.deepEqual(E.pasoTrasAccion("push", ok("push"), fx("checks-sin-pr")), { paso: "prepush", foco: "pr" });
  assert.deepEqual(E.pasoTrasAccion("push", ok("push"), null), { paso: "prepush", foco: "pr" }, "sin saber si hay PR (gh caído): se queda");
  assert.deepEqual(E.pasoTrasAccion("push", ok("push"), Object.assign({}, fx("checks-sin-pr"), { ghAvailable: false })), { paso: "prepush", foco: "pr" });
  assert.deepEqual(E.pasoTrasAccion("crear", ok("crear"), null), { paso: "checks", foco: "" });
  assert.deepEqual(E.pasoTrasAccion("commit", ok("commit"), null), { paso: "prepush", foco: "" });
  const mal = E.actionOutcome("push", { hecho: false, motivo: "hash", salida: "" });
  assert.deepEqual(E.pasoTrasAccion("push", mal, fx("checks-verde")), { paso: "prepush", foco: "" }, "un push que falla no mueve nada");
  const malCrear = E.actionOutcome("crear", { hecho: false, motivo: "fallo_gh", salida: "boom" });
  assert.deepEqual(E.pasoTrasAccion("crear", malCrear, null), { paso: "prepush", foco: "" });
});

test("C1: si la rama ya tiene una PR abierta, tras el push pasa a PR y checks al momento", () => {
  const ok = E.actionOutcome("push", { hecho: true, salida: "" }, { remote: "origin" });
  assert.deepEqual(E.pasoTrasAccion("push", ok, fx("checks-verde")), { paso: "checks", foco: "" });
  const yaHay = E.actionOutcome("crear", { hecho: false, motivo: "pr_existe", salida: "Ya existe una PR abierta (#44): https://example.invalid/pr/44" });
  assert.deepEqual(E.pasoTrasAccion("crear", yaHay, null), { paso: "checks", foco: "" }, "«ya tiene una PR» también lleva a verla");
});

async function empujarDesdeLaVista(rama, tabla) {
  const App = loadEntregaView(enrutar(Object.assign({
    "/api/repos": reposCon(rama),
    "/api/pr/envio": envioSinMal(rama, "a".repeat(40)),
    "/api/pr/prepush": fx("prepush-tras-commit"),
  }, tabla)));
  const rd = App.entregaData("demo");
  await App.refreshEnvio("demo");
  const vm = E.buildEnvioViewModel(rd.envio, { sentHash: rd.sentHash });
  assert.equal(vm.canPush, true, "el JSON de prueba deja empujar");
  return { App, rd, vm };
}

test("C1: la vista, tras un push bueno sin PR, no cambia de paso y pide el foco del paso 3", async () => {
  const { App, rd, vm } = await empujarDesdeLaVista("feat/web", {
    "/api/pr/push": fx("push-ok"),
    "/api/pr/checks": fx("checks-sin-pr"),
  });
  await App.entregaAcciones.push(rd, vm, false);
  assert.equal(rd.msg.push.ok, true);
  assert.equal(App.state.entrega.step, "prepush");
  assert.equal(rd.focoPaso3, true, "el siguiente repintado deja el foco en «3 · PR en borrador»");
});

test("C1: la vista, tras un push bueno con la PR ya abierta, pasa a PR y checks", async () => {
  const { App, rd, vm } = await empujarDesdeLaVista("feat/web", {
    "/api/pr/push": fx("push-ok"),
    "/api/pr/checks": fx("checks-verde"),
  });
  await App.entregaAcciones.push(rd, vm, false);
  assert.equal(App.state.entrega.step, "checks");
  assert.equal(rd.focoPaso3, false);
});

test("C1: un push que falla no mueve la vista; crear la PR (o que ya exista) la lleva a PR y checks", async () => {
  const fallo = await empujarDesdeLaVista("feat/web", { "/api/pr/push": fx("push-hash"), "/api/pr/checks": fx("checks-verde") });
  await fallo.App.entregaAcciones.push(fallo.rd, fallo.vm, false);
  assert.equal(fallo.App.state.entrega.step, "prepush");
  assert.notEqual(fallo.rd.focoPaso3, true);

  const crea = await empujarDesdeLaVista("feat/web", { "/api/pr/crear": fx("crear-ok"), "/api/pr/checks": fx("checks-verde") });
  await crea.App.entregaAcciones.crear(crea.rd, crea.vm);
  assert.equal(crea.App.state.entrega.step, "checks");

  const existe = await empujarDesdeLaVista("feat/web", { "/api/pr/crear": fx("crear-pr-existe"), "/api/pr/checks": fx("checks-verde") });
  await existe.App.entregaAcciones.crear(existe.rd, existe.vm);
  assert.equal(existe.App.state.entrega.step, "checks");
});

test("C1: si el usuario ya se fue a otro paso mientras el push iba, no se le arrastra de vuelta", async () => {
  const { App, rd, vm } = await empujarDesdeLaVista("feat/web", { "/api/pr/push": fx("push-ok"), "/api/pr/checks": fx("checks-sin-pr") });
  App.state.entrega.step = "sonar";
  await App.entregaAcciones.push(rd, vm, false);
  assert.equal(App.state.entrega.step, "sonar");
  assert.notEqual(rd.focoPaso3, true);
});

test("C6: la rama cambiada, sin dato, o vacía: solo cuenta como cambio si había una y ahora hay otra", () => {
  const rd = { msg: {}, draft: { files: {} } };
  assert.equal(E.observarRama(rd, "demo", "feat/web"), false, "la primera vez solo se apunta");
  assert.equal(E.observarRama(rd, "demo", "feat/web"), false);
  assert.equal(E.observarRama(rd, "demo", ""), false, "git no la dio: no se sabe, no se olvida nada");
  assert.equal(E.observarRama(rd, "demo", "feat/web"), false, "y la rama apuntada sigue siendo la de antes");
  assert.equal(E.observarRama(rd, "demo", "feat/dos"), true);
  assert.equal(E.observarRama(rd, "otro", "feat/dos"), true, "el mismo nombre en otro repo también es otro sitio");
});

test("C6: olvidar lo hecho vacía resultados, hash enviado, borrador, checks y lo leído de la rama anterior", () => {
  const rd = {
    msg: { push: { ok: true } }, sentHash: "a".repeat(40), confirmando: true, checks: fx("checks-verde"), checksError: "x",
    envio: fx("envio-sucio"), envioError: "y", draft: { message: "m", files: { "a.java": true }, remote: "origin", titulo: "t", cuerpo: "c" },
  };
  E.olvidarResultados(rd);
  assert.deepEqual(rd.msg, {});
  assert.equal(rd.sentHash, "");
  assert.equal(rd.confirmando, false);
  assert.equal(rd.checks, null);
  assert.equal(rd.envio, null);
  assert.equal(rd.draft.titulo, null);
  assert.equal(rd.draft.cuerpo, null);
  assert.equal(rd.draft.remote, "");
  assert.equal(E.AVISO_RAMA, "Has cambiado de rama: vuelve a comprobar.");
});

async function conResultadosEnFeatWeb(rama) {
  const App = loadEntregaView(enrutar({
    "/api/repos": () => reposCon(rama.actual),
    "/api/pr/envio": () => envioDe(rama.actual, "a".repeat(40)),
    "/api/pr/prepush": () => fx("prepush-mal"),
    "/api/pr/checks": () => fx("checks-verde"),
  }));
  const rd = App.entregaData("demo");
  await App.refreshRepos();
  await App.refreshEnvio("demo");
  await App.refreshPrepush("demo");
  rd.msg.push = E.actionOutcome("push", { hecho: true, salida: "" }, { remote: "origin" });
  rd.sentHash = "a".repeat(40);
  rd.checks = fx("checks-verde");
  return { App, rd };
}

test("C6: al volver el foco a la ventana con otra rama: se olvidan los resultados, lo dice y la barra de abajo cambia", async () => {
  const rama = { actual: "feat/web" };
  const { App, rd } = await conResultadosEnFeatWeb(rama);
  assert.equal(App.state.repos[0].branch, "feat/web");
  rama.actual = "feat/dos"; // git checkout desde la terminal
  App.repintados.length = 0;
  const res = await App.onFocusBack();
  assert.equal(res.cambio, true);
  assert.deepEqual(rd.msg, {});
  assert.equal(rd.sentHash, "");
  assert.equal(rd.checks, null);
  assert.equal(rd.envio, null, "lo leído de la rama vieja no se enseña");
  assert.equal(App.state.prepushByRepo.demo, undefined, "tampoco el resultado de «Antes del push»");
  assert.equal(rd.avisoRama, "Has cambiado de rama: vuelve a comprobar.");
  assert.equal(App.state.repos[0].branch, "feat/dos", "de aquí lee la barra de abajo");
  assert.ok(App.repintados.includes("barra"), "la barra de abajo se repinta");
  assert.ok(App.repintados.includes("chat"), "y el chat, por si traía una tarjeta de la rama vieja");
});

test("C6: con la misma rama no se olvida nada ni se avisa", async () => {
  const rama = { actual: "feat/web" };
  const { App, rd } = await conResultadosEnFeatWeb(rama);
  const res = await App.onFocusBack();
  assert.equal(res.cambio, false);
  assert.equal(rd.msg.push.texto, "Enviado a origin.");
  assert.equal(rd.sentHash, "a".repeat(40));
  assert.ok(App.state.prepushByRepo.demo);
  assert.ok(!rd.avisoRama);
});

test("C6: al entrar en un paso de Entrega se relee la rama; si cambió, no carga el paso solo: avisa", async () => {
  const rama = { actual: "feat/web" };
  const { App, rd } = await conResultadosEnFeatWeb(rama);
  let cargasDeChecks = 0;
  const llamadas = [];
  const respuesta = App.responder;
  App.responder = async (url) => { llamadas.push(url); if (url.startsWith("/api/pr/checks")) cargasDeChecks++; return respuesta(url); };
  rama.actual = "feat/dos";
  await App.openEntregaStep("checks");
  assert.equal(App.state.entrega.step, "checks");
  assert.ok(llamadas.some((u) => u.startsWith("/api/repos")), "primero se lee la rama");
  assert.equal(cargasDeChecks, 0, "con la rama cambiada el paso espera a «Volver a comprobar»");
  assert.equal(rd.avisoRama, "Has cambiado de rama: vuelve a comprobar.");
  assert.equal(rd.checks, null);
  // sin cambio, el paso se carga como siempre
  await App.openEntregaStep("checks");
  assert.equal(cargasDeChecks, 1);
});

test("C6: «Volver a comprobar» deja de decir que hay que comprobar", async () => {
  const rama = { actual: "feat/web" };
  const { App, rd } = await conResultadosEnFeatWeb(rama);
  rama.actual = "feat/dos";
  await App.onFocusBack();
  assert.ok(rd.avisoRama);
  await Promise.all([App.refreshPrepush("demo"), App.refreshEnvio("demo")]);
  assert.ok(!rd.avisoRama);
  assert.equal(rd.envio.branch, "feat/dos");
});

test("C6: un fallo al leer las ramas no olvida nada", async () => {
  const rama = { actual: "feat/web" };
  const { App, rd } = await conResultadosEnFeatWeb(rama);
  const respuesta = App.responder;
  App.responder = async (url) => { if (url.startsWith("/api/repos")) throw new Error("caído"); return respuesta(url); };
  const res = await App.onFocusBack();
  assert.equal(res.cambio, false);
  assert.equal(rd.msg.push.texto, "Enviado a origin.");
});

test("C6 y R5-11: volver a «Antes del push» carga lo que falte y vuelve a leer lo que sale, salvo con el aviso de rama cambiada", async () => {
  const llamadas = [];
  const App = loadEntregaView(enrutar({
    "/api/repos": reposCon("feat/web"),
    "/api/pr/envio": () => { llamadas.push("envio"); return envioDe("feat/web", "a".repeat(40)); },
    "/api/pr/prepush": () => { llamadas.push("prepush"); return fx("prepush-mal"); },
  }));
  const rd = App.entregaData("demo");
  await App.entregaSteps.prepush.onOpen(rd);
  assert.deepEqual(llamadas.sort(), ["envio", "prepush"], "sin nada cargado, lo carga");
  llamadas.length = 0;
  await App.entregaSteps.prepush.onOpen(rd);
  assert.deepEqual(llamadas, ["envio"], "con todo cargado solo vuelve a leer lo que sale (un commit de fuera no avisa)");
  llamadas.length = 0;
  rd.avisoRama = E.AVISO_RAMA;
  rd.envio = null;
  await App.entregaSteps.prepush.onOpen(rd);
  assert.deepEqual(llamadas, [], "con el aviso de rama cambiada espera al usuario");
});

// ------------------------------------------------------------------ Ronda 6: R5-11 (un commit nuevo tras el push)

// Una rama ya enviada desde la ventana: lo que el servidor dice que sale cambia cuando alguien hace un commit en la terminal.
const A40 = "a".repeat(40);
const B40 = "b".repeat(40);
const envioDeRama = (head, commits) =>
  Object.assign(envioDe("feat/web", head), { pr1Mal: [], files: [], commitsModo: "remoto", commitsFrente: "origin/feat/web", commits });

async function ramaYaEnviada() {
  const servidor = { envio: envioDeRama(A40, []), lecturasDeEnvio: 0 };
  const App = loadEntregaView(enrutar({
    "/api/repos": reposCon("feat/web"),
    "/api/pr/envio": () => { servidor.lecturasDeEnvio++; return servidor.envio; },
    "/api/pr/prepush": fx("prepush-tras-commit"),
    "/api/pr/checks": fx("checks-sin-pr"),
    "/api/pr/commit": fx("commit-ok"),
  }));
  const rd = App.entregaData("demo");
  await Promise.all([App.refreshPrepush("demo"), App.refreshEnvio("demo")]);
  rd.sentHash = A40;
  servidor.lecturasDeEnvio = 0;
  const paso2 = () => App.entregaSteps.prepush.render(rd).body;
  assert.match(paso2(), /Enviado ✓ aaaaaaa/, "de partida: enviado");
  return { App, rd, servidor, paso2 };
}
const commitDeLaTerminal = (servidor) => { servidor.envio = envioDeRama(B40, ["bbbbbbb feat: ajuste desde la terminal"]); };

test("R5-11: al volver el foco, un commit nuevo hecho en la terminal sobre una rama ya enviada sale en el paso 2, sin «Volver a comprobar»", async () => {
  const { App, rd, servidor, paso2 } = await ramaYaEnviada();
  commitDeLaTerminal(servidor);
  const res = await App.onFocusBack();
  assert.equal(res.cambio, false, "es la misma rama");
  assert.equal(rd.envio.headSha, B40, "se ha vuelto a leer lo que sale");
  assert.equal(rd.sentHash, A40, "el hash enviado sigue siendo el que se envió");
  assert.doesNotMatch(paso2(), /Enviado ✓/, "la HEAD ya no es el hash enviado");
  assert.match(paso2(), /1 commit que sale/);
  assert.match(paso2(), /bbbbbbb<\/span> feat: ajuste desde la terminal/);
  assert.match(paso2(), /id="pushBtn" type="button" >Push a origin/, "y el push vuelve a estar encendido");
});

test("R5-11: al entrar en «Antes del push» desde otro paso se vuelve a leer lo que sale, aunque ya hubiera datos", async () => {
  const { App, rd, servidor, paso2 } = await ramaYaEnviada();
  App.state.entrega.step = "checks";
  commitDeLaTerminal(servidor);
  await App.openEntregaStep("prepush");
  assert.equal(servidor.lecturasDeEnvio, 1, "una sola lectura de lo que sale");
  assert.equal(rd.envio.headSha, B40);
  assert.match(paso2(), /1 commit que sale/);
});

test("R5-11: tras un commit de la ventana el paso 2 cuenta el commit nuevo sobre la rama ya enviada", async () => {
  const { App, rd, servidor, paso2 } = await ramaYaEnviada();
  const envio = E.buildEnvioViewModel(Object.assign({}, rd.envio, { files: ["README.md"] }), { sentHash: rd.sentHash });
  rd.draft.files = { "README.md": true };
  rd.draft.message = "feat: ajuste";
  commitDeLaTerminal(servidor);
  await App.entregaAcciones.commit(rd, envio);
  assert.equal(rd.msg.commit.ok, true);
  assert.equal(rd.envio.headSha, B40);
  assert.doesNotMatch(paso2(), /Enviado ✓/);
  assert.match(paso2(), /1 commit que sale/);
});

test("R5-11: al volver el foco sin nada nuevo no se repinta la tarjeta (no se pierde el cursor del mensaje del commit); con un commit nuevo, sí", async () => {
  const { App, servidor } = await ramaYaEnviada();
  const repintado = App.renderEntrega;
  let repintados = 0;
  App.renderEntrega = () => { repintados++; };
  try {
    await App.onFocusBack();
    assert.equal(servidor.lecturasDeEnvio, 1, "se ha mirado");
    assert.equal(repintados, 0, "pero no ha cambiado nada: no se toca lo que el usuario ve");
    commitDeLaTerminal(servidor);
    await App.onFocusBack();
    assert.equal(repintados, 1, "con un commit nuevo, la tarjeta se repinta");
  } finally {
    App.renderEntrega = repintado;
  }
});

test("R5-11: con la misma HEAD el foco no cambia nada; con el paso oculto o una acción en curso, ni se lee", async () => {
  const { App, rd, servidor, paso2 } = await ramaYaEnviada();
  await App.onFocusBack();
  assert.equal(servidor.lecturasDeEnvio, 1, "se mira, y sigue enviado");
  assert.match(paso2(), /Enviado ✓ aaaaaaa/);
  servidor.lecturasDeEnvio = 0;
  App.state.entrega.step = "sonar";
  await App.onFocusBack();
  assert.equal(servidor.lecturasDeEnvio, 0, "con otro paso a la vista no se lee: se leerá al entrar");
  App.state.entrega.step = "prepush";
  App.state.rightView = "code";
  await App.onFocusBack();
  assert.equal(servidor.lecturasDeEnvio, 0, "con la vista Entrega cerrada, tampoco");
  App.state.rightView = "entrega";
  rd.busy = "push";
  await App.onFocusBack();
  assert.equal(servidor.lecturasDeEnvio, 0, "con un push en marcha no se pisa lo que se está leyendo");
});

// ------------------------------------------------------------------ Ronda 6: R5-14 («Crear PR en borrador» sin push)

test("R5-14: el modelo apaga «Crear PR» con commits sin enviar o sin la rama en el remoto, y lo dice; con todo enviado la deja", () => {
  const vm = (raw, sentHash = "") => E.buildEnvioViewModel(raw, { sentHash });
  const enviada = vm(fx("envio-tras-push"), fx("envio-tras-push").headSha);
  assert.equal(enviada.canCrear, true, "en el remoto y sin nada por enviar");
  assert.equal(enviada.bloqueoCrear, "");

  const sinSubir = vm(Object.assign({}, fx("envio-tras-push"), { commits: ["7ee864a feat: ajustes"] }));
  assert.equal(sinSubir.canCrear, false, "la rama está en el remoto pero hay commits que no han salido");
  assert.match(sinSubir.bloqueoCrear, /commits sin enviar.*haz push primero/);

  for (const raw of [fx("envio-tras-commit"), fx("envio-sucio"), Object.assign({}, fx("envio-tras-push"), { commitsModo: "base", commitsFrente: "origin/main" })]) {
    const v = vm(raw);
    assert.equal(v.canCrear, false, `${raw.commitsModo}: la rama no está en el remoto`);
    assert.match(v.bloqueoCrear, /no está en el remoto.*haz push primero/);
  }
  const sinRef = vm(Object.assign({}, fx("envio-tras-push"), { commitsModo: "", commitsFrente: "", remotes: [] }));
  assert.equal(sinRef.canCrear, false);
  assert.match(sinRef.bloqueoCrear, /haz push primero/);
  assert.equal(vm(null).canCrear, false, "sin datos no se enciende");
});

test("R5-14: en la tarjeta, «Crear PR en borrador» está apagado y dice «haz push primero» hasta que no quede nada por enviar", async () => {
  const { App, rd, servidor, paso2 } = await ramaYaEnviada();
  assert.match(paso2(), /id="crearBtn" type="button" >Crear PR en borrador/, "rama enviada y sin nada que salga: encendido");
  assert.doesNotMatch(paso2(), /haz push primero/);

  commitDeLaTerminal(servidor);
  await App.onFocusBack();
  assert.match(paso2(), /id="crearBtn" type="button" title="[^"]*haz push primero[^"]*" disabled>Crear PR en borrador/, "con un commit sin enviar: apagado");
  assert.match(paso2(), /<div class="env-dim" id="crearBloqueo">[^<]*haz push primero/, "y la frase se ve");

  // el push desde la ventana: el servidor ya no tiene nada que salir y la rama sigue en el remoto
  servidor.envio = envioDeRama(B40, []);
  await App.refreshEnvio("demo");
  assert.match(paso2(), /id="crearBtn" type="button" >Crear PR en borrador/, "tras el push, encendido");
  assert.doesNotMatch(paso2(), /haz push primero/);
});

test("R5-14: con la rama aún sin subir al remoto, «Crear PR en borrador» está apagado desde el principio", async () => {
  const App = loadEntregaView(enrutar({
    "/api/repos": reposCon("feat/web"),
    "/api/pr/envio": envioSinMal("feat/web", A40),
    "/api/pr/prepush": fx("prepush-tras-commit"),
  }));
  const rd = App.entregaData("demo");
  await Promise.all([App.refreshPrepush("demo"), App.refreshEnvio("demo")]);
  const cuerpo = App.entregaSteps.prepush.render(rd).body;
  assert.match(cuerpo, /id="crearBtn"[^>]*disabled>Crear PR en borrador/);
  assert.match(cuerpo, /no está en el remoto.*haz push primero/);
});

// ------------------------------------------------------------------ Ronda 6: R5-6 (HEAD suelta: sin rama no hay push)

const FRASE_SIN_RAMA = "HEAD suelto (detached): no hay ninguna rama que subir. Crea o elige una rama (git switch -c <nombre>) y vuelve a hacer push.";
// lo que da GET /api/pr/envio con la HEAD suelta (api.md, R5-6): la rama sale como «detached@<hash>»
const envioSuelto = () => Object.assign(envioSinMal("detached@a1b2c3d", A40), { ramaSuelta: true, ramaSueltaMotivo: FRASE_SIN_RAMA });

test("R5-6: con la HEAD suelta el modelo no deja enviar y dice la frase del servidor, aunque haya remoto y commits", () => {
  const vm = E.buildEnvioViewModel(envioSuelto(), { sentHash: "" });
  assert.equal(vm.remotes.length > 0 && vm.commits.length > 0, true, "de partida, lo demás permitiría enviar");
  assert.equal(vm.canPush, false);
  assert.equal(vm.bloqueoPush, FRASE_SIN_RAMA);
  assert.equal(E.canPushWith(vm, "origin"), false);
  const conRama = E.buildEnvioViewModel(Object.assign(envioSuelto(), { ramaSuelta: false, ramaSueltaMotivo: "" }), { sentHash: "" });
  assert.equal(conRama.canPush, true, "con rama, el push sigue como antes");
});

test("R5-6: en el paso 2 el botón de push sale apagado y debajo la frase del servidor", async () => {
  const App = loadEntregaView(enrutar({
    "/api/repos": reposCon("detached@a1b2c3d"),
    "/api/pr/envio": envioSuelto(),
    "/api/pr/prepush": fx("prepush-tras-commit"),
  }));
  const rd = App.entregaData("demo");
  await Promise.all([App.refreshPrepush("demo"), App.refreshEnvio("demo")]);
  const cuerpo = App.entregaSteps.prepush.render(rd).body;
  assert.match(cuerpo, /id="pushBtn" type="button" disabled>Push a origin/);
  assert.ok(cuerpo.includes(`<div class="env-dim">${FRASE_SIN_RAMA.replace(/</g, "&lt;").replace(/>/g, "&gt;")}</div>`), "la frase, escapada, bajo el botón");
});

test("R5-6: si la HEAD se suelta entre mirar y enviar, el motivo «sin_rama» sale con su frase", () => {
  const out = E.actionOutcome("push", { hecho: false, motivo: "sin_rama", salida: FRASE_SIN_RAMA }, { remote: "origin" });
  assert.equal(out.ok, false);
  assert.match(out.texto, /HEAD suelto|sin rama|no hay (ninguna )?rama/i);
  assert.notEqual(out.texto, E.motivoFrase("algo_nuevo"), "no es la frase de un motivo desconocido");
});

// ------------------------------------------------------------------ Ronda 7: R6-2 (HEAD suelta: «Crear PR en borrador» dice «sin rama»)

test("R6-2: con la HEAD suelta, «Crear PR en borrador» dice la frase de sin rama y no «haz push primero»", () => {
  const vm = E.buildEnvioViewModel(envioSuelto(), { sentHash: "" });
  assert.equal(vm.canCrear, false);
  assert.equal(vm.bloqueoCrear, FRASE_SIN_RAMA, "la misma frase que el push");
  assert.equal(vm.bloqueoCrear, vm.bloqueoPush);
  assert.doesNotMatch(vm.bloqueoCrear, /haz push primero/);
  const conRama = E.buildEnvioViewModel(Object.assign(envioSuelto(), { ramaSuelta: false, ramaSueltaMotivo: "" }), { sentHash: "" });
  assert.match(conRama.bloqueoCrear, /haz push primero/, "con rama, el bloqueo de crear sigue como antes");
});

test("R6-2: sin la frase del servidor, la HEAD suelta usa la frase de sin_rama de la ventana", () => {
  const vm = E.buildEnvioViewModel(Object.assign(envioSuelto(), { ramaSueltaMotivo: "" }), { sentHash: "" });
  assert.equal(vm.bloqueoCrear, E.motivoFrase("sin_rama"));
});

test("R6-2: en el paso 2, el botón de crear sale apagado y debajo la frase de sin rama", async () => {
  const App = loadEntregaView(enrutar({
    "/api/repos": reposCon("detached@a1b2c3d"),
    "/api/pr/envio": envioSuelto(),
    "/api/pr/prepush": fx("prepush-tras-commit"),
  }));
  const rd = App.entregaData("demo");
  await Promise.all([App.refreshPrepush("demo"), App.refreshEnvio("demo")]);
  const cuerpo = App.entregaSteps.prepush.render(rd).body;
  assert.match(cuerpo, /id="crearBtn"[^>]*disabled>Crear PR en borrador/);
  assert.ok(cuerpo.includes(`<div class="env-dim" id="crearBloqueo">${FRASE_SIN_RAMA.replace(/</g, "&lt;").replace(/>/g, "&gt;")}</div>`), "la frase de sin rama, escapada");
  assert.doesNotMatch(cuerpo, /id="crearBloqueo">[^<]*haz push primero/);
});
