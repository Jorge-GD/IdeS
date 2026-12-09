"use strict";

// A1c en la ventana: el campo «Test que decide», la tarjeta del resultado y sus botones.
// La vista no decide nada: pinta lo que devuelve el nucleo (POST /api/agent/ask y GET /api/agent/runs/{id}/output).
// Primero la parte pura (arreglo-core.js); al final, la vista real (arreglo.js) con un App falso.

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const core = require("../../src/ide/web/core.js");
const A = require("../../src/ide/web/arreglo-core.js");

const esc = core.escapeHtml;

// ------------------------------------------------------------------ el campo «Test que decide»

test("especificacionDe: del nombre del veredicto sale «Clase#método», sin paquete", () => {
  assert.equal(A.especificacionDe("com.acme.InvoiceRetryTest.retriesUntilMaxAttempts", ""), "InvoiceRetryTest#retriesUntilMaxAttempts");
  assert.equal(A.especificacionDe("com.acme.BarTest.m()", ""), "BarTest#m");
  assert.equal(A.especificacionDe("BarTest#m", ""), "BarTest#m");
  assert.equal(A.especificacionDe("com.acme.Outer$Inner.m", ""), "Outer$Inner#m");
  assert.equal(A.especificacionDe("BarTest", ""), "BarTest");
});

test("especificacionDe: un nombre que el servidor no aceptaria cae a la clase, o a nada", () => {
  assert.equal(A.especificacionDe("com.acme.BarTest.[1] a, b", ""), "BarTest", "parametrizado: la clase");
  assert.equal(A.especificacionDe("com.acme.BarTest.hace algo raro", ""), "BarTest", "con espacios: la clase");
  assert.equal(A.especificacionDe("hace algo raro", "src/test/java/BarTest.java"), "BarTest", "sin clase: la del fichero");
  assert.equal(A.especificacionDe("hace algo raro", ""), "");
  assert.equal(A.especificacionDe("", ""), "");
  assert.equal(A.especificacionDe(null, null), "");
  assert.equal(A.especificacionDe("a;rm -rf x.B.m", ""), "", "nada de shell: o es un nombre de clase o no se propone");
});

test("proponerTests: los rojos de Problemas, sin repetir y en su orden", () => {
  const props = A.proponerTests([
    { test: "com.acme.BarTest.b", message: "x", file: "src/test/java/com/acme/BarTest.java", line: 9 },
    { test: "com.acme.BarTest.a", message: "y", file: "src/test/java/com/acme/BarTest.java", line: 4 },
    { test: "com.acme.BarTest.b", message: "otra vez", file: "src/test/java/com/acme/BarTest.java", line: 9 },
    null,
    { test: "", message: "", file: "", line: 0 },
  ]);
  assert.deepEqual(props.map((p) => p.spec), ["BarTest#b", "BarTest#a"]);
  assert.equal(props[0].test, "com.acme.BarTest.b");
  assert.deepEqual(A.proponerTests(undefined), []);
  assert.deepEqual(A.proponerTests([]), []);
});

test("opcionesHtml: el datalist pinta los nombres escapados", () => {
  const html = A.opcionesHtml([{ spec: "BarTest#m", test: "com.acme.BarTest.m" }, { spec: "X", test: "<img src=x onerror=alert(1)>" }], esc);
  assert.match(html, /<option value="BarTest#m" label="com\.acme\.BarTest\.m">/);
  assert.doesNotMatch(html, /<img/);
  assert.match(html, /&lt;img/);
});

// ------------------------------------------------------------------ el boton de enviar

test("botonEnvio: con Escritura y sin test, «Lanzar sin test» y el aviso en la misma pantalla (no corta el paso)", () => {
  const b = A.botonEnvio({ write: true, test: "", activo: false });
  assert.equal(b.etiqueta, "Lanzar sin test");
  assert.equal(b.disabled, false, "no corta el paso: se puede lanzar");
  assert.equal(b.avisoSinTest, true);
  assert.equal(A.AVISO_SIN_TEST, "Sin test que decida. Medido: con test, 45 de 45; sin él, 35 de 45");
  assert.equal(A.botonEnvio({ write: true, test: "   ", activo: false }).etiqueta, "Lanzar sin test", "un campo en blanco es sin test");
});

test("botonEnvio: con test, o sin Escritura, es «Enviar» y no avisa", () => {
  const con = A.botonEnvio({ write: true, test: "BarTest#m", activo: false });
  assert.equal(con.etiqueta, "Enviar");
  assert.equal(con.avisoSinTest, false);
  const lectura = A.botonEnvio({ write: false, test: "", activo: false });
  assert.equal(lectura.etiqueta, "Enviar", "en lectura el test no pinta nada");
  assert.equal(lectura.avisoSinTest, false);
  assert.equal(lectura.mostrarCampo, false);
  assert.equal(con.mostrarCampo, true);
});

test("W1: con una tarea en marcha el boton esta apagado y lo dice", () => {
  const b = A.botonEnvio({ write: true, test: "BarTest#m", activo: true });
  assert.equal(b.disabled, true);
  assert.equal(b.etiqueta, "Trabajando…");
  assert.match(b.title, /tarea en marcha/);
  assert.equal(A.botonEnvio({ write: true, test: "", activo: true }).avisoSinTest, false, "con el agente trabajando no se avisa de nada");
});

test("W1 (X5): con una tarea de escritura de la orden u otra ventana el boton esta apagado y lo dice", () => {
  const b = A.botonEnvio({ write: true, test: "BarTest#m", activo: false, escritura: true });
  assert.equal(b.disabled, true);
  assert.equal(b.etiqueta, "Tarea en curso");
  assert.match(b.title, /tarea de escritura en curso/);
  assert.match(b.title, /la orden u otra ventana/);
  assert.equal(A.botonEnvio({ write: true, test: "", activo: false, escritura: true }).avisoSinTest, false, "no avisa de nada: no se puede lanzar");
  assert.equal(A.botonEnvio({ write: false, test: "", activo: false, escritura: true }).disabled, true, "tambien en lectura: es una tarea en el repo");
  assert.equal(A.botonEnvio({ write: true, test: "", activo: true, escritura: true }).etiqueta, "Trabajando…", "la tarea propia manda");
  assert.equal(A.botonEnvio({ write: true, test: "BarTest#m", activo: false, escritura: false }).disabled, false);
});

// ------------------------------------------------------------------ R5-12: la caja de la tarea no encoge

test("R5-12: los botones de la caja de la tarea viven en una columna de ancho fijo: «Enviar», «Lanzar sin test» y «Trabajando…» con «Cancelar» dejan la misma caja", () => {
  // La medida real (ancho y alto de #chatInput a 1366 y a 1440, en reposo, sin test y trabajando) se toma en el navegador; aquí se fija la regla.
  const web = path.join(__dirname, "../../src/ide/web");
  const html = fs.readFileSync(path.join(web, "index.html"), "utf8");
  const css = fs.readFileSync(path.join(web, "styles.css"), "utf8");
  assert.match(html, /<div class="chat-in-acts">\s*<button[^>]*id="cancelAskBtn"[^>]*>Cancelar<\/button>\s*<button[^>]*id="sendBtn"[^>]*>Enviar<\/button>\s*<\/div>/,
    "Cancelar y Enviar van juntos en la columna de botones, no sueltos al lado de la caja");
  const columna = /\.chat-in-acts\{([^}]*)\}/.exec(css);
  assert.ok(columna, "debe existir la regla .chat-in-acts");
  const ancho = Number((/(?:^|;)width:(\d+)px/.exec(columna[1]) || [])[1]);
  assert.ok(ancho >= 104, `la columna mide un ancho fijo en px y cabe «Lanzar sin test» (92 px de texto): ${ancho}`);
  assert.match(columna[1], new RegExp(`flex:0 0 ${ancho}px`), "ni crece ni encoge");
  assert.match(columna[1], /height:40px/, "el alto de la caja no cambia aunque salga «Cancelar»: los dos botones se reparten los 40 px");
  assert.match(columna[1], /flex-direction:column/);
  const boton = /\.send-btn\{([^}]*)\}/.exec(css);
  assert.ok(boton, "debe existir la regla .send-btn");
  assert.match(boton[1], /width:100%/, "cada boton llena la columna: su ancho no depende de su texto");
  assert.match(boton[1], /flex:1 1 0/, "y se reparte el alto");
  assert.doesNotMatch(boton[1], /flex-shrink/);
});

// ------------------------------------------------------------------ la tarjeta del resultado

const FALLO = { fichero: "src/test/java/BarTest.java", linea: 42, mensaje: "BarTest.m: expected <1> but was <2>" };
const snapDe = (resultado, extra) => Object.assign({
  status: "completed", done: true, resultado, test: "BarTest#m", orden: "mvn -Dtest=BarTest#m test", intento: 1,
  fallo: [], avisos: [], agenteLanzado: true,
}, extra || {});
const titulos = (vm) => vm.botones.map((b) => b.etiqueta);

test("tarjeta: PASA dice «pasa el test que decide», ofrece Ir a Antes del push y nunca dice hecho", () => {
  const vm = A.tarjeta(snapDe("PASA"));
  assert.equal(vm.tono, "st-ok");
  assert.match(vm.titulo, /pasa el test que decide/i);
  assert.match(vm.insignia, /intento 1/i);
  assert.ok(titulos(vm).includes("Ir a Antes del push"));
  assert.equal(vm.botones.find((b) => b.etiqueta === "Ir a Antes del push").id, "irAPrepush");
  assert.doesNotMatch(A.tarjetaHtml(vm, esc), /hecho/i);
});

test("tarjeta: NO_PASA trae el fallo, el intento, «Reintentar con el fallo» y «Descartar»", () => {
  const vm = A.tarjeta(snapDe("NO_PASA", { intento: 2, fallo: [FALLO] }));
  assert.equal(vm.tono, "st-err");
  assert.match(vm.titulo, /no pasa el test que decide/i);
  assert.match(vm.insignia, /intento 2/i);
  assert.deepEqual(titulos(vm), ["Reintentar con el fallo", "Descartar"]);
  assert.deepEqual(vm.fallos, [{ fichero: "src/test/java/BarTest.java", linea: 42, mensaje: FALLO.mensaje }]);
  assert.deepEqual(vm.avisos, []);
});

test("tarjeta: el tercer intento lleva el aviso que trae el servidor, tal cual", () => {
  const vm = A.tarjeta(snapDe("NO_PASA", { intento: 3, fallo: [FALLO], avisos: ["3 intentos: mejor replantear la tarea o el test"] }));
  assert.deepEqual(vm.avisos, ["3 intentos: mejor replantear la tarea o el test"]);
  assert.match(A.tarjetaHtml(vm, esc), /3 intentos: mejor replantear la tarea o el test/);
});

test("tarjeta: TEST_YA_PASA dice que el agente no se ha lanzado y ofrece «Lanzar igual»", () => {
  const vm = A.tarjeta(snapDe("TEST_YA_PASA", { agenteLanzado: false }));
  assert.match(vm.titulo, /el test ya pasaba/i);
  assert.match(vm.nota, /no se ha lanzado/i);
  assert.deepEqual(titulos(vm), ["Lanzar igual", "Cerrar"], "no hay nada que descartar: el agente no ha tocado nada");
  assert.equal(vm.botones[0].id, "lanzarIgual");
});

test("R5-13: si el agente no se lanzó, el botón que cierra dice «Cerrar» (en cualquier resultado); si se lanzó, «Descartar»", () => {
  for (const r of ["PASA", "NO_PASA", "TEST_TOCADO", "TEST_YA_PASA", "SIN_TEST", "ALGO_NUEVO"]) {
    const sin = A.tarjeta(snapDe(r, { agenteLanzado: false }));
    const con = A.tarjeta(snapDe(r, { agenteLanzado: true }));
    assert.ok(titulos(sin).includes("Cerrar") && !titulos(sin).includes("Descartar"), `${r} sin agente: ${titulos(sin)}`);
    assert.ok(titulos(con).includes("Descartar") && !titulos(con).includes("Cerrar"), `${r} con agente: ${titulos(con)}`);
  }
  assert.deepEqual(titulos(A.tarjeta(snapDe("NO_PASA", { intento: 2, fallo: [FALLO] }))), ["Reintentar con el fallo", "Descartar"], "«No pasa» sigue con Descartar");
  const html = A.tarjetaHtml(A.tarjeta(snapDe("TEST_YA_PASA", { agenteLanzado: false })), esc);
  assert.match(html, /<button class="btn-sm" type="button" data-arreglo="cerrar">Cerrar<\/button>/);
  assert.doesNotMatch(html, /Descartar/);
});

test("tarjeta: TEST_TOCADO dice que el test ha cambiado y no deja reintentar (el servidor solo reintenta tras NO_PASA)", () => {
  const vm = A.tarjeta(snapDe("TEST_TOCADO", { fallo: [{ fichero: "src/test/java/BarTest.java", linea: 1, mensaje: "el agente cambió el fichero del test" }] }));
  assert.equal(vm.tono, "st-warn");
  assert.match(vm.titulo, /el test ha cambiado/i);
  assert.deepEqual(titulos(vm), ["Descartar"]);
  assert.equal(vm.fallos[0].fichero, "src/test/java/BarTest.java");
});

test("tarjeta: SIN_TEST no pretende haber comprobado nada", () => {
  const vm = A.tarjeta(snapDe("SIN_TEST", { test: "", avisos: [A.AVISO_SIN_TEST] }));
  assert.match(vm.titulo, /sin test que decida/i);
  assert.match(vm.nota, /ningún test/i);
  assert.deepEqual(vm.avisos, [A.AVISO_SIN_TEST]);
  assert.ok(!titulos(vm).includes("Ir a Antes del push"), "sin test no hay un pasa que ofrecer");
});

test("tarjeta: sin resultado (agente fallido, cancelado o en marcha) no hay tarjeta", () => {
  assert.equal(A.tarjeta(snapDe(null)), null);
  assert.equal(A.tarjeta({ status: "failed", done: true }), null);
  assert.equal(A.tarjeta(null), null);
  assert.equal(A.tarjeta("x"), null);
});

test("tarjeta: un resultado que la ventana no conoce se enseña tal cual, sin botones que lancen nada", () => {
  const vm = A.tarjeta(snapDe("ALGO_NUEVO", { fallo: [FALLO] }));
  assert.match(vm.titulo, /ALGO_NUEVO/);
  assert.deepEqual(titulos(vm), ["Descartar"]);
});

test("tarjeta: ninguna lleva commit, push ni PR (solo reintentar, descartar, lanzar igual o ir a mirar) ni la palabra hecho", () => {
  const permitidos = new Set(["reintentar", "descartar", "cerrar", "lanzarIgual", "irAPrepush"]);
  for (const r of ["PASA", "NO_PASA", "TEST_TOCADO", "TEST_YA_PASA", "SIN_TEST", "ALGO_NUEVO"]) {
    const vm = A.tarjeta(snapDe(r, { fallo: [FALLO], intento: 3, avisos: ["3 intentos: mejor replantear la tarea o el test"] }));
    assert.doesNotMatch(A.tarjetaHtml(vm, esc), /hecho/i, r);
    for (const b of vm.botones) {
      assert.ok(permitidos.has(b.id), `${r}: ${b.id}`);
      assert.doesNotMatch(b.etiqueta.replace("Ir a Antes del push", ""), /commit|push|\bPR\b|enviar/i, `${r}: ${b.etiqueta}`);
    }
  }
});

test("T3: el fichero:línea del fallo es un enlace con fichero y línea para abrirlo", () => {
  const html = A.tarjetaHtml(A.tarjeta(snapDe("NO_PASA", { fallo: [FALLO] })), esc);
  assert.match(html, /<button class="ref" type="button" data-file="src\/test\/java\/BarTest\.java" data-line="42">src\/test\/java\/BarTest\.java:42<\/button>/);
});

test("T3: sin fichero o con «.» no hay enlace, y el mensaje sale igual", () => {
  for (const fichero of ["", ".", "  ", "./"]) {
    const vm = A.tarjeta(snapDe("NO_PASA", { fallo: [{ fichero, linea: 1, mensaje: "no corrió ningún test" }] }));
    assert.equal(vm.fallos[0].fichero, "", `«${fichero}» no es un fichero`);
    const html = A.tarjetaHtml(vm, esc);
    assert.doesNotMatch(html, /class="ref"/);
    assert.match(html, /no corrió ningún test/);
  }
});

test("W4: el nombre del test y los textos del fallo se pintan escapados", () => {
  const malo = "<img src=x onerror=alert(1)>";
  const vm = A.tarjeta(snapDe("NO_PASA", {
    test: malo,
    fallo: [{ fichero: `a"><script>x</script>.java`, linea: 3, mensaje: malo }],
    avisos: [malo],
  }));
  const html = A.tarjetaHtml(vm, esc);
  assert.doesNotMatch(html, /<img|<script/);
  assert.match(html, /&lt;img src=x onerror=alert\(1\)&gt;/);
});

test("tarjetaHtml: cada boton lleva su accion en data-arreglo y el primario va marcado", () => {
  const html = A.tarjetaHtml(A.tarjeta(snapDe("NO_PASA", { intento: 2, fallo: [FALLO] })), esc);
  assert.match(html, /<button class="btn-sm btn-p" type="button" data-arreglo="reintentar">Reintentar con el fallo<\/button>/);
  assert.match(html, /<button class="btn-sm" type="button" data-arreglo="descartar">Descartar<\/button>/);
});

// ------------------------------------------------------------------ W2: nada viejo parece de ahora

test("W2: la tarjeta solo vale en el repo y la rama en que salio", () => {
  const entrada = { repo: "demo", rama: "feat/a", snap: snapDe("PASA") };
  assert.equal(A.tarjetaVigente(entrada, "demo", "feat/a"), true);
  assert.equal(A.tarjetaVigente(entrada, "demo", "feat/b"), false, "otra rama");
  assert.equal(A.tarjetaVigente(entrada, "otro", "feat/a"), false, "otro repo");
  assert.equal(A.tarjetaVigente(null, "demo", "feat/a"), false);
  assert.equal(A.tarjetaVigente({ repo: "demo", rama: "", snap: {} }, "demo", ""), true, "sin rama (repo sin commits) vale mientras siga sin rama");
  assert.equal(A.tarjetaVigente({ repo: "demo", rama: "", snap: {} }, "demo", "main"), false);
});

// ------------------------------------------------------------------ W3: recargar no relanza

function almacen() {
  const m = new Map();
  return { getItem: (k) => (m.has(k) ? m.get(k) : null), setItem: (k, v) => m.set(k, String(v)), removeItem: (k) => m.delete(k), m };
}

test("W3: el run en marcha se guarda por repo y se recupera tal cual", () => {
  const st = almacen();
  A.guardarRun(st, "demo", { runId: "r-1", tarea: "arregla <b>", test: "BarTest#m", intento: 2 });
  assert.deepEqual(A.leerRun(st, "demo"), { runId: "r-1", tarea: "arregla <b>", test: "BarTest#m", intento: 2 });
  assert.equal(A.leerRun(st, "otro"), null, "cada repo el suyo");
  A.borrarRun(st, "demo");
  assert.equal(A.leerRun(st, "demo"), null);
});

test("W3: lo guardado roto o sin runId no se adopta", () => {
  const st = almacen();
  st.setItem(A.CLAVE_RUN + "demo", "{mal");
  assert.equal(A.leerRun(st, "demo"), null);
  st.setItem(A.CLAVE_RUN + "demo", JSON.stringify({ tarea: "x" }));
  assert.equal(A.leerRun(st, "demo"), null);
  assert.equal(A.leerRun(null, "demo"), null);
  assert.doesNotThrow(() => A.guardarRun(null, "demo", { runId: "r" }));
  assert.doesNotThrow(() => A.borrarRun(null, "demo"));
});

test("W3: del 409 («Ya hay un ask en curso… runId=…») se saca el run que ya esta trabajando", () => {
  const msg = "Ya hay un ask en curso para el repositorio 'demo' (runId=20260412-abc123)";
  assert.equal(A.runIdDelConflicto(msg), "20260412-abc123");
  assert.equal(A.runIdDelConflicto("Otra cosa"), "");
  assert.equal(A.runIdDelConflicto(null), "");
});

// ------------------------------------------------------------------ W5: lo que el servidor rechaza, con su frase

test("W5: el rechazo se enseña con la frase del servidor y dice si es de ocupado o de uso", () => {
  const ocupado = Object.assign(new Error("Ya hay un ask en curso para el repositorio 'demo' (runId=r-1)"), { status: 409 });
  assert.equal(A.frasePorRechazo(ocupado), "Ocupado: Ya hay un ask en curso para el repositorio 'demo' (runId=r-1)");
  const uso = Object.assign(new Error("El test 'Bar' no ejecuta ningún test."), { status: 400 });
  assert.equal(A.frasePorRechazo(uso), "No se ha lanzado: El test 'Bar' no ejecuta ningún test.");
  const otro = Object.assign(new Error("boom"), { status: 500 });
  assert.equal(A.frasePorRechazo(otro), "Error: boom");
  assert.equal(A.frasePorRechazo(new Error("sin red")), "Error: sin red");
});

// ------------------------------------------------------------------ la vista real (arreglo.js) con un App falso
// Se carga una vez; cada test empieza con el estado vacio y su servidor falso. Lo que se mira son las llamadas
// a /api y lo que queda en state: el codigo es el que corre en el navegador.

function elementoFalso(id, App) {
  const clases = new Set();
  return {
    id, value: "", checked: false, disabled: false, innerHTML: "", textContent: "", title: "", className: "",
    style: {}, dataset: {},
    classList: {
      add: (c) => clases.add(c),
      remove: (c) => clases.delete(c),
      toggle: (c, f) => { if (f === undefined ? !clases.has(c) : f) clases.add(c); else clases.delete(c); },
      contains: (c) => clases.has(c),
    },
    clases,
    focus() { App.focoEn = id; },
    addEventListener() {},
    scrollIntoView() {},
  };
}

let vista = null;
function cargarVista(servidor) {
  const mem = new Map();
  globalThis.localStorage = {
    getItem: (k) => (mem.has(k) ? mem.get(k) : null), setItem: (k, v) => mem.set(k, String(v)), removeItem: (k) => mem.delete(k),
  };
  if (!vista) {
    const elementos = new Map();
    const App = {
      C: core,
      elementos,
      state: {},
      $: (id) => { if (!elementos.has(id)) elementos.set(id, elementoFalso(id, App)); return elementos.get(id); },
      apiJson: (url, opts) => App.servidor(url, opts || {}),
      setBanner: (msg, repo) => { App.banners.push([msg, repo]); App.state.bannerByRepo[repo || App.state.repo] = msg || ""; },
      renderCenter: () => App.repintados.push("chat"),
      pollAgentRun: (repo, runId) => App.polls.push([repo, runId]),
      refreshContext: async () => {}, refreshGitStatus: async () => {}, refreshVeredicto: async () => { App.refrescos.push("veredicto"); },
      refreshPrepush: async () => { App.refrescos.push("prepush"); }, refreshEnvio: async () => { App.refrescos.push("envio"); },
      loadDir: async () => {}, notifyFotoDecided: () => {}, renderLayout: () => {},
      toggleChat: (cerrado) => { App.chatCerrado = cerrado; },
      openEntregaView: async () => { App.llamadas.push("openEntregaView"); },
      openEntregaStep: async (paso) => { App.llamadas.push(`openEntregaStep:${paso}`); },
      openFile: async (f, l) => { App.llamadas.push(`openFile:${f}:${l}`); },
      currentRepoObj: () => App.state.repos.find((r) => r.id === App.state.repo) || null,
    };
    globalThis.IdeApp = App;
    globalThis.confirm = () => { App.preguntas++; return App.confirmar; };
    require("../../src/ide/web/arreglo.js");
    vista = App;
  }
  const App = vista;
  App.elementos.clear();
  App.servidor = servidor;
  App.banners = []; App.repintados = []; App.polls = []; App.refrescos = []; App.llamadas = []; App.focoEn = ""; App.chatCerrado = null;
  App.confirmar = true; App.preguntas = 0;
  for (const k of Object.keys(App.state)) delete App.state[k];
  Object.assign(App.state, {
    repo: "demo", repos: [{ id: "demo", branch: "feat/a" }, { id: "otro", branch: "main" }],
    activeAskByRepo: {}, lastMetricsByRepo: {}, veredictoByRepo: {}, arregloByRepo: {}, testByRepo: {}, dirCache: {}, file: "",
    escrituraByRepo: {}, escrituraSondeoByRepo: {}, ocupadoByRepo: {}, bannerByRepo: {},
  });
  App.$("chatInput").value = "Haz que reintente";
  App.$("writeModeChk").checked = true;
  return App;
}

// un servidor falso que apunta las llamadas y contesta por ruta
function servidorFalso(rutas) {
  const llamadas = [];
  const s = async (url, opts) => {
    llamadas.push({ url, method: opts.method || "GET", body: opts.body });
    for (const [prefijo, respuesta] of Object.entries(rutas)) {
      if (url.startsWith(prefijo)) return typeof respuesta === "function" ? respuesta(url, opts) : respuesta;
    }
    throw Object.assign(new Error(`ruta sin respuesta: ${url}`), { status: 500 });
  };
  s.llamadas = llamadas;
  s.asks = () => llamadas.filter((c) => c.url.startsWith("/api/agent/ask"));
  return s;
}
const ASK_OK = { runId: "r-1", repo: "demo", status: "running", redactions: 0, test: "BarTest#m", intento: 1, avisos: [] };
const rechazo = (status, msg) => () => { throw Object.assign(new Error(msg), { status }); };

test("W1: dos clics seguidos en Enviar lanzan una sola tarea", async () => {
  let soltar;
  const app = cargarVista(servidorFalso({ "/api/agent/ask": () => new Promise((res) => { soltar = () => res(ASK_OK); }) }));
  const primero = app.arreglo.lanzar({ tarea: "Haz que reintente", test: "BarTest#m" });
  const segundo = app.arreglo.lanzar({ tarea: "Haz que reintente", test: "BarTest#m" });
  assert.equal(await segundo, false, "el segundo clic no lanza nada");
  soltar();
  assert.equal(await primero, true);
  assert.equal(app.servidor.asks().length, 1);
  assert.deepEqual(app.banners.filter(([m]) => m), [], "y no se queja: el boton ya decia que trabaja");
});

test("W1: la tarea queda como «en marcha» desde el clic, antes de que conteste el servidor", async () => {
  let soltar;
  const app = cargarVista(servidorFalso({ "/api/agent/ask": () => new Promise((res) => { soltar = () => res(ASK_OK); }) }));
  const p = app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" });
  assert.ok(app.state.activeAskByRepo.demo, "ya hay tarea en marcha");
  assert.equal(app.state.activeAskByRepo.demo.runId, "", "aun sin run");
  assert.equal(app.polls.length, 0, "y todavia no se mira ninguna salida");
  soltar();
  await p;
  assert.equal(app.state.activeAskByRepo.demo.runId, "r-1");
  assert.deepEqual(app.polls, [["demo", "r-1"]]);
});

test("lanzar: manda la tarea como cuerpo, el test que decide en la query y apunta el run para recargar (W3)", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ask": ASK_OK }));
  assert.equal(await app.arreglo.lanzar({ tarea: "Haz que reintente", test: " BarTest#m " }), true);
  const ask = app.servidor.asks()[0];
  assert.equal(ask.url, "/api/agent/ask?repo=demo&write=true&test=BarTest%23m");
  assert.equal(ask.method, "POST");
  assert.equal(ask.body, "Haz que reintente");
  assert.deepEqual(A.leerRun(globalThis.localStorage, "demo"), { runId: "r-1", tarea: "Haz que reintente", test: "BarTest#m", intento: 1 });
  assert.equal(app.state.activeAskByRepo.demo.intento, 1);
});

test("R5-1: «Lanzar sin test» no manda el parámetro test, ni vacío ni en blanco (el servidor lo toma como error de uso)", async () => {
  for (const test of ["", "   ", undefined]) {
    const app = cargarVista(servidorFalso({ "/api/agent/ask": ASK_OK }));
    assert.equal(await app.arreglo.lanzar({ tarea: "Haz que reintente", test }), true);
    const ask = app.servidor.asks()[0];
    assert.equal(ask.url, "/api/agent/ask?repo=demo&write=true");
    assert.doesNotMatch(ask.url, /test=/);
  }
});

test("R5-1: «Reintentar con el fallo» no manda el parámetro test aunque la tarjeta traiga uno", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ask": ASK_OK }));
  app.arreglo.alTerminar("demo", snapNoPasa({ test: "BarTest#m" }), { promptText: "Haz que reintente", rama: "feat/a" });
  await app.arreglo.accion("reintentar");
  assert.doesNotMatch(app.servidor.asks()[0].url, /test=/);
});

test("W5: el servidor rechaza por uso (400) y la ventana enseña su frase, deja el campo y apaga lo pendiente", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ask": rechazo(400, "El test 'Bar' no ejecuta ningún test.") }));
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "Bar" }), false);
  assert.deepEqual(app.banners.at(-1), ["No se ha lanzado: El test 'Bar' no ejecuta ningún test.", "demo"]);
  assert.equal(app.state.activeAskByRepo.demo, undefined, "el boton vuelve a estar libre");
  assert.equal(A.leerRun(globalThis.localStorage, "demo"), null);
  assert.equal(app.$("chatInput").value, "Haz que reintente", "la tarea escrita no se pierde");
});

test("W5: con una tarea en marcha en el repo (409) se enseña la frase y se sigue ese run en vez de lanzar otro", async () => {
  const frase = "Ya hay un ask en curso para el repositorio 'demo' (runId=r-9)";
  const app = cargarVista(servidorFalso({ "/api/agent/ask": rechazo(409, frase) }));
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" }), false);
  assert.deepEqual(app.banners.at(-1), [`Ocupado: ${frase}`, "demo"]);
  assert.equal(app.state.activeAskByRepo.demo.runId, "r-9", "queda como en marcha, con el run que ya trabaja");
  assert.deepEqual(app.polls, [["demo", "r-9"]]);
});

test("W5: un 409 que no dice run (otra ventana, o la linea de ordenes) se enseña y no deja nada colgado", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ask": rechazo(409, "Hay una tarea de escritura en el repositorio 'demo'") }));
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" }), false);
  assert.match(app.banners.at(-1)[0], /^Ocupado: Hay una tarea de escritura/);
  assert.equal(app.state.activeAskByRepo.demo, undefined);
  assert.deepEqual(app.polls, []);
});

test("«Arreglar con este test» rellena el campo, activa Escritura, lleva el foco a la caja y no lanza nada", async () => {
  const app = cargarVista(servidorFalso({}));
  app.$("writeModeChk").checked = false;
  app.arreglo.arreglarCon("BarTest#m");
  assert.equal(app.$("testInput").value, "BarTest#m");
  assert.equal(app.state.testByRepo.demo, "BarTest#m");
  assert.equal(app.$("writeModeChk").checked, true, "el test solo vale con escritura");
  assert.equal(app.chatCerrado, false, "el chat se abre si estaba plegado");
  assert.equal(app.focoEn, "chatInput");
  assert.equal(app.servidor.llamadas.length, 0, "no lanza nada");
  assert.deepEqual(app.state.activeAskByRepo, {});
});

test("el campo: propone los rojos de Problemas, enseña el aviso sin test y el boton cambia sin tocar la caja de la tarea", () => {
  const app = cargarVista(servidorFalso({}));
  app.state.veredictoByRepo.demo = { veredicto: { failures: [{ test: "com.acme.BarTest.m", file: "src/test/java/com/acme/BarTest.java", line: 4, message: "x" }] } };
  app.arreglo.pintarCampo();
  assert.match(app.$("testList").innerHTML, /value="BarTest#m"/);
  assert.equal(app.$("sinTestWarn").clases.has("hidden"), false, "con Escritura y sin test, el aviso");
  assert.equal(app.$("sinTestWarn").textContent, A.AVISO_SIN_TEST);
  assert.equal(app.$("sendBtn").textContent, "Lanzar sin test");
  assert.equal(app.$("sendBtn").disabled, false);
  assert.equal(app.$("chatInput").style.height, undefined, "la vista no toca el alto de la caja (T1)");

  app.$("testInput").value = "BarTest#m";
  app.arreglo.alEscribirTest();
  assert.equal(app.state.testByRepo.demo, "BarTest#m");
  assert.equal(app.$("sinTestWarn").clases.has("hidden"), true);
  assert.equal(app.$("sendBtn").textContent, "Enviar");

  app.$("writeModeChk").checked = false;
  app.arreglo.pintarCampo();
  assert.equal(app.$("testGate").clases.has("hidden"), true, "en lectura el campo no pinta nada");
});

test("el campo: las propuestas solo se reescriben si cambian (si no, se cierra el desplegable mientras se escribe)", () => {
  const app = cargarVista(servidorFalso({}));
  let escrituras = 0;
  let valor = "";
  Object.defineProperty(app.$("testList"), "innerHTML", { get: () => valor, set: (v) => { escrituras++; valor = v; } });
  app.state.veredictoByRepo.demo = { veredicto: { failures: [{ test: "com.acme.BarTest.m", file: "", line: 1, message: "" }] } };
  app.arreglo.pintarCampo();
  app.arreglo.pintarCampo();
  app.$("testInput").value = "Bar";
  app.arreglo.alEscribirTest();
  assert.equal(escrituras, 1);
  app.state.veredictoByRepo.demo = { veredicto: { failures: [] } };
  app.arreglo.pintarCampo();
  assert.equal(escrituras, 2, "si cambian los rojos, se reescribe");
});

test("W1: con una tarea en marcha el boton queda apagado y dice «Trabajando…»", () => {
  const app = cargarVista(servidorFalso({}));
  app.state.activeAskByRepo.demo = { runId: "r-1", promptText: "x", offset: 0, streamText: "", kind: "ask" };
  app.arreglo.pintarCampo();
  assert.equal(app.$("sendBtn").disabled, true);
  assert.equal(app.$("sendBtn").textContent, "Trabajando…");
  assert.match(app.$("sendBtn").title, /tarea en marcha/);
  assert.equal(app.$("sinTestWarn").clases.has("hidden"), true);
});

const ESCRITURA = (enCurso) => () => ({ repo: "demo", enCurso });

test("W1 (X5): con una tarea de escritura de fuera el boton queda apagado, lo dice, y se vigila hasta que acabe", async () => {
  let enCurso = true;
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": () => ({ repo: "demo", enCurso }) }));
  app.$("testInput").value = "BarTest#m";
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.$("sendBtn").disabled, true);
  assert.equal(app.$("sendBtn").textContent, "Tarea en curso");
  assert.match(app.$("sendBtn").title, /tarea de escritura en curso/);
  assert.equal(app.state.escrituraByRepo.demo, true);
  assert.ok(app.state.escrituraSondeoByRepo.demo, "mientras dura, se sigue mirando");
  assert.ok(app.repintados.length > 0, "y el chat se repinta (la tarjeta de antes se va)");
  assert.equal(app.servidor.llamadas[0].url, "/api/agent/escritura?repo=demo");
  // acaba la tarea: el boton vuelve y se deja de mirar
  enCurso = false;
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.$("sendBtn").disabled, false);
  assert.equal(app.$("sendBtn").textContent, "Enviar");
  assert.equal(app.state.escrituraByRepo.demo, false);
  assert.equal(app.state.escrituraSondeoByRepo.demo, undefined, "ya no se vigila");
});

test("W1 (X5): se lee al cargar el repo y al volver el foco a la ventana", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": ESCRITURA(true) }));
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.$("sendBtn").disabled, true, "al cargar");
  const app2 = cargarVista(servidorFalso({ "/api/agent/escritura": ESCRITURA(true) }));
  await app2.arreglo.alVolverElFoco();
  assert.equal(app2.$("sendBtn").disabled, true, "al volver el foco");
  assert.equal(app2.servidor.llamadas.length, 1);
});

test("W1 (X5): con una tarea de escritura de fuera no se lanza nada desde el boton, la accion de la tarjeta ni Intro", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": ESCRITURA(true), "/api/agent/ask": ASK_OK }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "Haz que reintente", rama: "feat/a" });
  await app.arreglo.leerEscritura("demo");
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" }), false, "Enviar / Intro");
  assert.equal(app.arreglo.tarjetaHtml(), "", "no hay tarjeta con botones que pulsar (R5-10)");
  app.arreglo.alTerminar("demo", { status: "completed", done: true, resultado: "TEST_YA_PASA", test: "BarTest#m", intento: 1, agenteLanzado: false, fallo: [], avisos: [] }, { promptText: "x", rama: "feat/a" });
  assert.equal(await app.arreglo.accion("reintentar"), false, "Reintentar con el fallo, aunque se llame a la acción");
  assert.equal(await app.arreglo.accion("lanzarIgual"), false, "Lanzar igual");
  assert.deepEqual(app.servidor.asks(), [], "ni un POST");
  assert.match(app.banners.at(-1)[0], /tarea de escritura en curso/, "y lo dice");
});

test("W1 (X5): un 409 de fuera (la orden, otra ventana) apaga el boton sin esperar al foco", async () => {
  const app = cargarVista(servidorFalso({
    "/api/agent/ask": rechazo(409, "Ya hay una tarea de escritura en curso en el repositorio 'demo'. Espera a que acabe y vuelve a lanzarla."),
    "/api/agent/escritura": ESCRITURA(true),
  }));
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" }), false);
  assert.equal(app.$("sendBtn").disabled, true);
  assert.match(app.banners.at(-1)[0], /^Ocupado: Ya hay una tarea de escritura/);
});

const FRASE_409_DE_FUERA = "Ya hay una tarea de escritura en curso en el repositorio 'demo'. Espera a que acabe y vuelve a lanzarla.";

test("R5-9: el aviso «Ocupado» de una tarea de fuera se quita solo cuando esa tarea acaba, con la misma lectura que vuelve a encender el boton", async () => {
  let enCurso = true;
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": () => ({ repo: "demo", enCurso }), "/api/agent/ask": ASK_OK }));
  await app.arreglo.leerEscritura("demo");
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" }), false, "Enviar / Intro con la tarea de fuera en marcha");
  assert.match(app.state.bannerByRepo.demo, /^Ocupado: .*tarea de escritura en curso/);
  assert.equal(app.$("sendBtn").disabled, true);
  // acaba la tarea de fuera: la siguiente lectura (la del sondeo) enciende el boton y quita el aviso
  enCurso = false;
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.$("sendBtn").disabled, false);
  assert.equal(app.state.bannerByRepo.demo, "", "el aviso ya no dice que hay una tarea");
});

test("R5-9: tras un 409 de fuera el aviso sale y se quita cuando la lectura dice que la tarea ya no esta", async () => {
  let enCurso = true;
  const app = cargarVista(servidorFalso({
    "/api/agent/ask": rechazo(409, FRASE_409_DE_FUERA),
    "/api/agent/escritura": () => ({ repo: "demo", enCurso }),
  }));
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" }), false);
  assert.equal(app.state.bannerByRepo.demo, `Ocupado: ${FRASE_409_DE_FUERA}`);
  enCurso = false;
  await app.arreglo.alVolverElFoco();
  assert.equal(app.state.bannerByRepo.demo, "");
  // y si la tarea ya habia acabado cuando se leyo, el aviso no se queda colgado
  const otra = cargarVista(servidorFalso({ "/api/agent/ask": rechazo(409, FRASE_409_DE_FUERA), "/api/agent/escritura": ESCRITURA(false) }));
  await otra.arreglo.lanzar({ tarea: "x", test: "BarTest#m" });
  assert.equal(otra.state.bannerByRepo.demo, "");
});

test("R5-9: otro aviso que llegue entre medias no se borra al acabar la tarea; y sin lectura no se quita nada", async () => {
  let enCurso = true;
  const app = cargarVista(servidorFalso({ "/api/agent/ask": rechazo(409, FRASE_409_DE_FUERA), "/api/agent/escritura": () => ({ repo: "demo", enCurso }) }));
  await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" });
  app.setBanner("Error leyendo salida del agente: boom", "demo");
  enCurso = false;
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.state.bannerByRepo.demo, "Error leyendo salida del agente: boom");

  let cae = false;
  const sin = cargarVista(servidorFalso({ "/api/agent/ask": rechazo(409, FRASE_409_DE_FUERA), "/api/agent/escritura": () => { if (cae) throw Object.assign(new Error("boom"), { status: 500 }); return { repo: "demo", enCurso: true }; } }));
  await sin.arreglo.lanzar({ tarea: "x", test: "BarTest#m" });
  cae = true;
  await sin.arreglo.leerEscritura("demo");
  assert.equal(sin.state.bannerByRepo.demo, `Ocupado: ${FRASE_409_DE_FUERA}`, "si no se sabe, el aviso se queda");
});

test("R5-9: el aviso «Ocupado» de la tarea propia que ya trabajaba (409 con run) se quita cuando esa tarea acaba", async () => {
  const frase = "Ya hay un ask en curso para el repositorio 'demo' (runId=r-9)";
  const app = cargarVista(servidorFalso({ "/api/agent/ask": rechazo(409, frase) }));
  await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" });
  assert.equal(app.state.bannerByRepo.demo, `Ocupado: ${frase}`);
  await app.arreglo.alVolverElFoco();
  assert.equal(app.state.bannerByRepo.demo, `Ocupado: ${frase}`, "con la tarea todavia trabajando, el aviso sigue");
  app.arreglo.alTerminar("demo", snapNoPasa(), app.state.activeAskByRepo.demo);
  assert.equal(app.state.bannerByRepo.demo, "");
});

test("W1 (X5): con la tarea propia en marcha no se pide nada: el boton ya dice «Trabajando…»", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": ESCRITURA(true) }));
  app.state.activeAskByRepo.demo = { runId: "r-1", promptText: "x", offset: 0, streamText: "", kind: "ask" };
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.state.escrituraByRepo.demo, false, "el cerrojo es de la propia tarea: no es de fuera");
  assert.deepEqual(app.servidor.llamadas, [], "no se pregunta");
  app.arreglo.pintarCampo();
  assert.equal(app.$("sendBtn").textContent, "Trabajando…");
  assert.equal(app.state.escrituraSondeoByRepo.demo, undefined);
});

test("W1 (X5): si el servidor no contesta no se apaga nada ni se rompe la ventana", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": rechazo(500, "boom") }));
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.$("sendBtn").disabled, false);
  assert.deepEqual(app.banners.filter(([m]) => m), [], "y no se queja: es una ayuda, no una orden");
});

test("W3: al recargar con el agente trabajando se ve «trabajando» y no se lanza otro", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/runs/r-1/output": { status: "running", done: false, text: "", nextOffset: 0 } }));
  A.guardarRun(globalThis.localStorage, "demo", { runId: "r-1", tarea: "Haz que reintente", test: "BarTest#m" });
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.state.activeAskByRepo.demo.runId, "r-1");
  assert.equal(app.state.activeAskByRepo.demo.promptText, "Haz que reintente");
  assert.deepEqual(app.polls, [["demo", "r-1"]], "se vuelve a mirar su salida");
  assert.deepEqual(app.servidor.asks(), [], "y no se lanza nada");
  assert.ok(app.repintados.length > 0);
});

test("W3: un run que ya acabo, o que el servidor no conoce, no se adopta ni se enseña como resultado", async () => {
  for (const respuesta of [{ status: "completed", done: true, text: "listo", nextOffset: 5, resultado: "PASA", test: "BarTest#m", intento: 1 }, rechazo(404, "No existe el run")]) {
    const app = cargarVista(servidorFalso({ "/api/agent/runs/r-1/output": respuesta }));
    A.guardarRun(globalThis.localStorage, "demo", { runId: "r-1", tarea: "x", test: "BarTest#m" });
    await app.arreglo.alCambiarRepo("demo");
    assert.deepEqual(app.state.activeAskByRepo, {});
    assert.deepEqual(app.state.arregloByRepo, {}, "lo viejo no parece de ahora (W2)");
    assert.equal(A.leerRun(globalThis.localStorage, "demo"), null, "y se olvida");
    assert.deepEqual(app.polls, []);
  }
});

test("W3: si ya hay una tarea en marcha en memoria no se vuelve a adoptar", async () => {
  const app = cargarVista(servidorFalso({}));
  app.state.activeAskByRepo.demo = { runId: "r-1", promptText: "x", offset: 7, streamText: "abc", kind: "ask" };
  A.guardarRun(globalThis.localStorage, "demo", { runId: "r-1", tarea: "x", test: "" });
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.state.activeAskByRepo.demo.offset, 7);
  assert.deepEqual(app.polls, []);
});

const snapNoPasa = (extra) => Object.assign({
  status: "completed", done: true, resultado: "NO_PASA", test: "BarTest#m", orden: "mvn", intento: 2, agenteLanzado: true,
  fallo: [{ fichero: "src/test/java/BarTest.java", linea: 42, mensaje: "BarTest.m: expected <1> but was <2>" }], avisos: [],
}, extra || {});

test("al terminar sale la tarjeta con el resultado del nucleo, en el repo y la rama del lanzamiento", () => {
  const app = cargarVista(servidorFalso({}));
  const active = { runId: "r-1", promptText: "Haz que reintente", rama: "feat/a", kind: "ask" };
  app.arreglo.alTerminar("demo", snapNoPasa(), active);
  const html = app.arreglo.tarjetaHtml();
  assert.match(html, /No pasa el test que decide/);
  assert.match(html, /data-file="src\/test\/java\/BarTest\.java" data-line="42"/);
  assert.equal(A.leerRun(globalThis.localStorage, "demo"), null, "el run ya no esta en marcha");
});

test("al terminar sin resultado (agente fallido o cancelado) no hay tarjeta y se borra la anterior", () => {
  const app = cargarVista(servidorFalso({}));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  app.arreglo.alTerminar("demo", { status: "failed", done: true }, { promptText: "x", rama: "feat/a" });
  assert.equal(app.arreglo.tarjetaHtml(), "");
});

test("W2: aunque nadie refresque los repos, repintar el chat no enseña la tarjeta de otra rama", () => {
  const app = cargarVista(servidorFalso({}));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  assert.notEqual(app.arreglo.tarjetaHtml(), "");
  app.state.repos[0].branch = "feat/b";
  assert.equal(app.arreglo.tarjetaHtml(), "");
  assert.deepEqual(app.state.arregloByRepo, {});
});

test("W2: la tarjeta de antes no se enseña si cambia la rama ni si cambia el repo", () => {
  const app = cargarVista(servidorFalso({}));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  assert.notEqual(app.arreglo.tarjetaHtml(), "");

  app.state.repos[0].branch = "feat/b";
  app.repintados.length = 0;
  app.arreglo.alRefrescarRepos();
  assert.equal(app.arreglo.tarjetaHtml(), "", "otra rama");
  assert.deepEqual(app.state.arregloByRepo, {});
  assert.deepEqual(app.repintados, ["chat"], "y el chat se repinta sin ella");

  app.state.repos[0].branch = "feat/a";
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  return app.arreglo.alCambiarRepo("otro").then(() => {
    assert.deepEqual(app.state.arregloByRepo, {}, "otro repo: la de antes se va");
  });
});

test("W2: cada repo guarda el test que se estaba escribiendo y el campo lo recupera al volver", async () => {
  const app = cargarVista(servidorFalso({}));
  app.$("testInput").value = "BarTest#m";
  app.arreglo.alEscribirTest();
  app.state.repo = "otro";
  await app.arreglo.alCambiarRepo("otro");
  assert.equal(app.$("testInput").value, "", "el otro repo no hereda el test");
  app.state.repo = "demo";
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.$("testInput").value, "BarTest#m");
});

test("«Reintentar con el fallo»: pide reintentar sin test ni cuerpo, una sola vez aunque se pulse dos veces (W1)", async () => {
  let soltar;
  const app = cargarVista(servidorFalso({ "/api/agent/ask": () => new Promise((res) => { soltar = () => res(Object.assign({}, ASK_OK, { intento: 3 })); }) }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "Haz que reintente", rama: "feat/a" });
  const p1 = app.arreglo.accion("reintentar");
  const p2 = app.arreglo.accion("reintentar");
  soltar();
  await Promise.all([p1, p2]);
  assert.equal(app.servidor.asks().length, 1);
  const ask = app.servidor.asks()[0];
  assert.equal(ask.url, "/api/agent/ask?repo=demo&write=true&reintentar=true");
  assert.equal(ask.body, "");
  assert.equal(app.arreglo.tarjetaHtml(), "", "mientras trabaja no se enseña el resultado de antes");
  assert.equal(app.state.activeAskByRepo.demo.intento, 3);
});

test("«Lanzar igual»: repite la tarea con el mismo test y lanzarIgual", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ask": ASK_OK }));
  app.arreglo.alTerminar("demo", { status: "completed", done: true, resultado: "TEST_YA_PASA", test: "BarTest#m", intento: 1, agenteLanzado: false, fallo: [], avisos: [] },
    { promptText: "Haz que reintente", rama: "feat/a" });
  await app.arreglo.accion("lanzarIgual");
  const ask = app.servidor.asks()[0];
  assert.equal(ask.url, "/api/agent/ask?repo=demo&write=true&test=BarTest%23m&lanzarIgual=true");
  assert.equal(ask.body, "Haz que reintente");
});

test("«Descartar»: con el agente lanzado pregunta y descarta los cambios (sin ruta: todo); sin agente solo cierra la tarjeta", async () => {
  const app = cargarVista(servidorFalso({ "/api/git/discard": { ok: true, affectedPaths: [] } }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  app.confirmar = false;
  await app.arreglo.accion("descartar");
  assert.deepEqual(app.servidor.llamadas, [], "si el usuario dice que no, no pasa nada");
  assert.notEqual(app.arreglo.tarjetaHtml(), "");

  app.confirmar = true;
  await app.arreglo.accion("descartar");
  assert.deepEqual(app.servidor.llamadas.map((c) => `${c.method} ${c.url}`), ["POST /api/git/discard?repo=demo"], "nunca manda «.» como fichero");
  assert.equal(app.arreglo.tarjetaHtml(), "");

  assert.equal(app.preguntas, 2, "con el agente lanzado, Descartar pregunta siempre");
});

test("R5-13: «Cerrar» (el agente no se lanzó) cierra la tarjeta sin preguntar y sin descartar nada; «Descartar» sigue preguntando", async () => {
  const app = cargarVista(servidorFalso({ "/api/git/discard": { ok: true, affectedPaths: [] }, "/api/agent/ultimo": { ok: true, repo: "demo" } }));
  app.arreglo.alTerminar("demo", { status: "completed", done: true, resultado: "TEST_YA_PASA", test: "BarTest#m", intento: 1, agenteLanzado: false, fallo: [], avisos: [] }, { promptText: "x", rama: "feat/a" });
  assert.match(app.arreglo.tarjetaHtml(), /data-arreglo="cerrar">Cerrar</);
  app.confirmar = false;
  await app.arreglo.accion("cerrar");
  assert.equal(app.preguntas, 0, "no pregunta");
  assert.deepEqual(app.servidor.llamadas.map((c) => `${c.method} ${c.url}`), ["DELETE /api/agent/ultimo?repo=demo"], "no hay nada que descartar: solo se olvida el resultado");
  assert.equal(app.arreglo.tarjetaHtml(), "", "la tarjeta se va");
  assert.ok(app.repintados.length > 0, "y el chat se repinta");

  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  assert.match(app.arreglo.tarjetaHtml(), /data-arreglo="descartar">Descartar</);
  await app.arreglo.accion("descartar");
  assert.equal(app.preguntas, 1, "en «No pasa», Descartar pregunta");
  assert.notEqual(app.arreglo.tarjetaHtml(), "", "y con un no, la tarjeta se queda");
});

test("«Descartar»: si el servidor no deja, la frase sale y la tarjeta se queda", async () => {
  const app = cargarVista(servidorFalso({ "/api/git/discard": rechazo(409, "No hay foto que restaurar") }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  await app.arreglo.accion("descartar");
  assert.match(app.banners.at(-1)[0], /No hay foto que restaurar/);
  assert.notEqual(app.arreglo.tarjetaHtml(), "");
});

test("«Ir a Antes del push» abre el paso y lo vuelve a leer, sin commit, push ni PR", async () => {
  const app = cargarVista(servidorFalso({}));
  app.arreglo.alTerminar("demo", { status: "completed", done: true, resultado: "PASA", test: "BarTest#m", intento: 1, agenteLanzado: true, fallo: [], avisos: [] }, { promptText: "x", rama: "feat/a" });
  await app.arreglo.accion("irAPrepush");
  assert.deepEqual(app.llamadas, ["openEntregaView", "openEntregaStep:prepush"]);
  assert.deepEqual([...app.refrescos].sort(), ["envio", "prepush"], "lo anterior a la tarea no vale");
  assert.deepEqual(app.servidor.llamadas, [], "ni una llamada de escritura");
});

test("onChatClick: un boton de la tarjeta dispara su accion; otra cosa no la toca", async () => {
  const app = cargarVista(servidorFalso({}));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  const clic = (data) => ({ target: { closest: (sel) => (sel === "[data-arreglo]" && data ? { dataset: { arreglo: data } } : null) } });
  assert.equal(app.arreglo.onChatClick(clic(null)), false);
  app.confirmar = false;
  assert.equal(app.arreglo.onChatClick(clic("descartar")), true);
});

test("el nombre del test se pinta como texto aunque sea codigo HTML (W4), en el campo y en las propuestas", () => {
  const app = cargarVista(servidorFalso({}));
  const malo = "<img src=x onerror=alert(1)>";
  app.state.veredictoByRepo.demo = { veredicto: { failures: [{ test: `com.acme.BarTest.${malo}`, file: "src/test/java/com/acme/BarTest.java", line: 1, message: malo }] } };
  app.arreglo.pintarCampo();
  assert.doesNotMatch(app.$("testList").innerHTML, /<img/);
  app.arreglo.alTerminar("demo", snapNoPasa({ test: malo }), { promptText: malo, rama: "feat/a" });
  assert.doesNotMatch(app.arreglo.tarjetaHtml(), /<img/);
});

// ------------------------------------------------------------------ Ronda 6: R5-8 (el último resultado vive en el servidor)

const HORA = new Date(2026, 11, 4, 23, 42, 24).toISOString();
// GET /api/agent/ultimo (api.md): los campos del resultado van al nivel de «hay», con la rama y la hora
const ultimoDe = (extra) => Object.assign({
  repo: "demo", hay: true, resultado: "NO_PASA", test: "BarTest#m", orden: "mvn", intento: 2, fallo: [FALLO], avisos: [],
  agenteLanzado: true, rechazo: "", rama: "feat/a", hora: HORA,
}, extra || {});
const SIN_ULTIMO = { repo: "demo", hay: false };
const SIN_ESCRITURA = { repo: "demo", enCurso: false };
const llamadasUltimo = (app, metodo = "GET") => app.servidor.llamadas.filter((c) => c.method === metodo && c.url.startsWith("/api/agent/ultimo"));
const CUANDO = /Resultado guardado <time datetime="[^"]+">(de las|del \d\d\/\d\d a las) 23:42<\/time>/;

test("R5-8: cuandoAcabo da la hora corta, y con la fecha si no es de hoy", () => {
  const hoy = new Date(2026, 11, 4, 23, 50);
  assert.equal(A.cuandoAcabo(HORA, hoy), "de las 23:42");
  assert.equal(A.cuandoAcabo(HORA, new Date(2026, 11, 5, 9, 0)), "del 04/12 a las 23:42");
  assert.equal(A.cuandoAcabo("", hoy), "");
  assert.equal(A.cuandoAcabo("no es una hora", hoy), "");
});

test("R5-8: la tarjeta con hora la enseña, y sin hora no dice nada de ella", () => {
  const vm = A.tarjeta(snapDe("NO_PASA", { intento: 2, fallo: [FALLO] }));
  assert.match(A.tarjetaHtml(vm, esc, HORA), CUANDO);
  assert.doesNotMatch(A.tarjetaHtml(vm, esc, ""), /<time/);
});

test("R5-8: al entrar en el repo se pide el último resultado y la tarjeta sale con su hora y «Reintentar con el fallo»", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": SIN_ESCRITURA, "/api/agent/ultimo": ultimoDe() }));
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(llamadasUltimo(app).length, 1);
  assert.equal(llamadasUltimo(app)[0].url, "/api/agent/ultimo?repo=demo");
  const html = app.arreglo.tarjetaHtml();
  assert.match(html, /No pasa el test que decide/);
  assert.match(html, /data-arreglo="reintentar">Reintentar con el fallo/);
  assert.match(html, CUANDO, "no la produjo esta página: enseña su hora");
  assert.match(html, /data-file="src\/test\/java\/BarTest\.java" data-line="42"/);
});

test("R5-8: al ir a otra pestaña de repo y volver, la tarjeta y «Reintentar con el fallo» siguen", async () => {
  const app = cargarVista(servidorFalso({
    "/api/agent/escritura": SIN_ESCRITURA,
    "/api/agent/ultimo": (url) => (url.includes("repo=otro") ? { repo: "otro", hay: false } : ultimoDe()),
    "/api/agent/ask": ASK_OK,
  }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "Haz que reintente", rama: "feat/a" });
  app.state.repo = "otro";
  await app.arreglo.alCambiarRepo("otro");
  assert.equal(app.arreglo.tarjetaHtml(), "", "en el otro repo no hay tarjeta");
  app.state.repo = "demo";
  await app.arreglo.alCambiarRepo("demo");
  assert.match(app.arreglo.tarjetaHtml(), /No pasa el test que decide/);
  assert.equal(await app.arreglo.accion("reintentar"), true);
  assert.equal(app.servidor.asks()[0].url, "/api/agent/ask?repo=demo&write=true&reintentar=true");
});

test("R5-8: la tarjeta que acaba de producir esta página sale sin hora", () => {
  const app = cargarVista(servidorFalso({}));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  assert.doesNotMatch(app.arreglo.tarjetaHtml(), /<time/);
});

test("R5-8: la tarjeta del servidor solo se enseña si el repo sigue en la rama del resultado (cambio de rama en la terminal)", async () => {
  const mismaRama = cargarVista(servidorFalso({ "/api/agent/escritura": SIN_ESCRITURA, "/api/agent/ultimo": ultimoDe({ rama: "feat/a" }) }));
  await mismaRama.arreglo.alCambiarRepo("demo");
  assert.match(mismaRama.arreglo.tarjetaHtml(), /No pasa el test que decide/, "en su rama, sale");

  const app = cargarVista(servidorFalso({ "/api/agent/escritura": SIN_ESCRITURA, "/api/agent/ultimo": ultimoDe({ rama: "feat/vieja" }) }));
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.state.repos[0].branch, "feat/a");
  assert.equal(app.arreglo.tarjetaHtml(), "", "en otra rama, no");
  assert.deepEqual(app.state.arregloByRepo, {});
});

test("R5-8: si el servidor no guarda nada, la tarjeta de antes se va; si no contesta, no se rompe nada", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": SIN_ESCRITURA, "/api/agent/ultimo": SIN_ULTIMO }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.arreglo.tarjetaHtml(), "", "el servidor lo borró (la orden lanzó otra tarea, «Cerrar» en otra ventana…)");

  const cae = cargarVista(servidorFalso({ "/api/agent/escritura": SIN_ESCRITURA, "/api/agent/ultimo": rechazo(500, "boom") }));
  cae.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  await cae.arreglo.alCambiarRepo("demo");
  assert.notEqual(cae.arreglo.tarjetaHtml(), "", "sin saberlo no se quita lo que había");
  assert.deepEqual(cae.banners.filter(([m]) => m), [], "y no se queja");
});

test("R5-8: al recargar con el agente trabajando se ven el test y el intento, y no se pide ningún resultado", async () => {
  const app = cargarVista(servidorFalso({
    "/api/agent/escritura": SIN_ESCRITURA,
    "/api/agent/runs/r-1/output": { status: "running", done: false, text: "", nextOffset: 0 },
  }));
  A.guardarRun(globalThis.localStorage, "demo", { runId: "r-1", tarea: "Haz que reintente", test: "BarTest#m", intento: 2 });
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.$("testInput").value, "BarTest#m", "el campo del test ya no sale vacío");
  assert.equal(app.state.testByRepo.demo, "BarTest#m");
  assert.equal(app.state.activeAskByRepo.demo.test, "BarTest#m");
  assert.equal(app.state.activeAskByRepo.demo.intento, 2);
  assert.deepEqual(llamadasUltimo(app), [], "la tarea es nuestra y sigue en marcha: no hay resultado que pedir");
});

test("R5-8: lo que se lanza guarda su intento para poder recargar", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ask": Object.assign({}, ASK_OK, { intento: 3 }) }));
  assert.equal(await app.arreglo.lanzar({ tarea: "x", test: "BarTest#m" }), true);
  assert.deepEqual(A.leerRun(globalThis.localStorage, "demo"), { runId: "r-1", tarea: "x", test: "BarTest#m", intento: 3 });
});

test("R5-8: «Cerrar» cierra la tarjeta y se lo dice al servidor (DELETE); si el servidor no deja, la frase sale y la tarjeta se queda", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ultimo": { ok: true, repo: "demo" } }));
  app.arreglo.alTerminar("demo", { status: "completed", done: true, resultado: "TEST_YA_PASA", test: "BarTest#m", intento: 1, agenteLanzado: false, fallo: [], avisos: [] }, { promptText: "x", rama: "feat/a" });
  await app.arreglo.accion("cerrar");
  assert.deepEqual(app.servidor.llamadas.map((c) => `${c.method} ${c.url}`), ["DELETE /api/agent/ultimo?repo=demo"]);
  assert.equal(app.preguntas, 0, "no pregunta");
  assert.equal(app.arreglo.tarjetaHtml(), "");

  const falla = cargarVista(servidorFalso({ "/api/agent/ultimo": rechazo(500, "boom") }));
  falla.arreglo.alTerminar("demo", { status: "completed", done: true, resultado: "TEST_YA_PASA", test: "BarTest#m", intento: 1, agenteLanzado: false, fallo: [], avisos: [] }, { promptText: "x", rama: "feat/a" });
  await falla.arreglo.accion("cerrar");
  assert.match(falla.banners.at(-1)[0], /No se pudo cerrar.*boom/);
  assert.notEqual(falla.arreglo.tarjetaHtml(), "");
});

test("R5-8: «Descartar» con el agente lanzado solo llama a descartar todo: el servidor ya borra el resultado con esa ruta", async () => {
  const app = cargarVista(servidorFalso({ "/api/git/discard": { ok: true, affectedPaths: [] } }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  await app.arreglo.accion("descartar");
  assert.deepEqual(app.servidor.llamadas.map((c) => `${c.method} ${c.url}`), ["POST /api/git/discard?repo=demo"]);
  assert.equal(app.arreglo.tarjetaHtml(), "");
});

test("R5-8: al acabar una tarea se reconcilia con el servidor: la propia se queda tal cual, y si él ya no la guarda se va", async () => {
  const app = cargarVista(servidorFalso({ "/api/agent/ultimo": ultimoDe() }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "Haz que reintente", tarea: "Haz que reintente", rama: "feat/a" });
  await app.arreglo.leerUltimo("demo");
  assert.equal(app.state.arregloByRepo.demo.tarea, "Haz que reintente", "es la misma que produjo esta página: conserva su tarea");
  assert.doesNotMatch(app.arreglo.tarjetaHtml(), /<time/, "y sigue sin hora");

  const otra = cargarVista(servidorFalso({ "/api/agent/ultimo": ultimoDe({ resultado: "PASA", intento: 3, fallo: [] }) }));
  otra.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", tarea: "x", rama: "feat/a" });
  await otra.arreglo.leerUltimo("demo");
  assert.match(otra.arreglo.tarjetaHtml(), /Pasa el test que decide/, "otra tarea (la orden, otra ventana) mandó después: manda el servidor");
  assert.match(otra.arreglo.tarjetaHtml(), CUANDO);

  const ninguna = cargarVista(servidorFalso({ "/api/agent/ultimo": SIN_ULTIMO }));
  ninguna.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", tarea: "x", rama: "feat/a" });
  await ninguna.arreglo.leerUltimo("demo");
  assert.equal(ninguna.arreglo.tarjetaHtml(), "", "«Cerrar tarea» o cancelar: el servidor no guarda nada");
});

test("R5-8: «Lanzar igual» sobre una tarjeta que vuelve del servidor usa el texto de la caja, porque el servidor no guarda la tarea", async () => {
  const ya = ultimoDe({ resultado: "TEST_YA_PASA", agenteLanzado: false, fallo: [], intento: 1 });
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": SIN_ESCRITURA, "/api/agent/ultimo": ya, "/api/agent/ask": ASK_OK }));
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(await app.arreglo.accion("lanzarIgual"), true);
  assert.equal(app.servidor.asks()[0].url, "/api/agent/ask?repo=demo&write=true&test=BarTest%23m&lanzarIgual=true");
  assert.equal(app.servidor.asks()[0].body, "Haz que reintente");

  const vacia = cargarVista(servidorFalso({ "/api/agent/escritura": SIN_ESCRITURA, "/api/agent/ultimo": ya, "/api/agent/ask": ASK_OK }));
  await vacia.arreglo.alCambiarRepo("demo");
  vacia.$("chatInput").value = "";
  assert.equal(await vacia.arreglo.accion("lanzarIgual"), false);
  assert.deepEqual(vacia.servidor.asks(), [], "sin tarea no se lanza nada");
  assert.match(vacia.banners.at(-1)[0], /Escribe la tarea/);
});

// ------------------------------------------------------------------ Ronda 6: R5-10 (con otra tarea de escritura en marcha no hay tarjeta)

test("R5-10: con una tarea de escritura de fuera en marcha no se enseña ninguna tarjeta, y no se pide resultado mientras trabaja", async () => {
  let enCurso = false;
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": () => ({ repo: "demo", enCurso }), "/api/agent/ultimo": ultimoDe() }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  assert.match(app.arreglo.tarjetaHtml(), /No pasa el test que decide/, "de partida, la tarjeta sale");
  enCurso = true;
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.arreglo.tarjetaHtml(), "", "la orden o la otra ventana trabaja: el resultado de antes ya no vale");
  assert.deepEqual(app.state.arregloByRepo, {});
  await app.arreglo.leerUltimo("demo");
  assert.deepEqual(llamadasUltimo(app), [], "ni se pide ni se pinta mientras trabaja");
  assert.equal(app.arreglo.tarjetaHtml(), "");
});

test("R5-10: al acabar la tarea de fuera se pide el último y sale la tarjeta del resultado nuevo, con su hora", async () => {
  let enCurso = true;
  const app = cargarVista(servidorFalso({
    "/api/agent/escritura": () => ({ repo: "demo", enCurso }),
    "/api/agent/ultimo": ultimoDe({ resultado: "PASA", intento: 1, fallo: [] }),
  }));
  await app.arreglo.leerEscritura("demo");
  assert.equal(app.arreglo.tarjetaHtml(), "");
  enCurso = false;
  app.repintados.length = 0;
  await app.arreglo.leerEscritura("demo");
  assert.equal(llamadasUltimo(app).length, 1, "una sola petición, al acabar");
  const html = app.arreglo.tarjetaHtml();
  assert.match(html, /Pasa el test que decide/);
  assert.match(html, CUANDO);
  assert.ok(app.repintados.length > 0, "y el chat se repinta con ella");
});

test("R5-10: al entrar en el repo con una tarea de fuera trabajando no hay tarjeta ni se pide resultado; al acabar sale", async () => {
  let enCurso = true;
  const app = cargarVista(servidorFalso({ "/api/agent/escritura": () => ({ repo: "demo", enCurso }), "/api/agent/ultimo": ultimoDe() }));
  await app.arreglo.alCambiarRepo("demo");
  assert.equal(app.arreglo.tarjetaHtml(), "");
  assert.deepEqual(llamadasUltimo(app), []);
  enCurso = false;
  await app.arreglo.alVolverElFoco();
  assert.match(app.arreglo.tarjetaHtml(), /No pasa el test que decide/);
});

test("R5-10: un 409 de fuera tras lanzar desde la tarjeta no la deja a la vista mientras la otra tarea trabaja", async () => {
  const app = cargarVista(servidorFalso({
    "/api/agent/ask": rechazo(409, "Ya hay una tarea de escritura en curso en el repositorio 'demo'. Espera a que acabe y vuelve a lanzarla."),
    "/api/agent/escritura": ESCRITURA(true),
  }));
  app.arreglo.alTerminar("demo", snapNoPasa(), { promptText: "x", rama: "feat/a" });
  assert.equal(await app.arreglo.accion("reintentar"), false);
  assert.equal(app.arreglo.tarjetaHtml(), "");
});
